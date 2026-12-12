# 指南针 · Android 双端远控

「指南针」是一套基于 RustDesk 的 Android 对 Android 远控应用。设备 A 安装受控端，其他 Android 设备安装控制端。项目验收目标是至少两台已授权的控制端同时看见 A 的同一个屏幕，并且每台都能操作 A。传输使用 RustDesk 视频流，首选 H.265，兼容条件满足时可用 AV1。设备通过 Tailscale 私网直连，默认 TCP `21118`。

**2026-12-12 交付**　先读[最新修复、性能剖析与复测报告](指南针-修复复测.md)。Android 16 模拟器已完成 AV1 双控、仲裁开关、单台撤销、恢复授权，以及状态栏/端内双重停止分享测试。经逐阶段性能剖析并完成 7 项零拷贝/防多余 flush/轻量滤波/节流放宽修复后，同会话配对延迟由 `374.0 ms`（P95 `530 ms`）降至 `338.5 ms`（P95 `458 ms`）。最新代码已完成 `x86_64` 与 `arm64-v8a` 全套四包 `-O2` 顺序打包与 16 KB ELF/APK 校验；真机、硬件 H.265、真实 Tailscale 跨网及手势中自然抬手路径仍须实机验证。[安装说明](指南针-安装说明.md) · [构建状态与历史记录](STATUS.md)

## 安装与连接

| 应用 | 安装设备 | Android 包名 |
| --- | --- | --- |
| 受控端 `receiver` | 设备 A | `com.carriez.flutter_hbb.compass.receiver` |
| 控制端 `controller` | 每台控制设备 | `com.carriez.flutter_hbb.compass.controller` |

两端在启动器中均显示「指南针」。现有调试包命名为 `compass-<receiver 或 controller>-<ABI>-debug.apk`，其中 ARM64 真机用 `arm64-v8a`，x86‑64 模拟器用 `x86_64`。构建和校验方法见下文。

1. 在 A 和所有控制设备上安装官方 Tailscale Android 客户端，让设备加入同一个可互通的 tailnet。访问规则需要允许指定控制设备访问 A 的 TCP `21118`。
2. 在 A 的指南针设置中保存 A 的 Tailscale IPv4，把每台控制端的 Tailscale IPv4 逐行加入「已授权控制端」。开启输入控制，并按 Android 系统指引启用「指南针远程控制」无障碍服务。
3. 在 A 开始分享并同意 Android 的整屏录屏请求，然后打开要被控制的应用。
4. 每台控制端首次保存 A 的 Tailscale IPv4。以后打开 App 会尝试自动连接，连接后界面只显示 A 的画面，Android 返回键可断开。

