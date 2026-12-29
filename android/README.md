# MailDock Android

MailDock Android 采用 **共享 Rust 核心（`maildock-core` + UniFFI）+ 纯原生 Kotlin / Jetpack Compose UI**，后台收信、推送唤醒与「一键复制」验证码通知全程 **零 WebView**，面向 Google Pixel（GMS）及主流国产安卓机型（小米 / 华为 / 荣耀 / OPPO / vivo）极致优化内存与后台存活率。

## 环境要求

- **JDK 17+**（已验证 JDK 23 + Gradle 8.11.1，字节码目标 JVM 17）
- **Android SDK**：`platforms;android-34`、`build-tools;34.0.0`
- **Android NDK**：`27.2.12479018`（构建脚本会自动探测 `$env:LOCALAPPDATA\Android\Sdk\ndk`）
- **Rust 工具链**：`rustup target add aarch64-linux-android` 与 `cargo install cargo-ndk --locked`

## 一键编译测试 APK（无需 Firebase 配置）

当 `android/app/google-services.json` **不存在** 时，Gradle 会自动降级为 **无 FCM（`nofcm`）模式**，跳过 Google Services 插件与 Firebase 运行时依赖，直接产出可安装的完整 APK（支持本地定时收信、前台保活、UnifiedPush 与内置 ntfy/WebSocket 推送）。

```powershell
# Windows PowerShell（仓库根目录执行）
powershell -ExecutionPolicy Bypass -File scripts/build-android-rust.ps1 -Release
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Set-Location android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

```bash
# Linux / macOS（仓库根目录执行）
bash scripts/build-android-rust.sh --release
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

- 调试安装包输出路径：`android/app/build/outputs/apk/debug/app-debug.apk`
- 多架构打包（可选）：先安装 `armv7-linux-androideabi` 和 `x86_64-linux-android`，再执行 `scripts/build-android-rust.ps1 -Release -Abis arm64-v8a,armeabi-v7a,x86_64`。
- 若仅改动 Kotlin 代码（未改 Rust 接口），可直接运行 `.\gradlew.bat assembleDebug`；未预编 `.so` 时 Gradle 也会自动调用脚本编译 `arm64-v8a`。

## 启用可选 Pixel / GMS Firebase Cloud Messaging (FCM)

1. 在 Firebase 控制台创建 Android 应用，包名填写 `com.maildock.android`。
2. 下载 `google-services.json` 放置到 `android/app/google-services.json`（该文件不纳入版本控制）。
3. 重新执行 `.\gradlew.bat assembleDebug` —— Gradle 会自动启用 `com.google.gms.google-services`、引入 `firebase-messaging-ktx` 并切入 `src/fcm` 实现（`BuildConfig.FCM_ENABLED = true`）。
4. 在手机端 **设置 → 推送通道与保活** 复制 FCM Device Token，并搭配仓库 [`relay/`](../relay/README.md) 中的 Cloudflare Worker 模板与桌面端 **协同推送** 即可实现毫秒级零功耗端到端加密提醒。

## 本地 ADB 无线调试与实机验证

1. 手机开启 **开发者选项 → 无线调试**，查看设备 IP 与调试端口（例如 `<IP>:33163`）。
2. 如首次连接，先执行一次配对：
   ```powershell
   adb pair <手机IP>:<配对端口>
   ```
3. 连接并安装 APK：
   ```powershell
   adb connect <手机IP>:33163
   adb -s <手机IP>:33163 install -r android/app/build/outputs/apk/debug/app-debug.apk
   adb -s <手机IP>:33163 shell am start -n com.maildock.android/.MainActivity
   ```
4. 实机内存与无 WebView 验证命令：
   ```powershell
   # 查看总 PSS 内存占用及进程内是否加载 WebView
   adb -s <手机IP>:33163 shell dumpsys meminfo com.maildock.android
   # 查看实时日志
   adb -s <手机IP>:33163 logcat --pid=$(adb -s <手机IP>:33163 shell pidof com.maildock.android)
   ```

## 国产机保活与多端配置导入

- **快速导入电脑端邮箱**：在桌面端 **设置 → 多端同步** 生成加密二维码或 `.mdock` 文件，在手机端 **设置 → 多端加密同步** 离线扫码或选择 `.mdock` 文件即可一键迁入全部邮箱、代理与 E2EE 推送配对密钥，本地自动以 `AndroidKeyStore` AES-256-GCM 重新加密存储。
- **国产机型保活**：在手机端 **设置 → 推送通道与保活** 开启「前台持续收信服务」，点击「关闭电池优化」与「打开本机自启动管理」按引导放行；如需无 GMS 实时推送，可直接配置 **UnifiedPush** 分发器或内置 **ntfy / WebSocket**。
