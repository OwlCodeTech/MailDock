# MailDock

极简、高颜值、纯本地运行的多邮箱统一收信与智能验证码桌面工具（Windows）。

## 核心特性

- **多邮箱不限个数接入（严格只读）**：
  - 内置快捷模板：**Gmail**（IMAP + App Password）、**QQ 邮箱**（IMAP + 授权码）、**163 / 126 邮箱**（IMAP + 授权码，自动发送 RFC 2971 `IMAP ID` 规避 `Unsafe Login`）、**Outlook / Hotmail**（官方 OAuth 2.0 PKCE 授权 + Refresh Token 自动续期）、**自定义 IMAP**（支持 Implicit TLS / STARTTLS）。
  - 全程采用 `EXAMINE INBOX` + `BODY.PEEK[]`，绝不删信、绝不修改邮箱服务器上的未读状态。
  - 支持给每个邮箱自定义备注名称和颜色标签。
- **统一收件箱 + 智能验证码提取**：
  - 顶部「全部收件箱」统一时间线、一键「验证码收件箱」视图、左侧单账号筛选与本地全文关键词搜索。
  - 中英文多规则识别 4~8 位验证码（过滤年份、日期、金额、色值、手机号、URL 等常见误报），在邮件列表卡片与正文顶部高亮展示并支持**一键复制**；新验证码到达时弹出 Windows 桌面通知。
  - 基于 `UIDVALIDITY` + `UID` 增量拉取，每邮箱默认缓存最新 30 封邮件于本地 SQLite，支持手动刷新与可配置低频轮询（默认 60 秒）。
- **网络代理与本地安全**：
  - 支持全局 HTTP / SOCKS5 代理（含认证）及**按账号单独开关是否走代理**（例如 QQ / 163 直连、Gmail / Outlook 走代理）。
  - **纯本地直连，零第三方服务器**：所有密码、授权码、OAuth Token、代理密码均通过 **Windows DPAPI** 加密后落盘，前端 WebView 永不接触明文凭据。
  - HTML 邮件正文先经服务端 `ammonia` 净化，再在 **`<iframe sandbox="">`** 中隔离渲染；默认拦截远程追踪图片，支持单封邮件按需加载。
- **桌面体验**：
  - Linear / Arc / Apple Mail 风格极简三栏布局，支持浅色 / 深色 / 跟随系统主题。
  - 支持系统托盘常驻、关闭窗口最小化到托盘以及快捷键（`Ctrl+R` 刷新、`Ctrl+K` 搜索、`↑/↓` 切换邮件）。

## 技术栈

- **桌面壳与后端**：Tauri 2 + Rust (`async-imap`, `mail-parser`, `ammonia`, `tokio-rustls`, `tokio-socks`, `reqwest`, `rusqlite` bundled, `windows-sys` DPAPI)
- **前端**：React 19 + TypeScript + Tailwind CSS v4 + Vite 6 + Lucide Icons

## 本地开发与构建

前置要求：Windows 10/11、Node.js 22+、`pnpm`、Rust 工具链、Visual Studio C++ Build Tools、WebView2 Runtime。

```powershell
# 安装前端依赖
pnpm install

# 启动桌面端开发模式
pnpm tauri dev

# 运行后端单元测试
cargo test --manifest-path src-tauri/Cargo.toml --lib

# 构建生产安装包
pnpm tauri build
```

## Outlook / Hotmail OAuth 2.0 个人 Client ID 配置提示

1. 前往 Azure Portal → **Microsoft Entra ID** → **应用注册（App registrations）** → **新注册**。
2. 受支持的账户类型选择 **“仅限个人 Microsoft 账户”**（对应租户 `consumers`）或 **“任何组织目录中的账户和个人 Microsoft 账户”**（对应租户 `common`）。
3. 重定向 URI 平台选择 **移动和桌面应用程序（Mobile and desktop applications）**，填写 `http://localhost`。
4. 在 **API 权限** 中添加 Microsoft Office 365 / Exchange 委托权限 `IMAP.AccessAsUser.All` 与 `offline_access`。
5. 复制 **应用程序（客户端）ID** 填入 MailDock 的 Outlook 账号配置中即可完成本地浏览器 OAuth 登录。
