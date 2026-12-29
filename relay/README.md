# MailDock 自托管协同推送中继（Push Relay）

本目录提供一套**零依赖、极轻量化**的协同推送中继参考模板，用于在 MailDock Windows 桌面端捕获到新验证码时，以端到端加密（E2EE）的方式秒级推送至 Android 手机端。

## 隐私与安全模型

- **邮箱密码与授权码永不经过云端**：中继节点仅接收 MailDock 桌面端发送的脱敏验证码事件。
- **默认端到端加密（AES-256-GCM）**：桌面端先使用与手机配对的 32 字节密钥对验证码内容加密，中继节点与 Google FCM 仅能看到密文信封（`envelope`），无法读取验证码明文。
- **FCM 纯 Data-Only 高优先级推送**：Worker 仅发送 `android.priority = "HIGH"` 的 `data` 消息，**绝不写入 FCM `notification` 明文字段**，由手机端本地解密后再弹出系统通知。
- **恒定时间 Bearer 鉴权 + 16KB 体积限制**：防止未授权调用与超大报文滥用。

---

## 方案一：Cloudflare Workers 免费部署（推荐，Pixel / GMS 手机）

Cloudflare Workers 免费套餐提供 **每天 100,000 次请求**，个人使用完全免费，且无需维护服务器。

### 1. 准备 Firebase Service Account 凭据

1. 前往 [Firebase Console](https://console.firebase.google.com/) 打开与你编译的 MailDock Android 对应的 Firebase 项目（需已启用 **Firebase Cloud Messaging API (V1)**）。
2. 进入 **项目设置 → 服务账号（Service accounts）**，点击 **生成新的私钥**，下载 JSON 文件。
3. 从 JSON 文件中记录以下三个字段：
   - `project_id`
   - `client_email`
   - `private_key`（完整 PEM 字符串，包含 `-----BEGIN PRIVATE KEY-----` 与 `-----END PRIVATE KEY-----`）

### 2. 部署 Worker 与配置 Secrets

```bash
cd relay/cloudflare-worker
npx wrangler login
npx wrangler deploy
```

然后写入必要的加密环境变量（Secrets）：

```bash
# 必填：自定义一个强随机 Bearer Token（桌面端「协同推送 → Bearer Token」填相同值）
npx wrangler secret put RELAY_TOKEN

# FCM 通道必填（对应上一步下载的 Service Account JSON）
npx wrangler secret put FCM_PROJECT_ID
npx wrangler secret put FCM_CLIENT_EMAIL
npx wrangler secret put FCM_PRIVATE_KEY
```

如需将 `webhook` / `ntfy` 通道转发到其他上游服务，可额外配置：

```bash
npx wrangler secret put WEBHOOK_FORWARD_URL
npx wrangler secret put WEBHOOK_FORWARD_TOKEN
```

### 3. 验证与接入桌面端

1. 访问健康检查接口确认部署成功：
   ```bash
   curl https://maildock-push-relay.<your-subdomain>.workers.dev/health
   # 返回 {"ok":true,"service":"maildock-push-relay"}
   ```
2. 在 MailDock Windows 桌面端打开 **设置 → 协同推送**：
   - 开启 **启用桌面端协同推送**
   - 推送通道模式选择 **FCM 中继**
   - 中继服务地址填写：`https://maildock-push-relay.<your-subdomain>.workers.dev/v1/push`
   - Bearer Token 填写你设置的 `RELAY_TOKEN`
   - 目标手机设备 FCM Token 填写 MailDock Android 设置页显示的设备 Token
   - 点击 **保存并发送测试推送** 验证端到端链路
3. 打开 **设置 → 多端同步**，勾选 **包含协同推送与 E2EE 配对密钥**，使用手机扫码即可一键完成加密密钥配对。

---

## 方案二：自建或直连 `ntfy`（适合无 GMS 国产 Android 手机）

如果手机没有 Google Play 服务（GMS），可直接使用开源的 [ntfy](https://ntfy.sh/)（支持 Docker 一键自建或使用公共实例 + 强随机私密 Topic）：

1. 自建 `ntfy`（示例）：
   ```bash
   docker run -d --name ntfy -p 8080:80 binwiederhier/ntfy serve
   ```
   并在反向代理（Nginx / Caddy）上配置 HTTPS 证书。
2. 在 MailDock 桌面端 **设置 → 协同推送** 中选择 **ntfy 实时推送**：
   - 推送地址填写：`https://ntfy.your-domain.com/<随机私密Topic>`
   - 如开启了 ntfy 鉴权，在 Bearer Token 中填入 Access Token（`tk_...`）
   - 保持 **端到端加密 (AES-256-GCM)** 开启，即使经过公共 `ntfy.sh` 也不会泄露验证码明文。
3. 在手机端通过 **多端同步** 二维码导入推送配对配置与 E2EE 密钥即可实时接收。
