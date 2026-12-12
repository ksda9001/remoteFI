# 指南针 Android 多端远控状态

更新日期：2026-12-12

**最新进度（EasyTier 零配置无服务器版）**　[本次 EasyTier 集成、体验优化与三模拟器复测](指南针-修复复测.md) 已完成：彻底移除全部 Tailscale 代码与设置项，内置编译自官方 `v2.7.1` 的 `libeasytier_android_jni.so`（`no_tun = true`，无需 `VpnService` 权限与自建服务器）；构建期注入本地私密组网凭据与 4 个实测可达的中国公共引导节点，实现受控端/控制端开箱即用；后台最近任务与通知栏统一改名为「指南针」；控制端开启后自动连接并边缘到边缘全屏沉浸显示，同时修复了轻触 300 ms 延迟/连点卡按与改密秒级踢人。全套 `x86_64` 与 `arm64-v8a` 四包均通过 `apksigner verify`、`zipalign -c -P 16 4` 与全部 4 份 `.so` 的 16 KB ELF（`0x4000`）核验。ARM64 真机、硬件 H.265、中国真实 4G/5G NAT4 打洞路径与国产 ROM 后台保活仍须实机验收。下文历史记录中的旧 APK 哈希不再适用，最新哈希以下表为准。

## 最新交付 APK（EasyTier `v2.7.1` 内置版 · `-O2` 调试签名）

### x86‑64 模拟器测试包

| 安装包 | 项目内路径 | SHA-256 |
| --- | --- | --- |
| 受控端 | `release/compass-receiver-x86_64-debug.apk` | `3075779B35D2620530499D025C2ADBD15AD0D17949C17019F3AF0C10CF370D99` |
| 控制端 | `release/compass-controller-x86_64-debug.apk` | `291F9BCA2DCB2CD86B3061AD1534CB3755D8D473597C9559E8C06B7CD84C1597` |

### ARM64 真机测试包

| 安装包 | 项目内路径 | SHA-256 |
| --- | --- | --- |
| 受控端 | `release/compass-receiver-arm64-v8a-debug.apk` | `B9CC79072816FB5FF85E402E9B00186A53CC9F01693B0F62AC7573D420C1F375` |
| 控制端 | `release/compass-controller-arm64-v8a-debug.apk` | `F577B68CDAC366C9464AFED7DB2B38E9EAF3024A77DDA3ECC7A430865415D4B8` |

- 四份 APK 均通过 `apksigner verify --verbose`（v1/v2）、`zipalign -c -P 16 4`、`aapt dump badging`（`application-label:'指南针'`），并确认均包含 `libflutter.so`、`librustdesk.so`、`libeasytier_android_jni.so`、`libc++_shared.so`。
- 全部 4 份核心原生库（`x86_64` 与 `arm64-v8a` 各自的 `librustdesk.so`、`libeasytier_android_jni.so`）经 `llvm-readelf -l` 核验全部 `LOAD` 段按 `0x4000`（16 KB）对齐；`libeasytier_android_jni.so` 仅依赖系统基础库（`liblog.so` / `libdl.so` / `libm.so` / `libc.so`），导出全部 12 个 `Java_com_easytier_jni_EasyTierJNI_*` 符号。
- 本地私密组网配置（`compass-easytier.properties`）仅在构建期注入 APK `BuildConfig`，已加入 `.gitignore`，未提交至 Git 仓库。

## 指南针 EasyTier 版架构与验证摘要

- **角色拆分与零配置**：受控端 `com.carriez.flutter_hbb.compass.receiver` 与控制端 `com.carriez.flutter_hbb.compass.controller` 桌面/后台/通知栏名称均统一为「指南针」。受控端在 `MainApplication.onCreate()` 自动拉起 `CompassEasyTier`（固定虚拟 IP `10.126.126.1/24` + `[[proxy_network]] 127.0.0.1/32 -> 10.126.127.1/32`），Rust 直连服务锁定仅绑定回环 `127.0.0.1:21118` 且仅在 `MediaProjection` 有效时放行；控制端自动拉起 `CompassEasyTier`（`dhcp = true` + `[[port_forward]] 127.0.0.1:21118 -> 10.126.127.1:21118`），发现受控端后免点击自动连接并进入全屏沉浸画面。
- **三台 Android 16 模拟器真实 EasyTier 实测（无 `VpnService` / 无 `tun0` / 无 Tailscale）**：
  - 全新清数据安装后，三机不建 `tun0`、不改任何配置，控制端 1–2 秒自动通过中国公共 EasyTier 节点发现并接入受控端，双端同屏同步且 0 误触；
  - 实拍确认 Android 多任务卡片、前景服务通知与系统共享弹窗均显示「指南针」，无 `RustDesk` 残留；
  - 双端独立点击、80 ms 真实触控（141 ms 完成 `DOWN→UP`）、快速双击（无卡按）、仲裁开/关双向打断、横竖屏旋转均通过；
  - 修改受控端 EasyTier 密钥在 1.5 s 内同时踢出两台旧控制端，恢复默认配置后 1 s 自动重连；应用内停止与 Android 系统状态栏红色胶囊停止均立即清空 `MediaProjection` 并断开全部会话；
  - `ClockProbe` 真实中国公共 EasyTier 链路双端 49/49 帧 100% 有效（合并中位数 `547 ms`，P95 `877 ms`，含跨省公共中继与软件 AV1 编码）。
- 双端配置与使用见 [指南针安装说明](指南针-安装说明.md)。

## 历史记录：Java 原型与早期 RustDesk 基线

### Java 原型的 APK 与源码

- 测试版：安卓双控 0.1.0，包名 `net.norns.remotecontrol`，源码在 `android-mvp/src` 和 `mvp-core/src`，构建入口为 `android-mvp/build.ps1`。历史构建 SHA-256 为 `ABCA9FCDB8ED4B1C8328A5BA7B2E7E3C704C5FB688C7C75BA7E79ED5B48785DC`。
- 早期 3 模拟器端到端与单模拟器真机排查记录保留于仓库历史提交（`5e37bab`、`5ac818a`），包括 Android 16 `ContentRecordingController` 单录制会话限制的定位与解决。

### 同机运行 RustDesk `hbbs/hbbr` 历史结论

- 官方 1.1.16 Linux x86‑64 服务端二进制在无 root、16 KB 页的 Android 16 x86‑64 模拟器执行 `--help` 均段错误，当前指南针已全面采用内置 EasyTier 无服务器组网方案，不再需要 `hbbs/hbbr` 或外部 Tailscale 客户端。
