import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_hbb/mobile/pages/server_page.dart';
import 'package:flutter_hbb/mobile/pages/settings_page.dart';
import 'package:flutter_hbb/web/settings_page.dart';
import 'package:get/get.dart';
import '../../common.dart';
import '../../common/widgets/chat_page.dart';
import '../../models/platform_model.dart';
import '../../models/state_model.dart';
import 'connection_page.dart';

abstract class PageShape extends Widget {
  final String title = "";
  final Widget icon = Icon(null);
  final List<Widget> appBarActions = [];
}

class HomePage extends StatefulWidget {
  static final homeKey = GlobalKey<HomePageState>();

  HomePage() : super(key: homeKey);

  @override
  HomePageState createState() => HomePageState();
}

class HomePageState extends State<HomePage> {
  var _selectedIndex = 0;
  int get selectedIndex => _selectedIndex;
  final List<PageShape> _pages = [];
  int _chatPageTabIndex = -1;
  bool get isChatPageCurrentTab => isAndroid
      ? _selectedIndex == _chatPageTabIndex
      : false; // change this when ios have chat page
  static const String _compassLocalTarget = '127.0.0.1:21118';
  final ValueNotifier<Map<String, dynamic>> _easyTierStatus =
      ValueNotifier<Map<String, dynamic>>(const {});
  Timer? _easyTierPollTimer;
  bool _connectingCompass = false;
  bool _autoConnectTriggered = false;

  Future<Map<String, dynamic>> _fetchEasyTierStatus(
      {bool ensure = false}) async {
    try {
      final raw = await gFFI.invokeMethodWithResult<dynamic>(
        ensure ? 'easytier_ensure_started' : 'easytier_status',
      );
      if (raw is Map) {
        final mapped = Map<String, dynamic>.from(raw);
        if (mounted) {
          _easyTierStatus.value = mapped;
        }
        return mapped;
      }
    } catch (e) {
      debugPrint('EasyTier status error: $e');
    }
    return _easyTierStatus.value;
  }

