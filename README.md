# MailDock

<p align="center">
  <strong>v1.0.0 · 本地优先、后台只读同步、支持日常收发与删除的多邮箱统一收发、智能验证码捕获、账密库与附件中心跨平台工具（Windows / Ubuntu Linux / macOS / iPadOS / iPhone / Android 全平台六端覆盖）</strong>
</p>

<p align="center">
  <a href="https://github.com/OwlCodeTech/MailDock/releases/tag/v1.0.0"><img src="https://img.shields.io/badge/Release-v1.0.0-3f444d?style=flat-square" alt="Release v1.0.0" /></a>
  <img src="https://img.shields.io/badge/Windows-Tauri%202%20%2B%20React%2019-225cc7?style=flat-square" alt="Windows Desktop" />
  <img src="https://img.shields.io/badge/Linux-Ubuntu%2022.04%2B%20(.deb%20%2F%20AppImage)-e95420?style=flat-square" alt="Linux Desktop" />
  <img src="https://img.shields.io/badge/macOS-14%2B%20(Universal)-1f2328?style=flat-square" alt="macOS 14+ Native" />
  <img src="https://img.shields.io/badge/iPadOS-17%2B-4448a8?style=flat-square" alt="iPadOS 17+ Native" />
  <img src="https://img.shields.io/badge/iPhone-iOS%2017%2B-4a657c?style=flat-square" alt="iPhone iOS 17+ Native" />
  <img src="https://img.shields.io/badge/Apple-SwiftUI%20%2B%20UniFFI-7d4a6d?style=flat-square" alt="Apple SwiftUI + UniFFI" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose%20(API%2026%2B)-2e6f5b?style=flat-square" alt="Android Native" />
  <img src="https://img.shields.io/badge/Core-Rust%20%2B%20SQLite%20WAL-b84a39?style=flat-square" alt="Rust Core" />
</p>

<p align="center">
  <a href="#界面预览">界面预览</a> ·
  <a href="#核心特性">核心特性</a> ·
  <a href="#下载与安装">下载与安装</a> ·
  <a href="#架构设计">架构设计</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="#自定义域名与无限别名邮箱cloudflare-最佳实践">自定义域名与别名</a> ·
  <a href="#安全与隐私">安全与隐私</a>
</p>

---

**MailDock** 面向需要同时管理多个个人或开发测试邮箱、处理日常邮件收发与频繁查收登录验证码及附件的用户打造，实现 **全平台六端覆盖**（**Windows / Ubuntu Linux / macOS / iPadOS / iPhone / Android**），统一基于共享纯 Rust 核心（`crates/maildock-core`）提供跨平台一致的原生体验：

- **后台只读同步、显式收发与回收站管理**：后台拉信仍严格采用只读 `EXAMINE` + `BODY.PEEK[]`，绝不篡改服务器 `\Seen` 已读标记，多端同时在线无冲突；仅在用户主动操作时，执行显式 SMTP 发信或 IMAP 移至回收站、放回原处、彻底删除与清空回收站（均带 `UIDVALIDITY` 安全校验）。
- **本地优先、零云端托管**：凭据仅保存在本机系统级安全存储（Windows DPAPI / Linux Secret Service 或 `0600` 本机密钥文件 / Apple Keychain + CryptoKit AES-256-GCM / AndroidKeyStore），多端同步通过离线加密二维码或 `.mdock` 文件完成。
- **三层本地智能通知与统一交互弹窗**：全本地零 API 成本的多信号推广分类器、三档通知模式（默认「智能重要」）与个人 VIP / 静音发件人规则，六端逻辑完全一致；Windows / Linux 与 macOS 桌面端以独立右下角不抢焦点悬浮窗（`notify-popup` / `NSPanel`）、iPhone / iPadOS 与 Android 移动端以单条交互系统通知直达 **复制验证码 / 标为已读 / 静音此发件人**，杜绝重复弹窗。
- **Rust 共享核心 + 原生 Apple 三端与 Android 端**：核心 IMAP / SMTP 同步与收发、MIME 解析、OTP 提取、本地智能通知过滤、SQLite WAL 与加密迁移沉淀在 `crates/maildock-core`；通过 `crates/maildock-uniffi`（UniFFI）同时驱动 **Apple 原生 SwiftUI 三端（macOS / iPadOS / iPhone）** 与 **Android 原生 Jetpack Compose**（后台零 WebView、支持 16KB 页对齐）。

---

## 界面预览

### Windows 桌面端

| 三栏收件箱与多服务商接入 | 外观与主题色调色盘（WCAG 对比度引擎） | 文件 / 附件中心（左栏直达账密库） |
| :---: | :---: | :---: |
| <img src="docs/screenshots/desktop-inbox.png" alt="MailDock Windows 桌面端三栏收件箱" width="100%" /> | <img src="docs/screenshots/desktop-palette.png" alt="MailDock Windows 桌面端外观与主题色调色盘" width="100%" /> | <img src="docs/screenshots/desktop-vault-files.png" alt="MailDock Windows 桌面端文件与附件中心" width="100%" /> |
| 左侧文件夹/账密/附件导航与服务商树、中栏分类筛选与 `Ctrl+K` 快捷搜索、右栏阅读区与快捷键提示 | 浅色 / 深色 / 跟随系统切换、8 组克制预设色 + 自定义色板 / HEX 输入，实时计算 `AAA` 对比度 | 按邮箱与文件类型索引附件、按需下载与本地缓存清理；左侧导航直达每账号独立的「账密 / 记事本」 |

### Android 手机端（Pixel 真机）

<table>
  <thead>
    <tr>
      <th align="center">收件箱与扫码导入</th>
      <th align="center">主题色调色盘 Bottom Sheet</th>
      <th align="center">文件 / 附件中心</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td align="center" valign="top">
        <img src="docs/screenshots/android-inbox.png" width="250" alt="MailDock Android 收件箱与液态玻璃底部导航" /><br />
        <sub>支持从电脑端扫码一键加密导入或手动接入邮箱；底部采用 Android API 31+ 液态玻璃（Liquid Glass）悬浮胶囊导航</sub>
      </td>
      <td align="center" valign="top">
        <img src="docs/screenshots/android-palette.png" width="250" alt="MailDock Android 外观与主题色调色盘" /><br />
        <sub>半透明液态玻璃 Bottom Sheet，内置 8 组预设色、HSL 三滑块与 HEX 自定义调色板，提供按钮/验证码实时预览</sub>
      </td>
      <td align="center" valign="top">
        <img src="docs/screenshots/android-hub.png" width="250" alt="MailDock Android 文件与附件中心" /><br />
        <sub>按图片 / 视频 / 文档 / 音频 / 压缩包与已下载状态筛选邮件附件，支持按需拉取与一键清理本地缓存</sub>
      </td>
    </tr>
  </tbody>