名单内的设备在 A 分享期间自动获准，无逐次邀请或应用内会话限时。受控端的设置用于维护名单，本机或 Android 系统可以停止分享。录屏确认、分享指示和前台服务通知由 Android 管理。现有直连路径无需配置公网端口，也无需运行 hbbs/hbbr。[官方 Tailscale Android 文档](https://tailscale.com/docs/install/android)

## 代码地图

| 路径 | 当前职责 |
| --- | --- |
| [rustdesk-upstream/](rustdesk-upstream/) | 完整的 RustDesk 客户端源码快照和指南针适配，后续功能在这里开发 |
| [flutter/android/app/build.gradle](rustdesk-upstream/flutter/android/app/build.gradle) · [AndroidManifest.xml](rustdesk-upstream/flutter/android/app/src/main/AndroidManifest.xml) | 双端 flavor、包名、ABI 和受控端组件开关 |
| [Flutter 移动端页面](rustdesk-upstream/flutter/lib/mobile/pages/) · [tailnet 地址解析](rustdesk-upstream/flutter/lib/common/formatter/tailnet_endpoint.dart) | `home_page.dart` 自动连接，`settings_page.dart` 配置地址和名单，`server_page.dart` 管理本地分享和仲裁，`remote_page.dart` 显示远程屏幕 |
| [Android Kotlin 层](rustdesk-upstream/flutter/android/app/src/main/kotlin/com/carriez/flutter_hbb/) | `MainApplication.kt` 设置角色，`MainActivity.kt` 连接 Flutter 和系统授权，`MainService.kt` 管理 MediaProjection，`InputService.kt` 和 `CompassGestures.kt` 分派手势 |
| [ffi.kt](rustdesk-upstream/flutter/android/app/src/main/kotlin/ffi.kt) · [Android Rust 桥](rustdesk-upstream/libs/scrap/src/android/ffi.rs) | Kotlin 和 Rust 之间的 JNI 方法与连接 ID 传递 |
| [rendezvous_mediator.rs](rustdesk-upstream/src/rendezvous_mediator.rs) · [common.rs](rustdesk-upstream/src/common.rs) · [connection.rs](rustdesk-upstream/src/server/connection.rs) | 私网直连监听、角色和录屏状态、按对端地址授权、现有会话检查 |
| [codec.rs](rustdesk-upstream/libs/scrap/src/common/codec.rs) | 依据受控端编码能力和客户端解码能力选择公共编码 |
| [android-mvp/](android-mvp/) · [mvp-core/](mvp-core/) | 早期 Java/TLS 双控原型，含手势测试 App 和 JVM 测试。历史三台模拟器结果对应这一版 |

### RustDesk 版本的关键行为

- **同屏双控**复用 RustDesk 的屏幕订阅和每连接输入。连接 ID 从 Rust 传到 Android AccessibilityService。受控端处于指南针管理界面时停止接收远程输入，保留设备 A 对分享和授权设置的本地控制。
- **手势仲裁默认开启**。一个连接开始手势后，其他连接的手势要等它完成或取消才有机会接手。关闭时，另一连接的操作可使 Android 取消当前手势。开关变更在当前手势回调结束后才应用。连接断开时释放它占有的手势状态。
- **直连和授权条件**由 Android VPN、Rust 监听和会话共同约束。Flutter 输入只接受指定范围内的 IPv4，受控端只绑定已配置的 tailnet 地址。地址失效时不回退到所有网卡。录屏令牌有效并且对端命中名单才能加入，停止分享后关闭监听和会话。
- **H.265 与 AV1**依赖双方能力。H.265 使用 Android MediaCodec，AV1 使用 RustDesk 的 AOM 路径。多端连接时应观察所有接收端共同支持的编码。APK 包含相应的调用路径和库符号，设备端编码实际启用情况须从会话日志确认。

## 获取完整源码

```sh
git clone --recurse-submodules https://github.com/ksda9001/remoteFI.git
cd remoteFI
git submodule status
```

已经克隆的仓库可以运行 `git submodule update --init --recursive`。RustDesk 上游基线是 `689a3d0e9d2298ba9640ad24c74bcb642ee941fe`。根仓库把 `rustdesk-upstream/` 下的 RustDesk 源码作为普通文件管理，`rustdesk-upstream/libs/hbb_common` 仍是 Git 子模块，锁定在 `4aa4ed26519b15ede45ca3fa5b955c687b4cd3ae`。请在仓库根目录检查子模块和提交整个项目。改动 RustDesk 层之前，先读随上游保留的工程约定。[上游基线](https://github.com/rustdesk/rustdesk/tree/689a3d0e9d2298ba9640ad24c74bcb642ee941fe) · [RustDesk 工程约定](rustdesk-upstream/AGENTS.md)

## 构建指南针

目前记录的成功构建来自 Windows 本地环境。下表用于依版本复现，上游 Android 流程可用于搭建其他构建机。

| 组件 | 已用版本或入口 |
| --- | --- |
| Flutter | 3.24.5，按 `flutter/pubspec.lock` 安装 |
| Rust 与 Cargo | Windows 构建用 Rust 1.95.0，使用 `Cargo.lock` |
| Android | SDK Platform 36，Build Tools 36.0.0，NDK r28c `28.2.13676358`，JDK 21，Gradle Wrapper 8.11.1 |
| Rust Bridge | Flutter Rust Bridge 1.80.1，取同一上游提交的 `bridge-artifact` |
| Android 媒体依赖 | vcpkg 上游工作流锁定 `9e593bb18ea69cc5095e012465dcd675a822ed0d`，目标 triplet 为 `arm64-android` 或 `x64-android` |

### 1. 恢复桥接源文件和依赖

使用与上游基线匹配的 `bridge-artifact`。构建时所用归档的 SHA-256 为 `0752C07208856C9CC9FCD8E18B76B8CA39733C215AB6C88AAD03797900A9C94E`。从归档将生成文件恢复到 `rustdesk-upstream/` 下原路径，例如 `src/bridge_generated.rs`、`src/bridge_generated.io.rs`、`flutter/lib/generated_bridge.dart`。若上游产物过期，使用锁定基线的上游桥接工作流重新生成。指南针新增的 Android 角色和录屏接口走手写 JNI。[锁定的桥接产物](https://github.com/rustdesk/rustdesk/actions/runs/48680129274/artifacts/16471966352) · [桥接工作流](rustdesk-upstream/.github/workflows/bridge.yml)

参照上游 Android 工作流安装 Flutter 3.24.5 对应补丁和 vcpkg 依赖。在 `rustdesk-upstream/flutter/` 运行 `flutter pub get --enforce-lockfile`。在有 Bash 构建环境的机器上，可从 `rustdesk-upstream/` 运行 `./flutter/build_android_deps.sh arm64-v8a` 或 `./flutter/build_android_deps.sh x86_64`，脚本需要 `VCPKG_ROOT` 和 `ANDROID_NDK_HOME`。构建 Rust 时，确保 `VCPKG_ROOT/installed` 包含目标 Android triplet 的依赖，尤其是 FFmpeg、AOM 和 libyuv。[Android 上游工作流](rustdesk-upstream/.github/workflows/flutter-build.yml) · [vcpkg 清单](rustdesk-upstream/vcpkg.json)

### 2. 编译对应 ABI 的 Rust 库

| Android ABI | Rust target | Rust 构建入口 | Flutter 平台参数 |
| --- | --- | --- | --- |
| `arm64-v8a` | `aarch64-linux-android` | `bash flutter/ndk_arm64.sh` | `android-arm64` |
| `x86_64` | `x86_64-linux-android` | `bash flutter/ndk_x64.sh` | `android-x64` |

在 `rustdesk-upstream/` 用 `rustup target add <Rust target>` 安装目标，再使用表中的目标脚本。脚本用 `cargo ndk` 构建，锁定依赖并开启 `flutter,hwcodec`。上游工作流使用 cargo-ndk 3.1.2。把输出的 `target/<Rust target>/release/liblibrustdesk.so` 改名为 `librustdesk.so`，放到 `flutter/android/app/src/main/jniLibs/<Android ABI>/`。同目录放入 NDK 对应 ABI 的 `libc++_shared.so`。

Windows 交叉编译需要特别处理以下几项。

- 在 Cargo 下载的 `hwcodec` 工作树中确认锁定提交是 `ec38ebaf2454269d4c5668a57e3813c6e5541be7`，应用 [Android 交叉编译补丁](rustdesk-upstream/res/hwcodec-android-cross-build.patch)。补丁使 FFmpeg 和编解码器探测使用 Android 目标配置。
- 对每个目标，用 NDK 从锁定的 `libsodium-sys` 自带源码构建 `libsodium.a`。在本地 Cargo 配置的 `[target.<Rust target>.sodium]` 节中设置 `rustc-link-lib = ["static=sodium"]` 和 `rustc-link-search = ["native=<该 ABI 的 libsodium.a 所在目录>"]`。Windows 宿主构建脚本使用宿主库。ARM64 triplet 的汇编工具链配置已在仓库里。
- Gradle 构建需要在 `PATH` 上找到 Cargo 并成功执行 `cargo metadata --locked`，以定位 `rustls-platform-verifier-android` 的 Maven 目录。用副本或独立缓存调试依赖，避免把机器私有路径写进锁文件。[Cargo 构建脚本覆盖](https://doc.rust-lang.org/cargo/reference/build-scripts.html#overriding-build-scripts)

### 3. 分别打包和验签

从 `rustdesk-upstream/flutter/` 构建 ARM64 两个调试 APK。x86‑64 把平台参数换成 `android-x64`。

```sh
flutter build apk --debug --flavor receiver --target-platform android-arm64 --split-per-abi
flutter build apk --debug --flavor controller --target-platform android-arm64 --split-per-abi
```

Windows 实际打包使用 `flutter/android/` 下的 Gradle 任务，ARM64 示例为 `gradlew.bat :app:assembleReceiverDebug :app:assembleControllerDebug -Ptarget-platform=android-arm64 -PcompassBuildAbi=arm64-v8a`。x86‑64 使用 `-Ptarget-platform=android-x64 -PcompassBuildAbi=x86_64`。Flutter APK 通常出现在 `flutter/build/app/outputs/flutter-apk/`，Gradle 直出包出现在 `flutter/build/app/outputs/apk/<flavor>/debug/`。

对两种角色都运行 `apksigner verify --verbose <apk>`、`zipalign -c -P 16 4 <apk>` 和 `aapt dump badging <apk>`。核对包名、ABI 和三个原生库 `libflutter.so`、`librustdesk.so`、`libc++_shared.so`。APK、SDK、缓存、签名文件和本机配置使用本地目录。

## 测试与开发交接

| 验证项 | 现在的证据 |
| --- | --- |
| 四个 APK 安装产物 | 两个 ABI 各两端（均以最新 `-O2` 编译），签名、16 KB `zipalign` 与 ELF `0x4000` 对齐全通过，详见 [STATUS.md](STATUS.md) |
| RustDesk x86‑64 联测 | 3 台 Android 16 模拟器已通过静止同入、旋转恢复、仲裁开/关及切换、单端撤销/恢复，以及状态栏与端内停止分享；同会话配对 A/B 中位延迟降为 `338.5 ms` |
| 受控端系统授权 | 已验证受控端状态栏停止与端内停止均清空 `MediaProjection`、退出监听并触发控制端断开（无残余画面） |
| 仲裁与零拷贝单测 | Kotlin JVM 手势场景、Rust `VideoFrameRaw`（`tests/compass/slot_test.py`）、Dart 静态分析与 `stats.py` 均通过 |
| 双控真机、跨网与编码 | ARM64 真机、硬件 H.265 MediaCodec、真实 Tailscale 跨网及手势中自然抬手路径仍待真机验收 |

接手时先读 STATUS.md 的「指南针」段，再从上表定位对应代码。保留现有的设备角色、系统本地授权和停止分享入口，避免改动与 Android 双控无关的上游代码。优先按以下顺序验证。

1. 用一台受控设备和两台控制设备加入同一个 tailnet。先验证未授权设备不可连接，受控端录屏授权前也不可连接。
2. 保持两条会话同时打开。让两台控制端分别点击或拖动同一个前台测试 App，记录受控端触控事件和两台控制端的画面变化。
3. 做交叉长拖动。仲裁开时检查原手势的完整性，关时检查第二个手势能否打断。手势进行中分别测试两种方向的开关切换，检查变更在结束或取消后生效。
4. 测试一台客户端断开、从名单移除、录屏中止和 Tailnet 地址消失。检查受影响会话是否关闭及其余合法会话是否按预期工作。
5. 至少让一台真机走独立 Wi‑Fi 或移动数据，根据 RustDesk 会话日志记录真实路径、分辨率、H.265／AV1 协商结果和有无静止帧。

若出现在 App 中能输入但画面不动，先用 `adb -s <serial> shell dumpsys media_projection` 检查 Android 当前投影。早期版本在 Android 16 上曾因第二个录屏虚拟显示接管屏幕而冻结画面。模拟器上可用 `adb -s <serial> exec-out screencap -p` 取单张快照来排查。保持测试记录标注具体 APK 和该轮实际跑到的步骤。

### hbbs、hbbr 与许可

- 官方 Linux x86‑64 服务端 1.1.16 的两个程序在一台无 root、16 KB 页的 Android 16 x86‑64 模拟器执行 `--help` 均出现段错误。ARM64 Android、Termux/PRoot 和原生移植仍未实测。当前指南针使用 tailnet 直连。若后续确实需要按 RustDesk ID 会合或中继，可单独在私网 Linux 主机运行 RustDesk 服务端，并为定制客户端补齐和验证 ID/中继配置。[官方服务端发行版](https://github.com/rustdesk/rustdesk-server/releases/tag/1.1.16) · [RustDesk 自托管文档](https://rustdesk.com/docs/en/self-host/)
- RustDesk 及此处基于它的改动使用上游 AGPL‑3.0 条款。保留上游许可、版权和依赖声明。Tailscale 客户端独立安装。[RustDesk 许可证](rustdesk-upstream/LICENCE)