  Future<void> _connectCompass({bool fromAuto = false}) async {
    if (_connectingCompass) return;
    _connectingCompass = true;
    try {
      var status = await _fetchEasyTierStatus(ensure: true);
      if (!mounted || ModalRoute.of(context)?.isCurrent != true) return;
      final configured = status['configured'] == true;
      if (!configured) {
        if (!fromAuto) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('请先在设置中配置 EasyTier 组网')),
          );
          setState(() => _selectedIndex = _pages.length - 1);
        }
        return;
      }
      var receiverOnline = status['receiverOnline'] == true;
      if (!receiverOnline && !fromAuto) {
        for (var i = 0; i < 15; i++) {
          await Future.delayed(const Duration(seconds: 1));
          if (!mounted || ModalRoute.of(context)?.isCurrent != true) return;
          status = await _fetchEasyTierStatus();
          if (status['receiverOnline'] == true) {
            receiverOnline = true;
            break;
          }
        }
      }
      if (!mounted || ModalRoute.of(context)?.isCurrent != true) return;
      if (!receiverOnline) {
        if (!fromAuto) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('尚未发现受控端，请确认受控端已打开指南针')),
          );
        }
        return;
      }
      await connect(context, _compassLocalTarget);
    } finally {
      _connectingCompass = false;
    }
  }

  void _startControllerEasyTierLoop() {
    _fetchEasyTierStatus(ensure: true).then((status) {
      if (!mounted) return;
      if (status['receiverOnline'] == true &&
          !_autoConnectTriggered &&
          _selectedIndex == 0 &&
          !gFFI.serverModel.isStart &&
          ModalRoute.of(context)?.isCurrent == true) {
        _autoConnectTriggered = true;
        _connectCompass(fromAuto: true);
      }
    });
    _easyTierPollTimer?.cancel();
    _easyTierPollTimer =
        Timer.periodic(const Duration(seconds: 1), (_) async {
      if (!mounted) return;
      final status = await _fetchEasyTierStatus();
      if (!mounted) return;
      if (status['receiverOnline'] == true &&
          !_autoConnectTriggered &&
          !_connectingCompass &&
          _selectedIndex == 0 &&
          !gFFI.serverModel.isStart &&
          ModalRoute.of(context)?.isCurrent == true) {
        _autoConnectTriggered = true;
        _connectCompass(fromAuto: true);
      }
    });
  }

  void refreshPages() {
    setState(() {
      initPages();
    });
  }

  @override
  void initState() {
    super.initState();
    initPages();
    if (isAndroid && bind.isIncomingOnly()) {
      WidgetsBinding.instance.addPostFrameCallback((_) async {
        final status = await _fetchEasyTierStatus(ensure: true);
        if (mounted &&
            status['configured'] == true &&
            ModalRoute.of(context)?.isCurrent == true) {
          gFFI.serverModel.startCompassReceiver();
        }
      });
    } else if (isAndroid && bind.isOutgoingOnly()) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) {
          _startControllerEasyTierLoop();
        }
      });
    }
  }

  @override
  void dispose() {
    _easyTierPollTimer?.cancel();
    _easyTierStatus.dispose();
    super.dispose();
  }

  void initPages() {
    _pages.clear();
    if (isAndroid && bind.isOutgoingOnly()) {
      _pages.add(_CompassConnectionPage(
        statusListenable: _easyTierStatus,
        onConnect: () {
          final configured = _easyTierStatus.value['configured'] != false;
          if (!configured) {
            setState(() => _selectedIndex = _pages.length - 1);
          } else {
            _connectCompass();
          }
        },
        onOpenSettings: () =>
            setState(() => _selectedIndex = _pages.length - 1),
      ));
    } else if (!bind.isIncomingOnly()) {
      _pages.add(ConnectionPage(
        appBarActions: [],
      ));
    }
    if (isAndroid && bind.isIncomingOnly()) {
      _pages.add(ServerPage());
    } else if (isAndroid && !bind.isOutgoingOnly()) {
      _chatPageTabIndex = _pages.length;
      _pages.addAll([ChatPage(type: ChatPageType.mobileMain), ServerPage()]);
    }
    _pages.add(SettingsPage());
  }

  @override
  Widget build(BuildContext context) {
    return WillPopScope(
        onWillPop: () async {
          if (_selectedIndex != 0) {
            setState(() {
              _selectedIndex = 0;
            });
          } else {
            return true;
          }
          return false;
        },
        child: Scaffold(
          // backgroundColor: MyTheme.grayBg,
          appBar: AppBar(
            centerTitle: true,
            title: appTitle(),
            actions: _pages.elementAt(_selectedIndex).appBarActions,
          ),
          bottomNavigationBar: BottomNavigationBar(
            key: navigationBarKey,
            items: _pages
                .map((page) =>
                    BottomNavigationBarItem(icon: page.icon, label: page.title))
                .toList(),
            currentIndex: _selectedIndex,
            type: BottomNavigationBarType.fixed,
            selectedItemColor: MyTheme.accent, //
            unselectedItemColor: MyTheme.darkGray,
            onTap: (index) => setState(() {
              // close chat overlay when go chat page
              if (_selectedIndex != index) {
                _selectedIndex = index;
                if (isChatPageCurrentTab) {
                  gFFI.chatModel.hideChatIconOverlay();
                  gFFI.chatModel.hideChatWindowOverlay();
                  gFFI.chatModel.mobileClearClientUnread(
                      gFFI.chatModel.currentKey.connId);
                }
              }
            }),
          ),
          body: _pages.elementAt(_selectedIndex),
        ));
  }

  Widget appTitle() {
    final currentUser = gFFI.chatModel.currentUser;
    final currentKey = gFFI.chatModel.currentKey;
    if (isChatPageCurrentTab &&
        currentUser != null &&
        currentKey.peerId.isNotEmpty) {
      final connected =
          gFFI.serverModel.clients.any((e) => e.id == currentKey.connId);
      return Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Tooltip(
            message: currentKey.isOut
                ? translate('Outgoing connection')
                : translate('Incoming connection'),
            child: Icon(
              currentKey.isOut
                  ? Icons.call_made_rounded
                  : Icons.call_received_rounded,
            ),
          ),
          Expanded(
            child: Center(
              child: Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Text(
                    "${currentUser.firstName}   ${currentUser.id}",
                  ),
                  if (connected)
                    Container(
                      width: 10,
                      height: 10,
                      decoration: BoxDecoration(
                          shape: BoxShape.circle,
                          color: Color.fromARGB(255, 133, 246, 199)),
                    ).marginSymmetric(horizontal: 2),
                ],
              ),
            ),
          ),
        ],
      );
    }
    return Text(isAndroid ? '指南针' : bind.mainGetAppNameSync());
  }
}

