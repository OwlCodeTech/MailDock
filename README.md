# MailDock

极简、高颜值、纯本地运行的多邮箱统一收信与智能验证码跨平台工具（**Windows 桌面端 + Android 手机端**）。

## 核心特性

- **多邮箱不限个数接入（严格只读、多端无冲突）**：
  - 内置快捷模板：**Gmail**（IMAP + App Password）、**QQ 邮箱**（IMAP + 授权码）、**163 / 126 邮箱**（IMAP + 授权码，自动发送 RFC 2971 `IMAP ID` 规避 `Unsafe Login`）、**Outlook / Hotmail**（官方 OAuth 2.0 PKCE 授权 + Refresh Token 自动续期）、**自定义 IMAP**（Implicit TLS / STARTTLS）。
  - 全端严格采用 `EXAMINE` + `BODY.PEEK[]`，绝不删信、绝不篡改服务器 `\Seen` 已读状态；电脑端与多台手机可同时登录同一批邮箱，互不顶号、互不冲突。
  - 移动端防风控策略：短连接增量拉取（`UIDVALIDITY` + `last_uid`）、单账号互斥锁（最大并发 1）、全局低并发上限（2）+ 轮询随机抖动（Jitter）与错峰启动。
- **跨平台共享核心 + Android 极致低内存架构**：
  - 邮件同步、MIME 解析、中英文验证码提取、安全链接识别、HTML 净化、SQLite WAL、端到端加密迁移与协同推送逻辑统一沉淀在纯 Rust 核心 `crates/maildock-core`。
  - **Android 端采用 UniFFI + 纯原生 Kotlin / Jetpack Compose UI**，后台同步与推送服务 **100% 纯原生零 WebView**；收件箱/验证码列表严格分页（25 条/页）与每账号 N 封缓存裁剪（默认 30 封）；正文默认纯原生文本阅读，仅在用户主动切换时按需挂载受限沙箱 HTML WebView 并在离开页面时销毁释放。
- **双体系推送（Pixel GMS + 国产机全兼容）与统一验证码通知**：
  - 独立高优先级「验证码」通知渠道，通知栏直接展示验证码与 **「一键复制」** 按钮（`BroadcastReceiver` 直接写入敏感剪贴板，无需打开 App），按 `account + message-id / uid` 去重，支持按邮箱开关通知。
  - **Pixel / GMS 机型**：支持标准 **Firebase Cloud Messaging (FCM)** 零功耗唤醒；支持桌面端协同推送（仅通过用户自托管中继发送 **AES-256-GCM 端到端加密** 的脱敏验证码负载，邮箱密码/授权码永不上云），仓库 `relay/` 内置轻量 Cloudflare Worker 转发模板。
  - **国产主流机型（小米 / 华为 / 荣耀 / OPPO / vivo）**：默认提供 **零服务器轻量前台保活服务（低存在感状态通知）+ WorkManager 兜底 + 电池优化/自启引导**；同时内置 **UnifiedPush** 与 **ntfy / WebSocket** 无 GMS 实时推送通道，并预留厂商推送 `OemVendorPushTransport` 抽象接口。
- **无设备数限制 & 加密二维码 / `.mdock` 一键迁移**：
  - 本地凭据完全隔离加密存储（Windows **DPAPI** / Android **AndroidKeyStore AES-256-GCM**）。
  - 桌面端与手机端支持 **Argon2id + deflate + AES-256-GCM** 端到端加密导出（离线多片轮播二维码 + `.mdock` 加密文件），手机扫码一次即可将全部邮箱账号、备注、色标、代理与协同推送密钥安全导入。

## 仓库结构

```text
MailDock/
├── crates/maildock-core/      # 跨平台纯 Rust 核心（IMAP/OAuth/OTP/SQLite/加密迁移/协同推送）
├── crates/maildock-uniffi/    # Android UniFFI FFI 包装层与 uniffi-bindgen
├── src-tauri/                 # Windows Tauri 2 桌面端壳（DPAPI、系统托盘、HKCU 开机自启）
├── src/                       # Windows 桌面端 React 19 + Tailwind v4 UI
├── android/                   # Android 原生 Kotlin + Jetpack Compose 工程（minSdk 26 / targetSdk 34）
├── relay/                     # 可选轻量自托管推送中继模板（Cloudflare Worker）
└── scripts/                   # Android Rust 交叉编译与 Kotlin 绑定生成脚本
```

## Windows 桌面端开发与构建

前置要求：Windows 10/11、Node.js 22+、`pnpm`、Rust 工具链、Visual Studio C++ Build Tools、WebView2 Runtime。

```powershell
# 安装前端依赖
pnpm install

# 启动桌面端开发模式
pnpm tauri dev

# 运行全工作区 Rust 单元测试
cargo test --workspace

# 前端类型检查与构建
pnpm typecheck
pnpm build

# 构建 Windows 生产安装包
pnpm tauri build
```

## Android 手机端构建与本地调试

完整步骤（含可选 `google-services.json` 自动降级编译、ADB 无线调试与国产机保活说明）请参阅 [android/README.md](android/README.md)。快速构建（无需 Firebase 配置即可直接打出可安装测试 APK）：

```powershell
# 1. 安装 Android Rust Target 与 cargo-ndk（首次）
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked

# 2. 编译 Rust 核心并生成 Kotlin 绑定（生产包可加 -Release）
powershell -ExecutionPolicy Bypass -File scripts/build-android-rust.ps1 -Release

# 3. 编译测试 APK 与运行单元测试（无 google-services.json 自动降级为 nofcm 模式）
Set-Location android
.\gradlew.bat testDebugUnitTest assembleDebug
```

产出的测试安装包位于 `android/app/build/outputs/apk/debug/app-debug.apk`。

## Outlook / Hotmail OAuth 2.0 Client ID 配置提示

1. 前往 Azure Portal → **Microsoft Entra ID** → **应用注册（App registrations）** → **新注册**。
2. 受支持的账户类型选择 **“仅限个人 Microsoft 账户”**（`consumers`）或 **“任何组织目录中的账户和个人 Microsoft 账户”**（`common`）。
3. 在 **身份验证（Authentication）** 添加 **移动和桌面应用程序（Mobile and desktop applications）** 重定向 URI：
   - Windows 桌面端：`http://localhost`
   - Android 手机端：`maildock://oauth/callback`
4. 在 **API 权限** 中添加 Microsoft Office 365 / Exchange 委托权限 `IMAP.AccessAsUser.All` 与 `offline_access`。
5. 复制 **应用程序（客户端）ID** 填入 MailDock 即可完成本地 OAuth 登录。
