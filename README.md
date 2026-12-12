# 指南针 · Android 双端远控

「指南针」是一套基于 RustDesk 与内置 EasyTier（`v2.7.1`）的 Android 对 Android 远控应用。设备 A 安装受控端，其他 Android 设备安装控制端。项目验收目标是至少两台控制端同时看见 A 的同一个屏幕，并且每台都能操作 A。传输使用 RustDesk 视频流（首选 H.265，兼容条件满足时可用 AV1），组网由内置 EasyTier 加密虚拟网络承载，**无需安装外部 VPN/Tailscale 客户端，无需自建中心服务器，无需 Android `VpnService` 权限**。

**2026-12-12 交付（内置 EasyTier 无服务器开箱即用版）**　先读[最新修复、EasyTier 集成与复测报告](指南针-修复复测.md)。本次彻底移除了全部 Tailscale 依赖与设置项，将 EasyTier `v2.7.1` 原生 JNI 库（`no_tun = true` + `[[proxy_network]]` + `[[port_forward]]`）直接内置到受控端与控制端 APK 中，通过构建期注入的私密组网凭据与国内可用公共引导节点实现**开箱自动组网与免配置直连**；同时将后台多任务卡片、前台服务通知与通道名称统一改为「指南针」，控制端接入后自动进入边缘到边缘全屏沉浸模式，并修复了轻触抬手 300 ms 延迟/快速连点卡按问题。全套 `x86_64` 与 `arm64-v8a` 四包已完成顺序重打与 16 KB ELF/APK 校验；真实 ARM64 手机、硬件 H.265 及中国 4G/5G NAT4 真机打洞表现仍须实机验收。[安装说明](指南针-安装说明.md) · [构建状态与历史记录](STATUS.md)

## 安装与连接（开箱即用）

| 应用 | 安装设备 | Android 包名 |
| --- | --- | --- |
| 受控端 `receiver` | 设备 A | `com.carriez.flutter_hbb.compass.receiver` |
| 控制端 `controller` | 每台控制设备 | `com.carriez.flutter_hbb.compass.controller` |

两端在桌面启动器、最近任务后台切换卡片及系统通知栏中均统一显示「指南针」。本地调试包命名为 `compass-<receiver 或 controller>-<ABI>-debug.apk`，其中 ARM64 真机用 `arm64-v8a`，x86‑64 模拟器用 `x86_64`。

1. **受控端（设备 A）**：安装同批构建的 `receiver` APK。打开「指南针」后自动启动内置 EasyTier 组网并弹出 Android 系统整屏录屏确认，同意共享并在「共享屏幕」页按系统引导开启「指南针远程控制」无障碍服务，随后切到待控制的应用即可。
2. **控制端（其他 Android 设备）**：安装同批构建的 `controller` APK。**无需任何配置或手动点击**，打开「指南针」后自动加入同一 EasyTier 私密组网，发现受控端后自动直连并直接进入边缘到边缘全屏控制画面；按 Android 返回键可断开会话。
3. **可选自定义组网与即时踢人**：如需隔离不同分组或撤销旧设备访问权限，可在两端「设置 → EasyTier 组网 → 网络名称与密钥」修改网络名称、密钥或引导节点（每行一个 URI）。修改受控端密钥会**立即断开所有旧控制端**，点「恢复默认组网配置」可随时切回构建默认配置。

受控端直连监听仅绑定本机回环 `127.0.0.1:21118`（仅允许来自内置 EasyTier `[[proxy_network]]` 的加密转发流量），不对外开放任何局域网或公网端口；停止共享（应用内或 Android 系统状态栏）后立即关闭监听与全部会话。录屏确认、分享指示和前台服务通知均保留 Android 系统原机制。

## 代码地图