class _CompassConnectionPage extends StatelessWidget implements PageShape {
  const _CompassConnectionPage({
    required this.statusListenable,
    required this.onConnect,
    required this.onOpenSettings,
  });

  final ValueNotifier<Map<String, dynamic>> statusListenable;
  final VoidCallback onConnect;
  final VoidCallback onOpenSettings;

  @override
  String get title => '连接';

  @override
  Widget get icon => const Icon(Icons.link);

  @override
  List<Widget> get appBarActions => const [];

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<Map<String, dynamic>>(
      valueListenable: statusListenable,
      builder: (context, status, _) {
        final configured = status['configured'] != false;
        final running = status['running'] == true;
        final receiverOnline = status['receiverOnline'] == true;
        final routeMode = (status['routeMode'] as String?) ?? '';
        final error = (status['error'] as String?) ?? '';

        String summary;
        if (!configured) {
          summary = '尚未配置 EasyTier 组网，请前往设置填写网络名称与密钥';
        } else if (receiverOnline) {
          final modeLabel = routeMode == 'p2p' ? 'P2P 直连' : '公共节点中继';
          summary = 'EasyTier 已发现受控端（$modeLabel）';
        } else if (running) {
          summary = '正在通过 EasyTier 自动搜索受控端…';
        } else if (error.isNotEmpty) {
          summary = 'EasyTier 组网异常：$error';
        } else {
          summary = '正在启动 EasyTier 组网…';
        }

        return Center(
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  summary,
                  textAlign: TextAlign.center,
                  style: Theme.of(context).textTheme.bodyMedium,
                ),
                const SizedBox(height: 16),
                ElevatedButton(
                  onPressed: configured ? onConnect : onOpenSettings,
                  child: Text(configured ? '连接受控端' : '配置 EasyTier 组网'),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

class WebHomePage extends StatelessWidget {
  final connectionPage =
      ConnectionPage(appBarActions: <Widget>[const WebSettingsPage()]);

  @override
  Widget build(BuildContext context) {
    stateGlobal.isInMainPage = true;
    handleUnilink(context);
    return Scaffold(
      // backgroundColor: MyTheme.grayBg,
      appBar: AppBar(
        centerTitle: true,
        title: Text("${bind.mainGetAppNameSync()} (Preview)"),
        actions: connectionPage.appBarActions,
      ),
      body: connectionPage,
    );
  }

  handleUnilink(BuildContext context) {
    if (webInitialLink.isEmpty) {
      return;
    }
    final link = webInitialLink;
    webInitialLink = '';
    final splitter = ["/#/", "/#", "#/", "#"];
    var fakelink = '';
    for (var s in splitter) {
      if (link.contains(s)) {
        var list = link.split(s);
        if (list.length < 2 || list[1].isEmpty) {
          return;
        }
        list.removeAt(0);
        fakelink = "rustdesk://${list.join(s)}";
        break;
      }
    }
    if (fakelink.isEmpty) {
      return;
    }
    final uri = Uri.tryParse(fakelink);
    if (uri == null) {
      return;
    }
    final args = urlLinkToCmdArgs(uri);
    if (args == null || args.isEmpty) {
      return;
    }
    bool isFileTransfer = false;
    bool isViewCamera = false;
    bool isTerminal = false;
    String? id;
    String? password;
    var loginMethod = '';
    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case '--connect':
        case '--play':
          id = args[i + 1];
          i++;
          break;
        case '--file-transfer':
          isFileTransfer = true;
          id = args[i + 1];
          i++;
          break;
        case '--view-camera':
          isViewCamera = true;
          id = args[i + 1];
          i++;
          break;
        case '--terminal':
          isTerminal = true;
          id = args[i + 1];
          i++;
          break;
        case '--terminal-admin':
          setEnvTerminalAdmin();
          isTerminal = true;
          id = args[i + 1];
          i++;
          break;
        case '--password':
          password = args[i + 1];
          i++;
          break;
        case '--request-approval':
          loginMethod = 'request-approval';
          break;
        default:
          break;
      }
    }
    if (id != null) {
      connect(context, id, 
        isFileTransfer: isFileTransfer, 
        isViewCamera: isViewCamera, 
        isTerminal: isTerminal,
        loginMethod: loginMethod,
        password: password);
    }
  }
}