</table>

> 注：以上 Windows 桌面端与 Pixel 真机截图均采集自零隐私数据的干净运行环境（不含任何个人邮箱地址、邮件正文、验证码或凭据信息）。

---

## 核心特性

### 跨端功能矩阵（全平台六端覆盖）

| 能力模块 | Windows / Linux 桌面端 | macOS 原生（SwiftUI + AppKit） | iPadOS 原生（SwiftUI） | iPhone 原生（SwiftUI） | Android 原生（Kotlin + Compose） |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **后台只读多邮箱同步** | 后台拉信严格采用 `EXAMINE` + `BODY.PEEK[]`，绝不改动服务器 `\Seen` 状态，多端同时在线无冲突 | 同源 Rust 核心，`EXAMINE` + `BODY.PEEK[]` 只读增量同步，绝不改动 `\Seen` 状态 | 同源 Rust 核心，短连接增量拉取（`UIDVALIDITY` + `last_uid`），绝不顶号 | 同源 Rust 核心，短连接增量拉取（`UIDVALIDITY` + `last_uid`），绝不顶号 | 同源 Rust 核心，短连接增量拉取（`UIDVALIDITY` + `last_uid`），绝不顶号 |
| **日常收发邮件（SMTP）** | 支持写新邮件、回复、回复全部、转发、抄送（Cc）与附件发送（最多 10 个 / 25 MB）；Gmail / QQ / 163 / 126 零额外配置直接复用授权码或应用密码，Outlook 支持 OAuth 2.0 `SMTP.Send` XOAUTH2，自定义邮箱支持可选 SMTP 服务器/端口覆盖与按账号代理 | 同源 Rust SMTP 引擎，支持写信、回复/回复全部、转发、抄送（Cc）与附件发送（最多 10 个 / 25 MB）；复用同套服务商免配模板、Outlook `SMTP.Send` XOAUTH2 与按账号代理 | 同源 Rust SMTP 引擎，支持写信、回复/回复全部、转发、抄送（Cc）与附件发送（最多 10 个 / 25 MB）；复用服务商免配模板、Outlook `SMTP.Send` XOAUTH2 与按账号代理 | 同源 Rust SMTP 引擎，支持写信、回复/回复全部、转发、抄送（Cc）与附件发送（最多 10 个 / 25 MB）；复用服务商免配模板、Outlook `SMTP.Send` XOAUTH2 与按账号代理 | 同源 Rust SMTP 引擎，支持写信、回复/回复全部、转发、抄送（Cc）与附件发送（最多 10 个 / 25 MB）；复用同套服务商免配模板、Outlook `SMTP.Send` XOAUTH2 与按账号代理 |
| **工作台布局、回收站与高频交互** | 三栏工作台（关闭阅读器 `×` / `Esc` 自动隐藏右侧空白并全宽展开邮件列表）；完整右键菜单（回复 `Ctrl+R` / 回复全部 `Ctrl+Shift+R` / 转发 `Shift+F` / 标星 `S` / 已读未读 `U` / 复制验证码 / 查看发件人往来邮件 / 移至回收站或彻底删除 `Del` / 回收站内 **放回原处** / 复制发件人 / 打印 `Ctrl+P`）；回收站支持按范围 **清空回收站**（二次确认）与 **放回原处**（记住本机删除来源，带 `UIDVALIDITY` 校验） | 原生三栏工作台：关闭详情（`×` / `Esc`）自动全宽展开、左侧加粗邮箱来源分组、完整右键菜单与原生快捷键（`⌘N` 写信、`⌘R` / `⇧⌘R` / `⇧⌘F`、`⇧⌘C` 复制验证码、`⌘K` 搜索、`⌥⌘R` 刷新、`⌘1~3` 切工作区、`Esc`）；回收站支持按范围 **清空回收站**（二次确认）与 **放回原处**（带 `UIDVALIDITY` 校验） | 横竖屏 / 分屏（Split View） / 台前调度（Stage Manager）自适应分栏（`NavigationSplitView`，关闭右侧详情自动全宽展开，紧凑宽度自动切单栏压栈）；外接键盘快捷键（`⌘N` / `⌘R` / `⇧⌘R` / `⇧⌘F` / `⇧⌘C` / `⌘K` / `⌥⌘R` / `⌘1~3` / `Esc`）+ 触控板右键菜单 + 触控左滑直删（回收站二次确认彻底删除）、常规右滑已读/星标、回收站右滑 **放回原处** 与 **清空回收站** | 单手悬浮液态玻璃底栏 + 写邮件悬浮按钮；抽屉式文件夹 / 回收站与加粗邮箱来源切换；左滑直接删除（回收站二次确认彻底删除，带 `UIDVALIDITY` 校验）、常规右滑已读/星标、回收站专属右滑 **放回原处** 与 **清空回收站**；长按完整快捷菜单 | 悬浮液态玻璃底栏与写信按钮；左滑直接移至回收站（回收站内二次确认彻底删除，带 `UIDVALIDITY` 校验）；常规视图右滑二段回弹（短滑切已读/未读、长滑加星标，越阈震动反馈）；回收站支持 **清空回收站**（二次确认）与右滑单段 / 长按面板 / 详情顶栏 **放回原处**；长按液态玻璃快捷面板 |
| **自动刷新、统一交互弹窗与远程图片** | 默认 30 秒自动轮询 + 窗口获焦节流同步；独立无边框透明置顶、不抢焦点的右下角交互浮窗（`notify-popup`，即使主窗口隐藏在系统托盘也可浮现于所有应用之上），单一提醒绝不重复弹窗，支持一键 **复制验证码 / 标为已读 / 静音此发件人**、悬停暂停收起与点击定位正文；默认自动加载远程图片（可在设置中切回拦截追踪像素） | 默认 30 秒自动轮询；桌面右下角不抢焦点独立透明置顶浮窗（`NSPanel`）单弹窗提醒（主窗关闭常驻菜单栏时亦可浮现，支持一键 **复制验证码 / 标为已读 / 静音发件人**、悬停暂停倒计时与点击定位正文；无可用面板时回退系统通知）；默认自动加载远程图片（可切回拦截） | 前台 30 秒轮询 + `BGAppRefreshTask` 后台刷新；`UNUserNotificationCenter` 单条交互系统通知，免开 App 直接一键 **复制验证码 / 标为已读 / 静音此发件人**，杜绝重复弹窗；默认自动加载远程图片（可切回拦截） | 前台 30 秒轮询 + `BGAppRefreshTask` 后台刷新；`UNUserNotificationCenter` 单条交互系统通知，锁屏/通知栏直接一键 **复制验证码 / 标为已读 / 静音此发件人**，设置内置系统通知与后台刷新状态检查；默认自动加载远程图片（可切回拦截） | 默认 30 秒前台生命周期轮询 + 后台同步刷新；单条高优先级系统 Heads-up 横幅通知（`BigTextStyle` 正文预览），在通知栏或锁屏直接一键 **复制验证码 / 标为已读 / 静音此发件人**，内置后台保活快捷引导；默认自动加载远程图片（可切回拦截） |
| **三层本地智能通知过滤** | 共享 Rust 核心本地多信号推广分类（零云端/零 API 成本）、三档通知模式（仅验证码 / **智能重要（默认）** / 全部新邮件）、垃圾箱仅放行验证码，以及完整邮箱/域名级 VIP 与静音发件人规则（静音后验证码仍穿透） | 同源 Rust 过滤引擎与一致三档模式、VIP / 静音发件人规则及垃圾箱验证码穿透；规则本地持久化并随 `.mdock` / 二维码加密同步 | 同源 Rust 过滤引擎与一致三档模式、VIP / 静音发件人规则及垃圾箱验证码穿透；规则本地持久化并随 `.mdock` / 二维码加密同步 | 同源 Rust 过滤引擎与一致三档模式、VIP / 静音发件人规则及垃圾箱验证码穿透；规则本地持久化并随 `.mdock` / 二维码加密同步 | 同源 Rust 过滤引擎与一致三档模式、VIP / 静音发件人规则及垃圾箱验证码穿透；规则本地持久化并随 `.mdock` / 二维码加密同步 |
| **邮箱服务商兼容与代理** | Gmail（应用密码）、Outlook / Hotmail（OAuth 2.0 PKCE 自动续期）、163 / 126（自动 RFC 2971 `IMAP ID`）、QQ（防频控低并发与抖动）、自定义 IMAP / SMTP、按账号 HTTP / SOCKS5 代理 | 全量兼容同套服务商模板、Outlook OAuth 2.0 PKCE（`ASWebAuthenticationSession`）、自定义 IMAP / SMTP 与按账号 HTTP / SOCKS5 代理；随机抖动轮询与互斥同步 | 全量兼容同套服务商模板、Outlook OAuth 2.0 PKCE（`ASWebAuthenticationSession`）、自定义 IMAP / SMTP 与按账号 HTTP / SOCKS5 代理；随机抖动轮询与互斥同步 | 全量兼容同套服务商模板、Outlook OAuth 2.0 PKCE（`ASWebAuthenticationSession`）、自定义 IMAP / SMTP 与按账号 HTTP / SOCKS5 代理；随机抖动轮询与互斥同步 | 全量兼容相同服务商模板、Outlook OAuth 2.0 PKCE、自定义 IMAP / SMTP 与按账号 HTTP / SOCKS5 代理；移动端默认单账号互斥锁、全局低并发与随机抖动（Jitter） |
| **智能验证码与魔法链接** | 中英文 OTP 规则提取、30 秒可视化新鲜度衰减、全局快捷复制（`Ctrl+Shift+C`）、右下角悬浮窗一键复制与安全登录链接识别 | 同源提取引擎、`⇧⌘C` 快捷复制、`MenuBarExtra` 近期验证码一键复制与 `NSPanel` 浮窗一键复制，安全 HTTPS 登录链接识别 | 同源提取引擎、外接键盘 `⇧⌘C` 快捷复制、系统通知一键复制验证码与安全 HTTPS 登录链接识别 | 同源提取引擎、列表/详情一键复制、系统通知一键复制验证码（免开 App）与安全 HTTPS 登录链接识别 | 同源提取引擎、独立高优先级「验证码」通知渠道、通知栏 **一键复制**（`BroadcastReceiver` 写入敏感剪贴板，免开 App） |
| **统一视图与星标保护** | 收件箱 / 所有未读 / 已加星标 / 垃圾邮件 / 已发送 / 草稿箱 / 回收站 + 全部 / 验证码 / 安全 / 账单 / 订单 / **推广** 分类筛选；本地星标免受自动裁剪清理 | 收件箱 / 所有未读 / 星标邮件 / 垃圾邮件 / 已发送 / 草稿箱 / 回收站 + 六类胶囊筛选与服务商分组；本地星标免裁剪保护 | 收件箱 / 所有未读 / 星标邮件 / 垃圾邮件 / 已发送 / 草稿箱 / 回收站 + 六类胶囊筛选与服务商分组；本地星标免裁剪保护 | 抽屉式快捷视图与全文件夹 + 六类胶囊筛选与服务商/账号过滤；分页加载与本地星标免裁剪保护 | 收件箱 / 验证码 / 未读 / 星标 / 全部 / 垃圾箱 / 回收站快捷视图、六类筛选与按账号筛选；严格分页（25 条/页）与星标免裁剪保护 |
| **账密库与凭据加密（Vault）** | 每账号独立加密「账密 / 记事本」（内置 16 位 CSPRNG 强密码生成器）；Windows 使用 **DPAPI**，Linux 使用 **Freedesktop Secret Service（GNOME Keyring / KWallet）**，无密钥环环境自动降级为 `0600` 权限 `.master.key`（目录 `0700`） | 共享账密库数据结构与 16 位强密码生成器；使用 **Apple Keychain** 硬件加密库（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）+ **CryptoKit AES-256-GCM** | 共享账密库数据结构与 16 位强密码生成器；使用 **Apple Keychain**（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）+ **CryptoKit AES-256-GCM** 加密存储 | 共享账密库数据结构与 16 位强密码生成器；使用 **Apple Keychain**（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）+ **CryptoKit AES-256-GCM** 加密存储 | 共享数据结构，本地由 `AndroidKeyStore`（AES-256-GCM）加密存储，支持 16 位 `SecureRandom` 强密码生成与随多端迁移同步 |
| **自定义域名与无限别名** | 自动识别转发邮件原收件别名（`To` / `X-Original-To` / `Delivered-To`，兼容 Gmail `+` 别名与 Apple 隐藏邮件），支持列表/阅读器展示、一键复制与 `Ctrl+K` 全文搜索；多域名配置随 `.mdock` / 二维码自动同步，账密库一键生成 `服务名-随机后缀@你的域名` + 16 位强密码 | 同源原收件别名识别、右键/阅读器一键复制与 `⌘K` 全文搜索；支持配置多域名并随加密包跨端同步，账密库一键生成专属别名 + 强密码 | 同源原收件别名识别、一键复制与 `⌘K` 全文搜索；支持配置多域名并随加密包跨端同步，账密库一键生成专属别名 + 强密码 | 同源原收件别名识别、一键复制与全文搜索；支持配置多域名并随加密包跨端同步，账密库一键生成专属别名 + 强密码 | 同源原收件别名识别与全文搜索，支持配置自定义别名域名并随多端加密包同步；账密库一键生成专属别名邮箱与 16 位强密码 |
| **文件 / 附件中心（Files Hub）** | 同步邮件时自动索引附件元数据，按邮箱与类型筛选，按需下载并隔离在规范路径沙箱目录中，支持一键清理缓存 | 同源附件索引，按邮箱与文件类型筛选，按需下载、系统打开与一键清理本地缓存 | 同源附件索引，按邮箱与文件类型筛选，按需拉取、系统预览/分享与缓存清理 | 同源附件索引，按类型与状态筛选，按需拉取不占空间，支持系统预览/分享与缓存清理 | 原生文件中心，按类型与已下载状态筛选，按需拉取不占空间，支持系统分享 / 打开与缓存清理 |
| **零服务器多端加密同步** | `Argon2id + deflate + AES-256-GCM`；支持按账号多选导出（含关联账密库、自定义域名与 VIP / 静音发件人规则）、12 位随机口令、离线多片轮播二维码、`.mdock` 加密文件与密文文本导入导出 | 同源加密迁移协议；支持按账号多选导出、生成离线多片轮播二维码、导出/导入 `.mdock` 加密文件与密文文本 | 同源加密迁移协议；**自适应旋转 `AVFoundation` 扫多段二维码**，同时支持 `.mdock` 文件、密文导入与反向加密导出 | 同源加密迁移协议；**`AVFoundation` 相机扫多段二维码**，同时支持 `.mdock` 文件、密文导入与反向加密导出 | CameraX 离线扫描轮播二维码、选择 `.mdock` 文件或粘贴密文导入，同时支持反向加密导出备份 |
| **托盘、自启、后台与推送** | 系统托盘常驻（Linux 无 AppIndicator 环境下自动优雅降级为普通窗口模式）、Windows HKCU 开机自启 / Linux XDG `~/.config/autostart/maildock.desktop`（兼容 `APPIMAGE` 真实路径）、单实例防重复启动、桌面端协同推送发送端（FCM 中继 / ntfy / Webhook，默认 AES-256-GCM 端到端加密） | `MenuBarExtra` 顶部菜单栏常驻（未读角标、同步状态、近期验证码一键复制、快速写信与关闭窗口常驻）+ `SMAppService` 登录自启；支持跨端 E2EE 推送密钥同步 | 纯原生 SwiftUI、后台零 WebView；`BGAppRefreshTask` 后台刷新（`com.maildock.ipad.refresh`）+ 单条交互系统通知；独立 Bundle ID（`com.maildock.ipad`）可与 iPhone 版共存 | 纯原生 SwiftUI、后台零 WebView；`BGAppRefreshTask` 后台刷新（`com.maildock.iphone.refresh`）、未读角标同步 + 单条交互系统通知 | 纯原生 Kotlin/Compose、后台零 WebView、16KB 页对齐 Rust 核心；Pixel / GMS 支持 FCM 零功耗唤醒；国产机支持前台轻量保活 + WorkManager + UnifiedPush + ntfy / WebSocket |
| **主题色调色盘与视觉** | 浅色 / 深色 / 跟随系统；8 组预设色（`graphite` / `ocean` / `sage` / `amber` / `terracotta` / `indigo` / `plum` / `slate`）+ 自定义 `#RRGGBB` 调色盘与 WCAG 对比度自适应 | 浅色 / 深色 / 跟随系统；同步支持 8 组预设色与自定义 `#RRGGBB` 调色盘、对比度自适应，搭配原生材质与 `.ultraThinMaterial` 液态玻璃浮窗 | 浅色 / 深色 / 跟随系统；同步支持 8 组预设色与自定义 `#RRGGBB` 调色盘、对比度自适应，支持触控板悬停反馈（`hoverEffect`） | 浅色 / 深色 / 跟随系统；同步支持 8 组预设色与自定义 `#RRGGBB` 调色盘、对比度自适应与 `.ultraThinMaterial` 悬浮液态玻璃胶囊底栏 | 同步支持 8 组预设色与自定义 `#RRGGBB` HSL 调色盘、深浅自适应对比度；Android API 31+ 原生 `RenderEffect` 液态玻璃顶栏与悬浮胶囊底栏 |