| 路径 | 当前职责 |
| --- | --- |
| [rustdesk-upstream/](rustdesk-upstream/) | 完整的 RustDesk 客户端源码快照和指南针适配，后续功能在这里开发 |
| [flutter/android/app/build.gradle](rustdesk-upstream/flutter/android/app/build.gradle) · [AndroidManifest.xml](rustdesk-upstream/flutter/android/app/src/main/AndroidManifest.xml) | 双端 flavor、包名、ABI、构建期 EasyTier 凭据注入（`BuildConfig`）与受控端组件开关 |
| [EasyTierJNI.kt](rustdesk-upstream/flutter/android/app/src/main/kotlin/com/easytier/jni/EasyTierJNI.kt) · [CompassEasyTier.kt](rustdesk-upstream/flutter/android/app/src/main/kotlin/com/carriez/flutter_hbb/CompassEasyTier.kt) | EasyTier `v2.7.1` JNI 桥接与 `no_tun` 组网管理（受控端 `[[proxy_network]]`、控制端 `[[port_forward]]`、状态/配置持久化） |
| [Flutter 移动端页面](rustdesk-upstream/flutter/lib/mobile/pages/) | `home_page.dart` 开箱自动组网与自连，`settings_page.dart` EasyTier 状态查看/改密/恢复默认，`server_page.dart` 本地分享、组网状态与手势仲裁，`remote_page.dart` 边缘到边缘全屏沉浸显示 |
| [Android Kotlin 层](rustdesk-upstream/flutter/android/app/src/main/kotlin/com/carriez/flutter_hbb/) | `MainApplication.kt` 设置角色并自启 EasyTier，`MainActivity.kt` 设置后台卡片名称/刘海屏全屏/EasyTier 通道与系统授权，`MainService.kt` 管理 MediaProjection 与「指南针」通知，`InputService.kt` 与 `CompassGestures.kt` 分派多端手势 |
| [remote_input.dart](rustdesk-upstream/flutter/lib/common/widgets/remote_input.dart) · [model.dart](rustdesk-upstream/flutter/lib/models/model.dart) · [input_model.dart](rustdesk-upstream/flutter/lib/models/input_model.dart) | 边缘到边缘全屏触控坐标映射与单指轻触无延迟抬手 |
| [ffi.kt](rustdesk-upstream/flutter/android/app/src/main/kotlin/ffi.kt) · [Android Rust 桥](rustdesk-upstream/libs/scrap/src/android/ffi.rs) | Kotlin 和 Rust 之间的 JNI 方法、零拷贝帧槽与连接 ID 传递 |
| [rendezvous_mediator.rs](rustdesk-upstream/src/rendezvous_mediator.rs) · [common.rs](rustdesk-upstream/src/common.rs) · [connection.rs](rustdesk-upstream/src/server/connection.rs) | 受控端严格锁定回环 `127.0.0.1:21118` 监听、录屏状态校验与会话断开 |
| [codec.rs](rustdesk-upstream/libs/scrap/src/common/codec.rs) | 依据受控端编码能力和客户端解码能力选择公共编码 |
| [android-mvp/](android-mvp/) · [mvp-core/](mvp-core/) | 早期 Java/TLS 双控原型，含手势测试 App 和 JVM 测试 |

### 关键行为说明

