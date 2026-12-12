# 指南针 Android 多端远控状态

更新日期：2026-12-12

**最新进度**　[本次修复、性能剖析与三模拟器复测](指南针-修复复测.md) 已完成：`CARGO_PROFILE_DEV_OPT_LEVEL=2` 干净重编全套 `x86_64` 与 `arm64-v8a` 四包并全通过 16 KB ELF/ZIP 与签名核验；补测通过 Android 状态栏系统停止与端内停止共享；同会话配对 A/B 中合并显示延迟由 `374.0 ms`（P95 `530 ms`）降至 `338.5 ms`（P95 `458 ms`）。ARM64 真机、硬件 H.265、真实 Tailscale 跨网及手势中自然抬手路径仍须真机验证。下文早先记录中的旧 APK 哈希不再适用，最新哈希以下表为准。

## Java 原型的 APK 与源码

- 测试版：安卓双控 0.1.0，包名 `net.norns.remotecontrol`。同一 APK 用于受控端和控制端，最低 Android 10，目标 API 34，构建 API 36。
- 本地构建产物位于 `android-mvp/build/android-shared-control-0.1.0.apk`。
- APK SHA-256：`ABCA9FCDB8ED4B1C8328A5BA7B2E7E3C704C5FB688C7C75BA7E79ED5B48785DC`。本地测试签名，`apksigner verify` 的 v3 校验及 `zipalign -c 4` 均通过。
- 源码在 `android-mvp/src` 和 `mvp-core/src`，构建入口为 `android-mvp/build.ps1`。中文安装说明在 `android-mvp/安装说明.md`。交付压缩包含本 APK 的完整源码、构建脚本和测试 App 源码。

## 本地构建与 RustDesk 基线

- 默认 PowerShell 入口启动仍被运行时拒绝。改用系统 PowerShell 和 CMD 后，项目目录的读、写和命令执行检查通过。JDK 21 先编译运行了原有原型，再用同一终端构建 APK。
- `rustdesk-upstream` 基于提交 `689a3d0` 和 `hbb_common` 子模块 `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`。定制版向 Android 输入服务传递连接 ID，见下文「指南针」。这一节的 Java 原型 APK 使用 `mvp-core`、Android MediaProjection、逐连接 TLS 和 AccessibilityService。
- JVM 测试通过，包括未授权拒绝、并发占用、手势交接、两种方向的延迟切换、超时和单连接撤销。

## 三台 Android 模拟器端到端测试

环境为 Android 16（API 36.1）、x86‑64、16 KB 页。受控端在共享虚拟 Wi‑Fi 的 `10.0.2.17:27182` 监听。两台 Android 控制端使用目标 APK 直连，未使用 ADB 端口转发承载测试流量。

| 验证项 | 结果 |
| --- | --- |
| 安装和受控端同意 | 三台安装同一签名 APK。受控端通过系统整屏分享对话框确认。批准第一台时，第二台仍在等待且未收到画面。 |
| 同屏双控 | 两台连接保留期间，各自点击受控端独立测试 App 的不同坐标。受控 App 记录了两次独立的按下和抬起，两个控制端均看到两次颜色变化。 |
| 仲裁开启 | A 的长拖动进行期间，B 收到忙碌结果。受控 App 只记录 A 的 `DOWN → UP`。 |
| 仲裁关闭 | A 的长拖动进行期间，B 的点击交给 Android。受控 App 记录 `DOWN → CANCEL → DOWN → UP`。两个客户端都收到画面更新。 |
| 手势边界切换 | 手势期间用受控端真实开关提交两个方向的切换。开关下方先显示等待和旧状态，随后在 Android 手势取消回调后显示新状态。完整抬起时的等待与解锁也通过 JVM 测试。 |
| 方向与坐标 | 受控端旋转为横屏后，B 的触点到达预期位置，记录为 `(813, 182)`。 |
| 单端撤销和重连 | 开关两种状态都验证了单端撤销，另一端持续可操作。已撤销的设备重新连接仍须逐台批准。 |
| 断开和停止分享 | 一台控制端主动断开时另一台继续操作。受控端应用内停止和 Android 系统停止均关闭剩余连接，清空客户端预览。 |

已提交给 Android 的单段手势可能继续至系统完成或取消，单段最长 3 秒。撤销关闭连接并阻止后续手势。

## Tailscale 私网