### 三层本地智能通知过滤与统一交互弹窗

所有过滤判定均在本地共享 Rust 核心（`crates/maildock-core`）完成，**零云端依赖、零 API 成本**，Windows、Linux、macOS、iPadOS、iPhone 与 Android 六端行为完全一致：

1. **Layer 1 · 本地多信号推广分类器**：综合检测 RFC 批量邮件头（`List-Unsubscribe`、`List-Id`、`Precedence: bulk/list/junk`、`Auto-Submitted` 及常见 ESP 群发头）、营销发件人前缀与退订/促销文本线索，将广告与订阅通讯自动归入 **推广（`Promotion`）** 分类；严格按 `Otp > Security > Billing > Order > Promotion > General` 优先级判定，避免账单邮件因自带退订页脚被误判。六端收件箱均提供 **「推广」** 分类筛选胶囊，方便随时抽查或批量清理被静默的推广邮件。
2. **Layer 2 · 三档通知模式与垃圾箱验证码穿透**：支持 **仅验证码**、**智能重要（默认：验证码、安全、账单、订单与真人直发弹窗；推广邮件及垃圾箱非验证码静默）**、**全部新邮件** 三档模式；垃圾箱（Junk）仅对验证码邮件放行提醒，避免登录验证码漏看。
3. **Layer 3 · 个人 VIP 与静音发件人规则**：支持按完整邮箱（`user@example.com`）或域名（`@domain.com`，精确邮箱优先于域名）配置 **VIP 始终提醒** 与 **静音发件人** 列表；被静音发件人发来的 **验证码邮件仍自动穿透放行**，防止登录锁死。规则本地持久化，并随 `.mdock` / 离线二维码加密包跨端同步。
4. **跨端统一单一交互提醒（无重复弹窗）**：
   - **Windows / Linux 桌面端**：独立无边框、透明、置顶且不抢焦点的右下角悬浮交互窗（`notify-popup`），即使 MailDock 缩进系统托盘也能清晰浮现于所有应用之上；支持一键 **复制验证码**、**标为已读**、**静音此发件人**、鼠标悬停暂停自动收起与点击定位正文（不再出现重复的页内卡片与普通系统通知）。
   - **macOS 原生端**：基于 AppKit `NSPanel` 实现独立无边框、透明、不抢焦点的右下角悬浮通知窗，支持一键 **复制验证码**、**标为已读**、**静音发件人**、悬停暂停倒计时与点击唤起定位正文，同时自动沉淀至 `MenuBarExtra` 近期验证码快捷复制列表（无可用面板时回退系统通知，绝不重复弹窗）。
   - **iPhone / iPadOS 原生端**：通过 `UNUserNotificationCenter` 投递单条交互式系统通知（`MAILDOCK_OTP` / `MAILDOCK_NEW_MAIL`），支持在锁屏或通知栏直接一键 **复制验证码**、**标为已读** 或 **静音此发件人**，结合 `BGAppRefreshTask` 后台刷新持续检查新邮件。
   - **Android 原生端（`versionCode 103`）**：单条高优先级系统 Heads-up 横幅通知，支持通知栏或锁屏直接一键 **复制验证码**（验证码邮件）与 **标为已读 / 静音此发件人**（重要新邮件），并在设置中提供后台保活快捷引导。