- **内置 EasyTier 无服务器打洞**：受控端固定虚拟 IP `10.126.126.1` 并通过 `[[proxy_network]]` 将 `127.0.0.1/32` 映射为 `10.126.127.1/32`（仅 TCP）；控制端开启 `dhcp = true` 并通过 `[[port_forward]]` 将本机 `127.0.0.1:21118` 转发至 `10.126.127.1:21118`。两端全部运行在 `no_tun = true` 用户态 smoltcp 协议栈，不弹窗申请系统 VPN 权限，不抢占用户现有 VPN。
- **后台与通知名称统一**：`AndroidManifest.xml`、`strings.xml`、`main.dart`（`GetMaterialApp.title`）、`MainActivity.kt`（`TaskDescription`）、`MainService.kt`（通知通道 `compass_service` / 「指南针服务」与前景通知标题「指南针」）、`FloatingWindowService.kt`、`BootReceiver.kt` 均已统一为「指南针」。
- **控制端全屏与零延迟轻触**：`RemotePage` 立即启用 `SystemUiMode.immersiveSticky`、窗口启用 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`、移除 `SafeArea` 四边留白并同步调整 `CanvasModel.getSize()` 与 `InputModel` 触控坐标；移除鼠标模式专用的 `HoldTapMoveGestureRecognizer` / `DoubleFinerTapGestureRecognizer` 竞争，消除轻触 +300 ms 延迟及快速连点卡按。
- **同屏双控与手势仲裁**：复用 RustDesk 的屏幕订阅与每连接 ID 输入。受控端处于指南针管理界面时停止接收远程输入；手势仲裁默认开启（一个控制端拖动期间屏蔽其他控制端干扰），可在线切换并在当前手势完成后生效。

## 获取完整源码

```sh
git clone --recurse-submodules https://github.com/ksda9001/remoteFI.git
cd remoteFI
git submodule status
```

已经克隆的仓库可运行 `git submodule update --init --recursive`。RustDesk 上游基线是 `689a3d0e9d2298ba9640ad24c74bcb642ee941fe`，子模块 `rustdesk-upstream/libs/hbb_common` 锁定在 `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`。改动 RustDesk 层之前请阅读 [RustDesk 工程约定](rustdesk-upstream/AGENTS.md)。

## 构建指南针

| 组件 | 已用版本或入口 |
| --- | --- |
| Flutter | 3.24.5，按 `flutter/pubspec.lock` 安装 |
| Rust 与 Cargo | Windows 构建用 Rust 1.95.0，使用 `Cargo.lock` |
| EasyTier | 官方源码 tag `v2.7.1`（`0d9c52b169dc2112687ddefcf571cd01d383193c`），独立编译 `easytier-android-jni` |
| Android | SDK Platform 36，Build Tools 36.0.0，NDK r28c `28.2.13676358`，JDK 21，Gradle Wrapper 8.11.1 |
| Rust Bridge | Flutter Rust Bridge 1.80.1，取同一上游提交的 `bridge-artifact` |
| Android 媒体依赖 | vcpkg 上游工作流锁定 `9e593bb18ea69cc5095e012465dcd675a822ed0d`，目标 triplet 为 `arm64-android` 或 `x64-android` |

### 1. 恢复 RustDesk 桥接源文件与 vcpkg 媒体依赖

使用与上游基线匹配的 `bridge-artifact`（SHA-256 `0752C07208856C9CC9FCD8E18B76B8CA39733C215AB6C88AAD03797900A9C94E`）恢复 `src/bridge_generated*.rs` 与 `flutter/lib/generated_bridge.dart`。在 `rustdesk-upstream/flutter/` 运行 `flutter pub get --enforce-lockfile`。按上游工作流准备好对应 ABI 的 vcpkg 依赖（FFmpeg、AOM、libyuv）。Windows 交叉编译需在锁定提交 `ec38ebaf2454269d4c5668a57e3813c6e5541be7` 的 `hwcodec` 应用 [res/hwcodec-android-cross-build.patch](rustdesk-upstream/res/hwcodec-android-cross-build.patch)，并按目标 ABI 编译 `libsodium.a`。

### 2. 编译 `librustdesk.so` 与 `libeasytier_android_jni.so`

| Android ABI | Rust target | 产物放置路径（均需 16 KB `0x4000` 页对齐） |
| --- | --- | --- |
| `arm64-v8a` | `aarch64-linux-android` | `rustdesk-upstream/flutter/android/app/src/main/jniLibs/arm64-v8a/` |
| `x86_64` | `x86_64-linux-android` | `rustdesk-upstream/flutter/android/app/src/main/jniLibs/x86_64/` |

1. **RustDesk 库**：在 `rustdesk-upstream/` 用 NDK r28c 编译目标 ABI（`--lib --features flutter,hwcodec`），strip 后以 `librustdesk.so` 放入上表目录，并复制 NDK 对应 ABI 的 `libc++_shared.so`。
2. **EasyTier 原生 JNI 库**：克隆 `https://github.com/EasyTier/EasyTier.git` 的 `v2.7.1` 标签到独立目录（不合并进 RustDesk `Cargo.toml`），配置 `PROTOC`、`PROTOC_INCLUDE`、`LIBCLANG_PATH`、`ANDROID_NDK_HOME` 及 `RUSTFLAGS="-C link-arg=--target=<triple>24 -C link-arg=-Wl,-z,max-page-size=16384"`，执行 `cargo build --release --locked --target <triple> -p easytier-android-jni`，用 `llvm-strip --strip-unneeded` 瘦身后以 `libeasytier_android_jni.so` 放入同一 `jniLibs/<ABI>/` 目录。确认 `llvm-readelf -l` 全部 `LOAD` 段为 `Align 0x4000`，且导出 12 个 `Java_com_easytier_jni_EasyTierJNI_*` 符号。

