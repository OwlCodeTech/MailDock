import { useState } from "react";
import {
  AlertCircle,
  BellRing,
  Check,
  CheckCircle2,
  Copy,
  Eye,
  EyeOff,
  KeyRound,
  Loader2,
  Lock,
  QrCode,
  RefreshCw,
  Send,
  ShieldCheck,
} from "lucide-react";
import {
  copyToClipboard,
  formatError,
  getOrCreatePushE2eeKey,
  regeneratePushE2eeKey,
} from "../lib/tauri";
import type { AppSettingsView, PushRelayMode } from "../types";

interface PushRelayPanelProps {
  settings: AppSettingsView;
  pushRelayEnabled: boolean;
  setPushRelayEnabled: (val: boolean | ((prev: boolean) => boolean)) => void;
  pushRelayMode: PushRelayMode;
  setPushRelayMode: (mode: PushRelayMode) => void;
  pushRelayUrl: string;
  setPushRelayUrl: (val: string) => void;
  pushRelayToken: string;
  setPushRelayToken: (val: string) => void;
  clearPushRelayToken: boolean;
  setClearPushRelayToken: (val: boolean) => void;
  pushDeviceToken: string;
  setPushDeviceToken: (val: string) => void;
  pushE2eeEnabled: boolean;
  setPushE2eeEnabled: (val: boolean | ((prev: boolean) => boolean)) => void;
  testingPush: boolean;
  testFeedback: { ok: boolean; message: string } | null;
  onSaveAndTest: () => Promise<void>;
  onKeyChanged: () => Promise<void>;
  onOpenTransferTab: () => void;
}

const PUSH_MODES: { id: PushRelayMode; label: string; desc: string }[] = [
  { id: "disabled", label: "关闭", desc: "仅桌面本地提醒" },
  { id: "fcmRelay", label: "FCM 中继", desc: "Pixel / GMS 推荐" },
  { id: "ntfy", label: "ntfy 实时推送", desc: "无 GMS 国产机" },
  { id: "webhook", label: "自定义 Webhook", desc: "自建服务端转发" },
];