---

## 下载与安装

前往 GitHub Releases 获取官方预构建安装包：

- 最新版本入口：[https://github.com/OwlCodeTech/MailDock/releases/latest](https://github.com/OwlCodeTech/MailDock/releases/latest)
- `v1.0.0` 发布页：[https://github.com/OwlCodeTech/MailDock/releases/tag/v1.0.0](https://github.com/OwlCodeTech/MailDock/releases/tag/v1.0.0)

### `v1.0.0` 官方发布产物

| 安装包文件名 | 适用平台 | 说明 |
| :--- | :--- | :--- |
| `MailDock-v1.0.0-windows-x64-setup.exe` | Windows 10/11 (x64) | **推荐**。NSIS 安装包（简体中文 / 英文），支持自定义安装目录与静默安装参数（例如 `/S /D=F:\software\MailDock`） |
| `MailDock-v1.0.0-windows-x64.msi` | Windows 10/11 (x64) | 标准 Windows Installer（MSI）安装包 |
| `MailDock-v1.0.0-windows-x64-portable.zip` | Windows 10/11 (x64) | 免安装便携压缩包，解压后直接运行 |
| `MailDock-v1.0.0-linux-amd64.deb` | Linux / Ubuntu 22.04 / 24.04 (x86_64) | **Ubuntu 推荐**，`.deb` 安装包（基于 glibc 2.34 兼容构建，运行 `sudo apt install ./MailDock-v1.0.0-linux-amd64.deb` 安装） |
| `MailDock-v1.0.0-linux-amd64.AppImage` | Linux (x86_64) | 免安装便携包（`chmod +x` 后运行；无 FUSE 环境可加 `APPIMAGE_EXTRACT_AND_RUN=1`） |
| `MailDock-v1.0.0-macos-universal.dmg` | macOS 14+ (Apple Silicon + Intel 通用) | 原生通用 `.dmg` 安装镜像（已 ad-hoc 签名；拖入 `/Applications` 后首次打开如提示未公证，可右键「打开」或运行 `xattr -cr /Applications/MailDock.app`） |
| `MailDock-v1.0.0-iphone-unsigned.ipa` | iOS 17+ (iPhone) | iPhone 原生无签名安装包（普通免费 Apple ID 通过 Sideloadly / AltStore / SideStore / TrollStore 自签安装，无需付费开发者账号） |
| `MailDock-v1.0.0-ipad-unsigned.ipa` | iPadOS 17+ (iPad) | iPad 原生无签名安装包（普通免费 Apple ID 通过 Sideloadly / AltStore / SideStore / TrollStore 自签安装，无需付费开发者账号；独立 Bundle ID `com.maildock.ipad`，可与 iPhone 版独立共存） |
| `MailDock-v1.0.0-android-arm64-v8a.apk` | Android 8.0+ (API 26+, ARM64) | 正式签名 Release APK（`versionCode 103`），16KB 页对齐（兼容 Android 15/16 及 Pixel 9/10 等新设备），含三层智能通知、通知栏一键已读/静音与回收站清空/放回原处 |

> 完整性校验：GitHub Release `v1.0.0` 附带的 `SHA256SUMS.txt` 涵盖上述全部 **9 个**官方二进制安装包的 SHA-256 校验值，下载后可按需核验。

### 多端快速上手

1. **在任意桌面端（Windows / Linux / macOS）接入邮箱**：安装并打开 MailDock，点击 **「+ 添加第一个邮箱」**，选择 Gmail / QQ / 163 / Outlook 或自定义 IMAP，填写授权码或完成 Outlook OAuth 登录。
2. **生成离线加密迁移包**：打开 **设置 → 多端同步 / 跨端加密同步**，勾选需要同步的邮箱账号（可选包含关联的账密库、代理、VIP / 静音规则与协同推送密钥），系统会自动生成 12 位随机加密口令并展示离线轮播二维码（或导出为 `.mdock` 加密文件）。
3. **移动端或另一台设备一键导入**：在 iPhone / iPadOS / Android 端点击 **「扫码导入」**（或导入 `.mdock` 文件 / 粘贴密文）并输入口令，全部账号配置将在本机通过 **Apple Keychain + CryptoKit AES-256-GCM** 或 **AndroidKeyStore** 重新加密落盘，全程不经过任何第三方服务器。

---

## 架构设计

```mermaid
flowchart LR
    subgraph Core["共享纯 Rust 核心 (crates/maildock-core)"]
        IMAP["后台只读 IMAP / 显式 Trash 删除\nSMTP 发信 / OAuth2 PKCE"]
        Parser["MIME 解析 / HTML 净化\nOTP 提取 · 三层智能通知过滤"]
        DB["SQLite WAL\n邮件 / 附件索引 / 账密库 Vault"]
        Crypto["Argon2id + deflate + AES-256-GCM\n离线二维码 / .mdock 迁移"]
        PushCore["E2EE 协同推送编码\nAES-256-GCM 脱敏负载"]
    end

    subgraph Desktop["桌面端 (Windows / Linux)"]
        Tauri["src-tauri (Tauri 2)\nDPAPI / Secret Service · 托盘\n右下角交互浮窗 (notify-popup)"]
        WebUI["src/ (React 19 + Tailwind v4)\n三栏收件箱 · 调色盘 · Vault · Files"]
        Tauri <--> WebUI
    end

    subgraph UniFFIBridge["共享 FFI 桥接层 (crates/maildock-uniffi)"]
        UniFFI["UniFFI + uniffi-bindgen\n生成 Kotlin / Swift 强类型绑定"]
    end

    subgraph Apple["Apple 原生三端 (apple/, SwiftUI + Keychain)"]
        XCFramework["MailDockCoreFFI.xcframework\n(iOS / iOS-Sim / macOS Universal)"]
        AppleShared["apple/Shared/\nCoreClient · Keychain AES-GCM · OAuth · 共享组件"]
        AppleIPhone["MailDock-iPhone (iOS 17+)\n液态玻璃底栏 · 抽屉 · 扫码 · BGAppRefreshTask"]
        AppleIPad["MailDock-iPad (iPadOS 17+)\n自适应分栏 · 键盘/触控板 · 旋转扫码 · 交互通知"]
        AppleMac["MailDock-macOS (macOS 14+)\n三栏 · MenuBarExtra · SMAppService · NSPanel 浮窗"]
        XCFramework <--> AppleShared
        AppleShared --> AppleIPhone
        AppleShared --> AppleIPad
        AppleShared --> AppleMac
    end

    subgraph Android["Android 原生端 (API 26+, 16KB 页对齐)"]
        KotlinUI["Kotlin + Jetpack Compose\nLiquid Glass · 后台零 WebView\nHeads-up 一键操作 · KeyStore"]
        PushRx["FCM / UnifiedPush / ntfy\n前台保活 + WorkManager"]
        KotlinUI <--> PushRx
    end

    subgraph Relay["可选自托管中继 (relay/)"]
        Worker["Cloudflare Worker / 自建 ntfy\n仅转发 E2EE 密文信封"]
    end

    Core <--> Tauri
    Core <--> UniFFI
    UniFFI <--> XCFramework
    UniFFI <--> KotlinUI
    PushCore -. "可选 E2EE 推送" .-> Worker
    Worker -. "Data-Only 密文" .-> PushRx
```

### 仓库目录结构

```text
MailDock/
├── .github/workflows/
│   ├── build-apple.yml         # macOS 15 自动构建工作流（UniFFI XCFramework、macOS 单测、Universal .dmg 与 iPhone / iPad 无签名 .ipa）
│   └── build-linux.yml         # Ubuntu 22.04 自动构建与 .deb / .AppImage 打包工作流
├── crates/
│   ├── maildock-core/          # 跨平台纯 Rust 核心（IMAP/SMTP/OAuth/OTP/三层智能通知/SQLite/Vault/附件/加密迁移/协同推送）
│   └── maildock-uniffi/        # Android & Apple 共享 UniFFI FFI 包装层与 uniffi-bindgen 工具（生成 Kotlin / Swift 绑定）
├── src-tauri/                  # Windows / Linux Tauri 2 桌面端壳（DPAPI / Secret Service、托盘优雅降级、右下角交互浮窗、HKCU / XDG 自启、NSIS/MSI & deb/AppImage 打包）
├── src/                        # 桌面端 React 19 + TypeScript + Tailwind v4 前端界面
├── apple/                      # Apple 原生三端 SwiftUI 工程（XcodeGen 驱动，macOS 14+ / iPadOS 17+ / iOS 17+）
│   ├── Generated/              # UniFFI 生成的 Swift 绑定与 C / modulemap 头文件
│   ├── Shared/                 # 三端共享 SwiftUI 视图、Store、Keychain AES-256-GCM 凭据库、ASWebAuthenticationSession 与通知协调器
│   ├── iPhone/                 # iPhone 专属液态玻璃底栏、抽屉切换、AVFoundation 扫码与 BGAppRefreshTask
│   ├── iPad/                   # iPadOS 专属自适应分栏、外接键盘快捷键、自适应旋转 AVFoundation 扫码与后台刷新
│   ├── macOS/                  # macOS 专属三栏工作台、MenuBarExtra、SMAppService 自启与 NSPanel 右下角浮窗
│   ├── Resources/              # 共享 Assets.xcassets 应用图标与强调色资源
│   ├── Tests/                  # MailDockTests macOS 共享核心与交互单元测试
│   └── project.yml             # XcodeGen 工程配置（定义 MailDock-iPhone / MailDock-iPad / MailDock-macOS / MailDockTests）
├── android/                    # Android 原生 Kotlin + Jetpack Compose 工程（minSdk 26 / targetSdk 34）
├── relay/                      # 可选零依赖自托管推送中继模板（Cloudflare Worker & ntfy 部署指南）
├── scripts/
│   ├── build-android-rust.ps1  # Windows 下 Android Rust 交叉编译（16KB 页对齐）与 Kotlin 绑定生成脚本
│   ├── build-android-rust.sh   # Linux / macOS 下 Android Rust 交叉编译与 Kotlin 绑定生成脚本
│   └── build-apple-rust.sh     # Apple 三端 Rust 静态库交叉编译、MailDockCoreFFI.xcframework 打包与 Swift 绑定生成脚本
└── docs/screenshots/           # 桌面端与 Pixel 真机界面截图
```

---

## 从源码构建

### 1. 桌面端（Windows / Linux）

#### Windows（10 / 11）

前置要求：Windows 10/11、Node.js 22+、`pnpm`、Rust 工具链、Visual Studio C++ Build Tools、WebView2 Runtime。

```powershell
# 安装前端依赖
pnpm install

# 启动桌面端开发模式
pnpm tauri dev

# 前端类型检查与生产资源构建
pnpm typecheck
pnpm build

# 运行全工作区 Rust 单元测试
cargo test --workspace

# 打包 Windows 生产安装包（NSIS .exe + MSI）
pnpm tauri build
```

#### Linux（Ubuntu 22.04 / 24.04）

前置要求：Ubuntu 22.04 / 24.04（x86_64）、Node.js 22+、`pnpm`、Rust 工具链，以及以下 Tauri 2 系统开发依赖：

```bash
# 安装 Ubuntu 22.04 / 24.04 编译与打包依赖
sudo apt-get update
sudo apt-get install -y \
  libwebkit2gtk-4.1-dev \
  libgtk-3-dev \
  libayatana-appindicator3-dev \
  librsvg2-dev \
  libssl-dev \
  libdbus-1-dev \
  patchelf \
  squashfs-tools \
  build-essential \
  pkg-config \
  file

# 安装前端依赖、类型检查与构建
pnpm install --frozen-lockfile
pnpm typecheck
pnpm build

# 运行全工作区 Rust 单元测试（含 Linux 密钥环 / 0600 密钥文件降级与 XDG 自启测试）
cargo test --workspace

# 打包 Ubuntu .deb 与便携 .AppImage
APPIMAGE_EXTRACT_AND_RUN=1 pnpm tauri build --bundles deb,appimage
```

### 2. Apple 三端（macOS / iPadOS / iPhone）源码构建

前置要求：macOS 14+（推荐 macOS 15 + Xcode 16+）、Rust stable 工具链、Homebrew 与 `xcodegen`。

```bash
# 1. 安装 Apple 全平台 Rust 编译目标与 XcodeGen
rustup target add aarch64-apple-ios aarch64-apple-ios-sim aarch64-apple-darwin x86_64-apple-darwin
brew install xcodegen

# 2. 编译 Rust 静态库、生成 Swift 绑定并打包 apple/Frameworks/MailDockCoreFFI.xcframework
#    （按需可附加 --targets macos 或 --targets ios,ios-sim 局部构建）
bash scripts/build-apple-rust.sh --release

# 3. 基于 apple/project.yml 生成 Xcode 工程
cd apple && xcodegen generate

# 4. 返回仓库根目录运行 macOS 单元测试（无开发者证书时可附加 ad-hoc 签名参数）
cd ..
xcodebuild test -project apple/MailDock.xcodeproj -scheme MailDock-macOS \
  -destination 'platform=macOS' CODE_SIGN_IDENTITY="-" CODE_SIGNING_REQUIRED=NO
```

生成 `apple/MailDock.xcodeproj` 后，可直接在 Xcode 中切换运行 `MailDock-macOS`、`MailDock-iPad` 或 `MailDock-iPhone` Scheme；命令行打包 macOS 通用 `.dmg` 与 iPhone / iPad 无签名 `.ipa` 的完整流程可参考 `.github/workflows/build-apple.yml`。

### 3. Android 原生端

完整环境要求、多 ABI 构建、ADB 无线调试与国产机保活指南请参阅 [android/README.md](android/README.md)。

- **自动 `nofcm` 降级**：当 `android/app/google-services.json` 不存在时，Gradle 会自动切换为 `nofcm` 变体（跳过 Google Services 插件与 Firebase 依赖），无需配置 Firebase 即可直接编译完整可安装 APK（支持本地定时拉取、前台保活、UnifiedPush 与 ntfy / WebSocket）。
- **可选 Release 签名**：构建 Release 包时，Gradle 会依次检查 `android/keystore.properties`、`MAILDOCK_KEYSTORE_PROPS` 指定路径、`~/.maildock-keys/keystore.properties`，或环境变量 `MAILDOCK_KEYSTORE_PATH` / `MAILDOCK_KEYSTORE_PASSWORD` / `MAILDOCK_KEY_ALIAS` / `MAILDOCK_KEY_PASSWORD`；未配置时仅输出未签名 Release 包，不阻断本地调试。

```powershell
# 1. 首次安装 Android ARM64 Target 与 cargo-ndk
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked

# 2. 编译 16KB 页对齐的 Rust 动态库并生成 Kotlin 绑定
powershell -ExecutionPolicy Bypass -File scripts/build-android-rust.ps1 -Release
# Linux / macOS: bash scripts/build-android-rust.sh --release

# 3. 运行单测、Lint 并构建 Debug / Release APK
Set-Location android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
# 已配置签名属性或环境变量时可构建正式签名包：
.\gradlew.bat assembleRelease
```

### 4. 可选：自托管协同推送中继（Cloudflare Worker / ntfy）

如需在桌面端捕获新验证码时秒级零功耗推送至手机端，仓库内置零依赖 Cloudflare Worker 转发模板（免费额度每日 10 万次请求）与自建 `ntfy` 配置方案，详见 [relay/README.md](relay/README.md)。

### 5. Outlook / Hotmail OAuth 2.0 Client ID 配置

1. 前往 Azure Portal → **Microsoft Entra ID** → **应用注册（App registrations）** → **新注册**。
2. 受支持的账户类型选择 **“仅限个人 Microsoft 账户”**（`consumers`）或 **“任何组织目录中的账户和个人 Microsoft 账户”**（`common`）。
3. 在 **身份验证（Authentication）** 添加 **移动和桌面应用程序（Mobile and desktop applications）** 重定向 URI：
   - Windows / Linux 桌面端：`http://localhost`
   - Apple 三端（macOS / iPadOS / iPhone，通过系统 `ASWebAuthenticationSession` 完成回调）与 Android 手机端：`maildock://oauth/callback`
4. 在 **API 权限** 中添加 Microsoft Office 365 / Exchange 委托权限 `IMAP.AccessAsUser.All`、`SMTP.Send` 与 `offline_access`（其中 `SMTP.Send` 用于启用 Outlook SMTP XOAUTH2 发信与回复）。
5. 复制 **应用程序（客户端）ID** 填入 MailDock 即可完成本地 OAuth 2.0 PKCE 授权与自动续期。

---

## 自定义域名与无限别名邮箱（Cloudflare 最佳实践）

如果你拥有自己的个人域名，可以以零月费方案为每个网站分配完全隔离的收件邮箱（例如 `github-k4m9@你的域名.com`、`openai-x7p2@你的域名.com`），兼顾防撞库、防垃圾邮件溯源与统一验证码查收。

### 1. 架构配合思路

- 通过 **Cloudflare Registrar** 注册成本价个人域名，并启用免费的 **Cloudflare Email Routing（Catch-all 全量转发）**；
- 将 `*@你的域名.com` 转发至你现有的主力收件箱（如 Gmail / Outlook / 163）；
- 在 **MailDock** 中以后台只读同步方式聚合主力邮箱，由 MailDock 自动解析原始收件别名、捕获登录验证码并提供按别名/域名全文搜索。

### 2. MailDock 内置联动能力

1. **多域名配置与多端加密同步**：前往 **设置 → 收信与缓存 → 自定义域名与无限别名** 添加你的域名（支持最多 20 个域名），域名列表会随 `.mdock` 文件或离线轮播二维码自动同步到 Windows / Linux / macOS / iPadOS / iPhone / Android 全平台六端。
2. **账密库一键生成「专属别名 + 强密码」**：在 **账密 / 记事本（Vault）** 新建网站记录时，点击 **「生成别名」** 即可按当前网站标题生成 `服务名-随机后缀@你的域名`（纯非 ASCII 标题自动降级为 8 位无歧义随机串），配合旁边的 **「生成强密码」** 一键完成隔离身份生成并加密留档。
3. **收件箱与阅读器自动识别与搜索**：解析 `To`、`X-Original-To` 与 `Delivered-To` 邮件头，自动在邮件列表展示精简别名标记、在阅读器顶部提供 **收件别名** 一键复制（即使未配置域名，也自动兼容单收件人转发、Gmail `+` 子地址与 Apple 隐藏邮件），并支持 `Ctrl+K` / `⌘K` 按别名或域名关键词直接检索。

### 3. 协同推送自定义域名

- 若部署了仓库内置的 `relay/cloudflare-worker` 协同推送中继，可直接在 Cloudflare 为该 Worker 绑定自定义域名（例如 `https://push.你的域名.com/v1/push`），避免默认 `*.workers.dev` 在部分网络环境下访问不稳定的问题；
- 若使用自建 `ntfy` 服务，也可通过 **Cloudflare Tunnel** 挂载到 `https://ntfy.你的域名.com`，统一收口在同一套域名体系下。

### 4. 安全与最小权限边界

- **只读转发、绝不索取 API Token**：Cloudflare Email Routing 仅负责只读收信转发（无需开放发信权限），MailDock **绝不索取、也不存储任何 Cloudflare API Token**；
- **泄露即单点封禁**：若某个网站的别名遭遇垃圾邮件或数据泄露，只需登录 Cloudflare Email Routing 后台对该单个别名添加 `Drop` 规则即可瞬间止损，无需迁移主力邮箱，且可在 MailDock 账密库中快速定位对应站点。

---

## 安全与隐私

- **本地 SQLite WAL + 系统级凭据加密**：邮件索引、账密库与账号配置全部存储在本地 SQLite WAL 数据库中；邮箱密码、OAuth Token、代理凭据与 Vault 密文分别由 **Windows DPAPI**、**Linux Freedesktop Secret Service（GNOME Keyring / KWallet）**、**Apple Keychain（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` 硬件隔离主密钥 + CryptoKit AES-256-GCM 密封加密）** 与 **AndroidKeyStore（AES-256-GCM）** 系统级安全存储隔离保护。Linux 端在首次初始化且无可用 Secret Service 时自动原子写入 `0600` 权限 `.master.key`（目录 `0700`，AES-256-GCM 信封加密）；若本地已存在 `maildock.db` 且系统密钥环处于锁定/不可访问状态，则拒绝静默生成新密钥并提示先解锁密钥环，防止误覆盖导致历史凭据无法解密。
- **凭据与智能过滤全本地、绝不上云**：MailDock 无官方中心化后端，邮箱账号密码与授权码绝不上传至任何服务器；三层推广分类与 VIP / 静音通知规则均在本地 Rust 核心离线执行，不调用外部云端分类 API；多端迁移通过用户临时生成的 12 位随机口令经 `Argon2id + deflate + AES-256-GCM` 本地离线加密。
- **后台同步严格只读、显式操作带校验**：日常收信仅用 `EXAMINE` + `BODY.PEEK[]`，绝不修改服务器 `\Seen` 已读状态；仅在用户显式触发删除、放回原处或清空回收站时才执行 `SELECT` + `UIDVALIDITY` 校验后操作远端 IMAP 与本地缓存，发信直连目标邮箱 SMTP 并支持按账号代理；附件按需下载并经过文件名净化与规范路径沙箱校验，防止路径穿越。
- **推送中继端到端加密**：即使启用自托管推送中继，桌面端也仅发送经 AES-256-GCM 加密的脱敏验证码信封，中继与 FCM 仅转发 `data` 密文字段，无法窥探验证码明文。
- **仓库清洁保障**：本仓库严格通过 `.gitignore` 隔离所有签名密钥、Keystore、`google-services.json`、本地数据库与个人运行缓存，不含任何私钥或个人隐私数据。