### 3. 注入本地私密组网配置并打包（顺序打包，切勿并行）

公开仓库**不包含**私密组网名称与密钥。打包前在本地创建（已在 `.gitignore` 中忽略）`compass-easytier.properties`（或通过环境变量 `COMPASS_EASYTIER_NETWORK_NAME` / `COMPASS_EASYTIER_NETWORK_SECRET` / `COMPASS_EASYTIER_PEERS` 注入）：

```properties
networkName=your-private-mesh-name
networkSecret=your-random-secret-key
peers=tcp://et1.fuis.top:11010,tcp://183.230.36.171:11010,tcp://et-cn-02.kivotos.online:11010,tcp://net.vpspersonxu.xyz:11010
```

随后按单个 ABI 顺序打包（勿同时跑两个 ABI 的 Gradle 构建）：

```sh
# ARM64 真机
gradlew.bat :app:assembleReceiverDebug :app:assembleControllerDebug -Ptarget-platform=android-arm64 -PcompassBuildAbi=arm64-v8a
# x86_64 模拟器
gradlew.bat :app:assembleReceiverDebug :app:assembleControllerDebug -Ptarget-platform=android-x64 -PcompassBuildAbi=x86_64
```

对四份 APK 均执行 `apksigner verify --verbose`、`zipalign -c -P 16 4` 与 `aapt dump badging`，核对包名、`application-label:'指南针'`、ABI 及四个原生库 `libflutter.so`、`librustdesk.so`、`libeasytier_android_jni.so`、`libc++_shared.so`。

## 测试与开发交接

| 验证项 | 现在的证据 |
| --- | --- |
| 四个 APK 与四个 `.so` | `x86_64` 与 `arm64-v8a` 各两端，签名、16 KB `zipalign` 与全部 4 份 `.so` ELF `0x4000` 对齐全通过，详见 [STATUS.md](STATUS.md) |
| 3 模拟器真实 EasyTier 联测 | 无 VPN / 无 `tun0` / 无 Tailscale / 零手动配置，两台控制端 1–2 秒自动通过中国公共 EasyTier 节点发现并接入受控端，边缘到边缘全屏同步且 0 误触 |
| 后台名称、快触与安全控制 | Recents 与通知栏均显示「指南针」（无 `RustDesk`）；80 ms 轻触 141 ms 完成、快速连点不卡按；改密 1.5 s 内双端断开、恢复默认 1 s 自动重连；端内与系统状态栏停止共享均通过 |
| 单元测试与静态检查 | Kotlin JVM 手势仲裁（`gestures.ps1`）、Rust `VideoFrameRaw`（`slot_test.py`）、Dart `dart analyze`（0 error / 0 warning）与 `stats.py` 均通过 |
| 真机待验范围 | ARM64 真机安装、硬件 H.265 `MediaCodec` 协商、中国真实 4G/5G NAT4 下的 EasyTier P2P 打洞与中继延迟、国产 ROM 后台保活仍待真机验收 |

### 许可说明

- RustDesk 及此处基于它的改动遵循上游 AGPL‑3.0 许可证（[RustDesk 许可证](rustdesk-upstream/LICENCE)）。
- EasyTier 遵循上游 LGPL‑3.0 / Apache‑2.0 许可条款（源码见 [EasyTier/EasyTier](https://github.com/EasyTier/EasyTier) `v2.7.1`）。