export function PushRelayPanel({
  settings,
  pushRelayEnabled,
  setPushRelayEnabled,
  pushRelayMode,
  setPushRelayMode,
  pushRelayUrl,
  setPushRelayUrl,
  pushRelayToken,
  setPushRelayToken,
  clearPushRelayToken,
  setClearPushRelayToken,
  pushDeviceToken,
  setPushDeviceToken,
  pushE2eeEnabled,
  setPushE2eeEnabled,
  testingPush,
  testFeedback,
  onSaveAndTest,
  onKeyChanged,
  onOpenTransferTab,
}: PushRelayPanelProps) {
  const [showRelayToken, setShowRelayToken] = useState(false);
  const [revealedKey, setRevealedKey] = useState<string | null>(null);
  const [keyLoading, setKeyLoading] = useState(false);
  const [keyCopied, setKeyCopied] = useState(false);
  const [confirmRegenerate, setConfirmRegenerate] = useState(false);
  const [keyError, setKeyError] = useState<string | null>(null);

  const handleToggleEnabled = () => {
    setPushRelayEnabled((prev) => {
      const next = !prev;
      if (next && pushRelayMode === "disabled") {
        setPushRelayMode("fcmRelay");
      }
      return next;
    });
  };

  const handleRevealAndCopyKey = async () => {
    setKeyError(null);
    setKeyLoading(true);
    try {
      const key = await getOrCreatePushE2eeKey();
      setRevealedKey(key);
      await onKeyChanged();
      try {
        await copyToClipboard(key);
        setKeyCopied(true);
        window.setTimeout(() => setKeyCopied(false), 1800);
      } catch {
        // Key is still visible on screen even if clipboard fails
      }
    } catch (err) {
      setKeyError(formatError(err));
    } finally {
      setKeyLoading(false);
    }
  };

  const handleRegenerateKey = async () => {
    setKeyError(null);
    setKeyLoading(true);
    try {
      const nextKey = await regeneratePushE2eeKey();
      setRevealedKey(nextKey);
      setConfirmRegenerate(false);
      await onKeyChanged();
      try {
        await copyToClipboard(nextKey);
        setKeyCopied(true);
        window.setTimeout(() => setKeyCopied(false), 1800);
      } catch {
        // Ignore clipboard failure
      }
    } catch (err) {
      setKeyError(formatError(err));
    } finally {
      setKeyLoading(false);
    }
  };

  const handleCopyRevealedKey = async () => {
    if (!revealedKey) return;
    try {
      await copyToClipboard(revealedKey);
      setKeyCopied(true);
      window.setTimeout(() => setKeyCopied(false), 1800);
    } catch (err) {
      setKeyError(formatError(err));
    }
  };

  const urlPlaceholder =
    pushRelayMode === "fcmRelay"
      ? "https://maildock-push-relay.yourname.workers.dev/v1/push"
      : pushRelayMode === "ntfy"
        ? "https://ntfy.sh/your-private-topic"
        : "https://your-relay.example.com/v1/push";

  const showDeviceTokenField =
    pushRelayMode === "fcmRelay" || pushRelayMode === "webhook";

  return (
    <div className="space-y-4">
      {/* Privacy Callout */}
      <div className="flex items-start gap-2.5 rounded-xl border border-emerald-200/80 bg-emerald-50/70 px-3.5 py-2.5 text-xs leading-relaxed text-emerald-900 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-200">
        <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
        <span>
          邮箱密码与授权码永不上传云端；协同推送仅发送经 E2EE
          端到端加密的脱敏验证码提醒给手机端。
        </span>
      </div>

      {/* Master Enable Toggle */}
      <div className="flex items-center justify-between gap-3 rounded-xl border border-zinc-200/80 bg-zinc-50/60 px-3.5 py-3 dark:border-zinc-800 dark:bg-zinc-950/40">
        <div>
          <div className="flex items-center gap-1.5 text-xs font-semibold text-zinc-900 dark:text-zinc-100">
            <BellRing className="h-3.5 w-3.5 text-zinc-600 dark:text-zinc-400" />
            <span>启用桌面端协同推送</span>
          </div>
          <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
            桌面端捕获到新验证码后，立即通过自建中继或 ntfy 推送至手机端
          </div>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={pushRelayEnabled}
          onClick={handleToggleEnabled}
          className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
            pushRelayEnabled
              ? "bg-emerald-600 dark:bg-emerald-500"
              : "bg-zinc-300 dark:bg-zinc-700"
          }`}
        >
          <span
            className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform ${
              pushRelayEnabled ? "translate-x-4.5" : "translate-x-1"
            }`}
          />
        </button>
      </div>

      {/* Mode Selector */}
      <div>
        <label className="mb-1.5 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
          推送通道模式
        </label>
        <div className="grid grid-cols-2 gap-2">
          {PUSH_MODES.map((item) => {
            const active = pushRelayMode === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setPushRelayMode(item.id);
                  if (item.id === "disabled") {
                    setPushRelayEnabled(false);
                  }
                }}
                className={`flex flex-col items-start rounded-xl border px-3 py-2 text-left transition-colors ${
                  active
                    ? "border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-950"
                    : "border-zinc-200/90 bg-white text-zinc-700 hover:bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950 dark:text-zinc-300 dark:hover:bg-zinc-800/80"
                }`}
              >
                <span className="text-xs font-semibold">{item.label}</span>
                <span
                  className={`mt-0.5 text-[10.5px] ${
                    active
                      ? "text-zinc-300 dark:text-zinc-600"
                      : "text-zinc-400 dark:text-zinc-500"
                  }`}
                >
                  {item.desc}
                </span>
              </button>
            );
          })}
        </div>
      </div>

      {/* Endpoint & Auth Fields */}
      {pushRelayMode !== "disabled" && (
        <div className="space-y-3 rounded-xl border border-zinc-200/75 bg-zinc-50/50 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
          <div>
            <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
              {pushRelayMode === "ntfy"
                ? "ntfy Topic 推送地址 (HTTPS)"
                : "中继服务地址 (HTTPS)"}
            </label>
            <input
              type="url"
              value={pushRelayUrl}
              onChange={(e) => setPushRelayUrl(e.target.value)}
              placeholder={urlPlaceholder}
              className="h-8.5 w-full rounded-lg border border-zinc-200 bg-white px-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100"
            />
          </div>

          <div>
            <div className="mb-1 flex items-center justify-between gap-2">
              <label className="text-xs font-medium text-zinc-700 dark:text-zinc-300">
                Bearer Token（鉴权令牌）
              </label>
              {settings.pushRelayHasToken && (
                <div className="flex items-center gap-2">
                  <span className="inline-flex items-center gap-1 text-[11px] text-emerald-700 dark:text-emerald-400">
                    <ShieldCheck className="h-3 w-3" />
                    <span>已通过 Windows DPAPI 加密保存</span>
                  </span>
                  <label className="inline-flex cursor-pointer items-center gap-1 text-[11px] text-red-600 dark:text-red-400">
                    <input
                      type="checkbox"
                      checked={clearPushRelayToken}
                      onChange={(e) => {
                        setClearPushRelayToken(e.target.checked);
                        if (e.target.checked) {
                          setPushRelayToken("");
                        }
                      }}
                      className="h-3 w-3 rounded accent-red-600"
                    />
                    <span>清除令牌</span>
                  </label>
                </div>
              )}
            </div>
            <div className="relative flex items-center">
              <input
                type={showRelayToken ? "text" : "password"}
                value={pushRelayToken}
                disabled={clearPushRelayToken}
                onChange={(e) => setPushRelayToken(e.target.value)}
                placeholder={
                  clearPushRelayToken
                    ? "保存后将清除已存储的 Bearer Token"
                    : settings.pushRelayHasToken
                      ? "留空保持原令牌，或输入新令牌覆盖"
                      : "可选，对应 Worker RELAY_TOKEN 或 ntfy Access Token"
                }
                className="h-8.5 w-full rounded-lg border border-zinc-200 bg-white pr-9 pl-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none disabled:cursor-not-allowed disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100"
              />
              <button
                type="button"
                disabled={clearPushRelayToken}
                onClick={() => setShowRelayToken((prev) => !prev)}
                className="absolute right-2.5 text-zinc-400 hover:text-zinc-700 disabled:opacity-40 dark:hover:text-zinc-200"
                title={showRelayToken ? "隐藏" : "显示"}
              >
                {showRelayToken ? (
                  <EyeOff className="h-3.5 w-3.5" />
                ) : (
                  <Eye className="h-3.5 w-3.5" />
                )}
              </button>
            </div>
          </div>

          {showDeviceTokenField && (
            <div>
              <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
                {pushRelayMode === "fcmRelay"
                  ? "目标手机设备 FCM Token"
                  : "目标设备 Token / Topic（可选）"}
              </label>
              <input
                type="text"
                value={pushDeviceToken}
                onChange={(e) => setPushDeviceToken(e.target.value)}
                placeholder={
                  pushRelayMode === "fcmRelay"
                    ? "从 MailDock Android 设置页复制设备 FCM Registration Token"
                    : "可选，用于自定义中继路由到指定手机设备"
                }
                className="h-8.5 w-full rounded-lg border border-zinc-200 bg-white px-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100"
              />
            </div>
          )}
        </div>
      )}

      {/* E2EE Pairing Key Card */}
      <div className="space-y-3 rounded-xl border border-zinc-200/80 bg-zinc-50/60 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
        <div className="flex items-center justify-between gap-3">
          <div>
            <div className="flex items-center gap-1.5 text-xs font-semibold text-zinc-900 dark:text-zinc-100">
              <Lock className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
              <span>端到端加密配对密钥 (AES-256-GCM)</span>
              {(settings.pushE2eeHasKey || revealedKey) && (
                <span className="rounded-full bg-emerald-500/15 px-1.5 py-0.5 text-[10px] font-medium text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
                  已生成
                </span>
              )}
            </div>
            <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
              推送中继与 FCM 仅传输密文信封，仅配对的手机端可解密验证码
            </div>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={pushE2eeEnabled}
            onClick={() => setPushE2eeEnabled((prev) => !prev)}
            className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
              pushE2eeEnabled
                ? "bg-emerald-600 dark:bg-emerald-500"
                : "bg-zinc-300 dark:bg-zinc-700"
            }`}
          >
            <span
              className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform ${
                pushE2eeEnabled ? "translate-x-4.5" : "translate-x-1"
              }`}
            />
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => void handleRevealAndCopyKey()}
            disabled={keyLoading}
            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-2.5 text-xs font-medium text-zinc-700 transition-colors hover:bg-zinc-100 disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
          >
            {keyLoading ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <KeyRound className="h-3.5 w-3.5" />
            )}
            <span>查看/复制配对密钥</span>
          </button>

          {!confirmRegenerate ? (
            <button
              type="button"
              onClick={() => setConfirmRegenerate(true)}
              disabled={keyLoading}
              className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-2.5 text-xs font-medium text-zinc-600 transition-colors hover:border-amber-300 hover:bg-amber-50 hover:text-amber-800 disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-amber-500/40 dark:hover:bg-amber-500/10 dark:hover:text-amber-300"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>重新生成密钥</span>
            </button>
          ) : (
            <div className="inline-flex items-center gap-1.5 rounded-lg border border-amber-300/80 bg-amber-50/90 px-2 py-1 text-[11px] dark:border-amber-500/35 dark:bg-amber-500/10">
              <span className="text-amber-900 dark:text-amber-200">
                重置后需重新扫码配对手机
              </span>
              <button
                type="button"
                onClick={() => void handleRegenerateKey()}
                disabled={keyLoading}
                className="rounded bg-amber-600 px-2 py-0.5 font-medium text-white hover:bg-amber-700 disabled:opacity-50"
              >
                确认重置
              </button>
              <button
                type="button"
                onClick={() => setConfirmRegenerate(false)}
                disabled={keyLoading}
                className="rounded px-1.5 py-0.5 text-zinc-600 hover:bg-zinc-200/70 dark:text-zinc-300 dark:hover:bg-zinc-800"
              >
                取消
              </button>
            </div>
          )}
        </div>

        {revealedKey && (
          <div className="flex items-center gap-2 rounded-lg border border-zinc-200 bg-white px-2.5 py-2 dark:border-zinc-700 dark:bg-zinc-900">
            <code className="min-w-0 flex-1 truncate font-mono text-[11px] text-zinc-800 select-all dark:text-zinc-200">
              {revealedKey}
            </code>
            <button
              type="button"
              onClick={() => void handleCopyRevealedKey()}
              className="inline-flex shrink-0 items-center gap-1 rounded-md bg-zinc-100 px-2 py-1 text-[11px] font-medium text-zinc-700 hover:bg-zinc-200 dark:bg-zinc-800 dark:text-zinc-200 dark:hover:bg-zinc-700"
            >
              {keyCopied ? (
                <>
                  <Check className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
                  <span>已复制</span>
                </>
              ) : (
                <>
                  <Copy className="h-3 w-3" />
                  <span>复制</span>
                </>
              )}
            </button>
            <button
              type="button"
              onClick={() => setRevealedKey(null)}
              className="rounded-md px-1.5 py-1 text-[11px] text-zinc-400 hover:bg-zinc-100 hover:text-zinc-700 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
            >
              隐藏
            </button>
          </div>
        )}

        {keyError && (
          <div className="flex items-start gap-1.5 text-[11px] text-red-600 dark:text-red-400">
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <span>{keyError}</span>
          </div>
        )}

        <div className="flex items-center justify-between gap-2 border-t border-zinc-200/70 pt-2.5 text-[11px] text-zinc-500 dark:border-zinc-800/70 dark:text-zinc-400">
          <span>
            在「多端同步」导出二维码时勾选「包含推送配对」，手机扫码即可自动同步此密钥。
          </span>
          <button
            type="button"
            onClick={onOpenTransferTab}
            className="inline-flex shrink-0 items-center gap-1 font-medium text-zinc-800 underline-offset-2 hover:underline dark:text-zinc-200"
          >
            <QrCode className="h-3 w-3" />
            <span>去扫码同步</span>
          </button>
        </div>
      </div>

      {/* Save & Send Test Push Action */}
      <div className="space-y-2.5 pt-0.5">
        <div className="flex items-center justify-between gap-3">
          <p className="text-[11px] text-zinc-500 dark:text-zinc-400">
            测试推送将先保存当前配置，再发送一条加密测试验证码（000000）。
          </p>
          <button
            type="button"
            onClick={() => void onSaveAndTest()}
            disabled={testingPush}
            className="inline-flex h-8.5 shrink-0 items-center gap-1.5 rounded-lg border border-zinc-300 bg-white px-3 text-xs font-medium text-zinc-800 shadow-2xs transition-colors hover:bg-zinc-100 disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100 dark:hover:bg-zinc-800"
          >
            {testingPush ? (
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
            ) : (
              <Send className="h-3.5 w-3.5" />
            )}
            <span>保存并发送测试推送</span>
          </button>
        </div>

        {testFeedback && (
          <div
            className={`flex items-start gap-2 rounded-xl border px-3.5 py-2.5 text-xs ${
              testFeedback.ok
                ? "border-emerald-200/90 bg-emerald-50/80 text-emerald-900 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-200"
                : "border-red-200/90 bg-red-50/80 text-red-800 dark:border-red-500/25 dark:bg-red-500/10 dark:text-red-300"
            }`}
          >
            {testFeedback.ok ? (
              <CheckCircle2 className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
            ) : (
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
            )}
            <span className="break-words">{testFeedback.message}</span>
          </div>
        )}
      </div>
    </div>
  );
}