- 已通过共享虚拟 Wi‑Fi 的私网直连验证。监听仅绑定受控端明确选择的私网 IPv4 和 TCP `27182`。
- Tailscale 用法已写入安装说明。三台设备加入同一个可互通的 tailnet，受控端选择其 Tailscale IPv4 后重新生成邀请，由两台设备分别申请。Windows 没有已连接的 Tailscale 实例，测试没有使用真实 tailnet。真机、不同网络、移动数据、品牌系统的权限流程和 Android 10–15 均待实测。未配置公网端口、未部署外部服务。[Android 上的 Tailscale](https://tailscale.com/docs/install/android) · [访问规则](https://tailscale.com/docs/features/access-control/grants)

## 同机运行 RustDesk hbbs/hbbr

- 官方 1.1.16 发布没有 Android 服务端包。下载官方 Linux x86‑64 发布资产后，在同一台 Android 16 受控模拟器内以普通 `uid=2000(shell)` 分别运行 `./hbbs --help`、`./hbbr --help`，两条命令均输出 `Segmentation fault`，未启动服务。此结果适用于该官方二进制与 16 KB 页 x86‑64 Android 组合。ARM64 官方 Linux 包只检查了 ELF，未在真机执行。Termux/PRoot 或 Android 原生移植还没有实测结论。[官方发布资产](https://github.com/rustdesk/rustdesk-server/releases/tag/1.1.16)
- 本 APK 可以走上述私网直连。独立 Linux 私网 ID/中继的配置路线也已列入安装说明，适用于 RustDesk 客户端。[RustDesk 自托管说明](https://rustdesk.com/docs/en/self-host/)

## 单模拟器真机测试

- 受控模拟器通过电脑所在的 Wi‑Fi 私网入口 TCP `27182` 接入。真机已连接并能操作，用户报告画面停在旧帧。
- 独立客户端确认冻结时只有一张旧帧。Android 16 的内容录制控制器只保留一个录制会话。用于显示模拟器的 scrcpy 创建第二个虚拟显示后接管了录制，应用的分享状态和输入连接继续有效，画面停止更新。[Android 16 QPR2 内容录制实现](https://android.googlesource.com/platform/frameworks/base/+/android16-qpr2-release/services/core/java/com/android/server/wm/ContentRecordingController.java)
- 电脑窗口已改为使用 ADB 单次截图与输入指令，随后重新开了一轮分享。相同局域网入口的独立客户端收到 17 帧、12 张不同 JPEG，验证了测试 App 蓝、橙、绿、紫四种画面。新邀请已复制到电脑剪贴板。同一台真机重连后的显示仍待用户确认。

## 指南针

- 后续 Android 定制版基于 RustDesk。Android 启动器显示名设为「指南针」，无障碍入口显示「指南针远程控制」。官方 RustDesk 1.5.5 x86‑64 APK 已核对 SHA-256、签名并装到当前模拟器，可作为上游基线。
- Android 直连设置加入 Tailscale IPv4。地址输入可从活动 VPN 的 tailnet IPv4 预填，确认后将直连监听绑定到该地址。选定地址掉线时绑定失败，等待地址恢复。此接入使用官方 Tailscale 客户端建立的 VPN，真实 tailnet 认证和跨网验证待完成。
- 复用 RustDesk 的 AV1 软件编码和 Android MediaCodec H.265 硬件路径。ARM64 和 x86‑64 的定制构建均配置了硬编特性。H.265 需要受控端有可用硬编，两台控制端需要共同支持所选编码。实际编码协商与 RustDesk 同屏双控仍待端到端验证。
- 已获取和源码提交匹配的 Flutter Rust Bridge 构建件，校验并解包 Flutter 3.24.5。Android 资源编译结果中的启动器显示名为「指南针」。独立编译通过 VPN IPv4 检测方法，Rust 检查验证了非法地址或本机尚无所选地址时不会回退到通配监听。

### 双端和自动连接

- 源码分成受控端 `com.carriez.flutter_hbb.compass.receiver` 和控制端 `com.carriez.flutter_hbb.compass.controller`，两个应用的启动器名称均为「指南针」。设备 A 安装受控端。控制端保存 A 的 Tailscale 地址后，启动时检测活动 VPN 并尝试直连。连接后的控制页只展示远程画面，使用 Android 返回键断开。
- A 在设置中填写允许的控制端 Tailscale IPv4。名单内的连接自动通过，会话无应用内时限。受控端移除了 RustDesk 的逐次批准提示、已连接提示和单独的撤销按钮。A 上仍可以在设置中维护名单，也可以从本机应用或 Android 系统停止分享。
- 只有 A 通过 Android 录屏授权且投影有效时才开放监听并接收输入。停止录屏后，监听关闭，现有连接终止。设备启动时不自动启动受控服务。Android 的系统录屏确认、分享指示和前台服务通知仍在。[Android MediaProjection](https://developer.android.com/media/grow/media-projection)
- 按锁文件解析 Flutter 依赖成功。双端相关 Dart 源码静态检查无错误和警告，只有上游 API 弃用提示。控制端 Tailscale 地址范围和端口解析测试通过。Rust 独立测试通过录屏授权前禁止连接、精确匹配地址、拒绝名单外设备，以及停止授权和移除名单成员后拒绝连接。
- Kotlin 手势仲裁在 JVM 上使用模拟的 Android 回调通过测试。覆盖了两台客户端交接、关闭仲裁时的打断、两个方向的延迟切换和断开释放。实际 Android 系统的连续手势、并发画面和手势仍待模拟器验证。
- Gradle 的受控端和控制端 Kotlin 编译任务成功。x86‑64 Android 的 vcpkg 媒体依赖和定制 RustDesk 原生库均已编出。FFmpeg 库含 HEVC MediaCodec 编码和解码符号，AOM 含 AV1 编码和解码符号。原生库包含两个指南针 JNI 接口，ELF 加载段均按 16 KB 对齐。
- 现有的 `emulator-5570` 已装好 Tailscale 1.106.4。核对了独立 APK 的 SHA-256 和签名，并成功打开应用。实际 tailnet 登录和跨网远控待验证。[Tailscale 官方 APK](https://dl.tailscale.com/stable/)
- 双端配置见 [指南针安装说明](指南针-安装说明.md)。

### 已构建的 x86‑64 测试包（最新 `-O2` 调试签名版）

| 安装包 | 项目内路径 | SHA-256 |
| --- | --- | --- |
| 受控端 | `release/compass-receiver-x86_64-debug.apk` | `EC2EDDDEBAA19A781E5543D4558B002692F07C6B55BA4640C00B0C3C3A2B48DB` |
| 控制端 | `release/compass-controller-x86_64-debug.apk` | `EAC74F7950BF78C39A15EF35DE811A9F43430C00102494BB475D8B7DA7E6B40B` |

两包均为本地调试签名，APK 签名和 `zipalign -c -P 16 4` 检查通过。APK 清单验证了受控端启用接收服务、控制端停用接收服务。

- 2026-12-12 在 Android 16 `emulator-5570` 上，原 2 GB 配置下控制端加载原生库后被系统低内存回收。用 4 GB 内存和 4 个虚拟核心重启同一台模拟器，保留原有数据，两端均通过安装、启动和界面渲染检查。
- 受控端取消 Android 系统录屏时没有建立投影。再次打开并同意后，`dumpsys media_projection` 显示指南针受控端的投影令牌。点击「停止屏幕分享」后，投影恢复为 `null`。手势仲裁开关在无客户端连接时完成了关、开测试，停留在默认开启状态。
- 电脑窗口 `Android-Remote-Host` 的顶部可在 Tailscale 和指南针之间切换。测试结束时没有活动投影，Tailscale 在 Android 的 VPN 连接确认界面等待使用者操作，模拟器尚未获取 tailnet IPv4。RustDesk 双客户端同屏输入、手势中途切换、跨网连接和实际编码协商还没有端到端实测。

### 已构建的 ARM64 真机测试包（最新 `-O2` 调试签名版）

| 安装包 | 项目内路径 | SHA-256 |
| --- | --- | --- |
| 受控端 | `release/compass-receiver-arm64-v8a-debug.apk` | `8833FF0B1D09458FC78EF3D3D643478B1ACB206531D1E3004AD286E270993C01` |
| 控制端 | `release/compass-controller-arm64-v8a-debug.apk` | `17398DB754A8B406980FC2012087CEDBE6A7CA1F49F5F05C18D30B12791E1FCE` |

两包均为最新源码在 `CARGO_PROFILE_DEV_OPT_LEVEL=2` 下顺序构建的 `arm64-v8a` 调试签名 APK，已通过 `apksigner verify`（v1/v2）、`zipalign -c -P 16 4` 与 `aapt dump badging`。ARM64 `librustdesk.so` 全部 ELF `LOAD` 段按 `0x4000`（16 KB）对齐，包含 `Java_ffi_FFI_configureCompassRole`、`Java_ffi_FFI_setCompassProjectionReady`、`ff_hevc_mediacodec_*` 与 `aom_codec_av1_*`。真机安装、跨网双控和 H.265 实际编码选择仍待设备实测。
