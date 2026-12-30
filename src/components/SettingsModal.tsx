import { useEffect, useRef, useState } from "react";
import {
  AlertCircle,
  BellRing,
  Globe,
  Loader2,
  Monitor,
  Moon,
  Palette,
  Plus,
  QrCode,
  RefreshCw,
  ShieldCheck,
  Sun,
  X,
} from "lucide-react";
import { normalizeAliasDomainInput } from "../lib/alias";
import {
  formatError,
  getPlatformInfo,
  getSettings,
  testPushRelay,
  updateSettings,
} from "../lib/tauri";
import { resolveIsDarkTheme } from "../lib/theme";
import { PushRelayPanel } from "./PushRelayPanel";
import { ThemePalettePicker } from "./ThemePalettePicker";
import { TransferPanel } from "./TransferPanel";
import {
  DEFAULT_PLATFORM_INFO,
  formatVaultBackendLabel,
  type AccountSummary,
  type AppSettingsView,
  type PlatformInfo,
  type ProxyProtocol,
  type PushRelayMode,
  type SettingsSection,
  type ThemeMode,
  type UpdateSettingsInput,
} from "../types";

interface SettingsModalProps {
  isOpen: boolean;
  initialSection: SettingsSection;
  isDarkTheme: boolean;
  settings: AppSettingsView;
  accounts: AccountSummary[];
  onClose: () => void;
  onSaved: (settings: AppSettingsView) => void;
  onSettingsUpdated?: (settings: AppSettingsView) => void;
  onPreviewThemeMode?: (theme: ThemeMode) => void;
  onPreviewAccent: (accent: string) => void;
  onChangeAccent: (accent: string) => void;
  onDataImported: () => Promise<void>;
}

const POLL_PRESETS = [15, 30, 60, 120, 300] as const;
const CACHE_PRESETS = [30, 50, 100, 200] as const;

export function SettingsModal({
  isOpen,
  initialSection,
  isDarkTheme,
  settings,
  accounts,
  onClose,
  onSaved,
  onSettingsUpdated,
  onPreviewThemeMode,
  onPreviewAccent,
  onChangeAccent,
  onDataImported,
}: SettingsModalProps) {
  const [section, setSection] = useState<SettingsSection>(initialSection);

  // Proxy fields
  const [proxyEnabled, setProxyEnabled] = useState(settings.proxyEnabled);
  const [proxyProtocol, setProxyProtocol] = useState<ProxyProtocol>(
    settings.proxyProtocol
  );
  const [proxyHost, setProxyHost] = useState(settings.proxyHost);
  const [proxyPort, setProxyPort] = useState(String(settings.proxyPort));
  const [proxyUsername, setProxyUsername] = useState(
    settings.proxyUsername ?? ""
  );
  const [proxyPassword, setProxyPassword] = useState("");
  const [clearProxyPassword, setClearProxyPassword] = useState(false);

  // Sync & Cache fields
  const [pollIntervalSec, setPollIntervalSec] = useState(
    String(settings.pollIntervalSec)
  );
  const [maxMessages, setMaxMessages] = useState(
    String(settings.maxMessagesPerAccount)
  );
  const [autoCopyOtp, setAutoCopyOtp] = useState(settings.autoCopyOtp);
  const [autoLoadRemoteImages, setAutoLoadRemoteImages] = useState(
    settings.autoLoadRemoteImages
  );
  const [aliasDomains, setAliasDomains] = useState<string[]>(
    settings.aliasDomains
  );
  const [aliasDomainInput, setAliasDomainInput] = useState("");
  const [aliasDomainBusy, setAliasDomainBusy] = useState(false);
  const [aliasDomainError, setAliasDomainError] = useState<string | null>(null);

  // Push Relay fields
  const [pushRelayEnabled, setPushRelayEnabled] = useState(
    settings.pushRelayEnabled
  );
  const [pushRelayMode, setPushRelayMode] = useState<PushRelayMode>(
    settings.pushRelayMode
  );
  const [pushRelayUrl, setPushRelayUrl] = useState(
    settings.pushRelayUrl ?? ""
  );
  const [pushRelayToken, setPushRelayToken] = useState("");
  const [clearPushRelayToken, setClearPushRelayToken] = useState(false);
  const [pushDeviceToken, setPushDeviceToken] = useState(
    settings.pushDeviceToken ?? ""
  );
  const [pushE2eeEnabled, setPushE2eeEnabled] = useState(
    settings.pushE2eeEnabled
  );
  const [testingPush, setTestingPush] = useState(false);
  const [pushTestFeedback, setPushTestFeedback] = useState<{
    ok: boolean;
    message: string;
  } | null>(null);

  // Appearance & System fields
  const [theme, setTheme] = useState<ThemeMode>(settings.theme);
  const [notifyOnOtp, setNotifyOnOtp] = useState(settings.notifyOnOtp);
  const [notifyOnNewMail, setNotifyOnNewMail] = useState(
    settings.notifyOnNewMail
  );
  const [closeToTray, setCloseToTray] = useState(settings.closeToTray);
  const [launchOnStartup, setLaunchOnStartup] = useState(
    settings.launchOnStartup
  );
  const [startMinimized, setStartMinimized] = useState(
    settings.startMinimized
  );
  const [outlookDefaultClientId, setOutlookDefaultClientId] = useState(
    settings.outlookDefaultClientId ?? ""
  );

  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [platformInfo, setPlatformInfo] = useState<PlatformInfo>(
    DEFAULT_PLATFORM_INFO
  );
  const wasOpenRef = useRef(false);

  useEffect(() => {
    let cancelled = false;
    void getPlatformInfo()
      .then((info) => {
        if (!cancelled) {
          setPlatformInfo(info);
        }
      })
      .catch(() => {
        // Keep safe default fallback
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const syncDraftFromSettings = (next: AppSettingsView) => {
    setProxyEnabled(next.proxyEnabled);
    setProxyProtocol(next.proxyProtocol);
    setProxyHost(next.proxyHost);
    setProxyPort(String(next.proxyPort));
    setProxyUsername(next.proxyUsername ?? "");
    setProxyPassword("");
    setClearProxyPassword(false);
    setPollIntervalSec(String(next.pollIntervalSec));
    setMaxMessages(String(next.maxMessagesPerAccount));
    setAutoCopyOtp(next.autoCopyOtp);
    setAutoLoadRemoteImages(next.autoLoadRemoteImages);
    setAliasDomains(next.aliasDomains);
    setAliasDomainInput("");
    setAliasDomainError(null);
    setPushRelayEnabled(next.pushRelayEnabled);
    setPushRelayMode(next.pushRelayMode);
    setPushRelayUrl(next.pushRelayUrl ?? "");
    setPushRelayToken("");
    setClearPushRelayToken(false);
    setPushDeviceToken(next.pushDeviceToken ?? "");
    setPushE2eeEnabled(next.pushE2eeEnabled);
    setTheme(next.theme);
    setNotifyOnOtp(next.notifyOnOtp);
    setNotifyOnNewMail(next.notifyOnNewMail);
    setCloseToTray(next.closeToTray);
    setLaunchOnStartup(next.launchOnStartup);
    setStartMinimized(next.startMinimized);
    setOutlookDefaultClientId(next.outlookDefaultClientId ?? "");
  };

  useEffect(() => {
    if (isOpen && !wasOpenRef.current) {
      setSection(initialSection);
      syncDraftFromSettings(settings);
      setError(null);
      setAliasDomainError(null);
      setPushTestFeedback(null);
    }
    wasOpenRef.current = isOpen;
  }, [isOpen, initialSection, settings]);

  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !saving && !testingPush && !aliasDomainBusy) {
        onClose();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [isOpen, saving, testingPush, aliasDomainBusy, onClose]);

  if (!isOpen) return null;

  const vaultLabel = formatVaultBackendLabel(platformInfo.vaultBackend);
  const previewIsDark =
    theme === settings.theme ? isDarkTheme : resolveIsDarkTheme(theme);

  const buildUpdatePayload = ():
    | { ok: true; payload: UpdateSettingsInput }
    | { ok: false; section: SettingsSection; message: string } => {
    const parsedProxyPort = Number.parseInt(proxyPort, 10);
    if (
      !Number.isInteger(parsedProxyPort) ||
      parsedProxyPort < 1 ||
      parsedProxyPort > 65535
    ) {
      return {
        ok: false,
        section: "proxy",
        message: "代理端口必须为 1 ~ 65535 之间的整数。",
      };
    }

    if (proxyEnabled && !proxyHost.trim()) {
      return {
        ok: false,
        section: "proxy",
        message: "开启代理时必须填写代理服务器地址。",
      };
    }

    const parsedPoll = Number.parseInt(pollIntervalSec, 10);
    if (!Number.isInteger(parsedPoll) || parsedPoll < 15 || parsedPoll > 3600) {
      return {
        ok: false,
        section: "sync",
        message: "自动轮询间隔必须在 15 ~ 3600 秒之间。",
      };
    }

    const parsedMax = Number.parseInt(maxMessages, 10);
    if (!Number.isInteger(parsedMax) || parsedMax < 10 || parsedMax > 200) {
      return {
        ok: false,
        section: "sync",
        message: "单邮箱最大缓存邮件数必须在 10 ~ 200 之间。",
      };
    }

    if (pushRelayEnabled) {
      if (pushRelayMode === "disabled") {
        return {
          ok: false,
          section: "push",
          message: "启用协同推送时请选择一个推送通道模式。",
        };
      }
      if (!pushRelayUrl.trim()) {
        return {
          ok: false,
          section: "push",
          message: "启用协同推送时请填写中继或 ntfy HTTPS 地址。",
        };
      }
    }

    const nextProxyPassword = clearProxyPassword
      ? ""
      : proxyPassword.length > 0
        ? proxyPassword
        : null;

    const nextPushRelayToken = clearPushRelayToken
      ? ""
      : pushRelayToken.length > 0
        ? pushRelayToken
        : null;

    return {
      ok: true,
      payload: {
        proxyEnabled,
        proxyProtocol,
        proxyHost: proxyHost.trim() || "127.0.0.1",
        proxyPort: parsedProxyPort,
        proxyUsername: proxyUsername.trim(),
        proxyPassword: nextProxyPassword,
        pollIntervalSec: parsedPoll,
        maxMessagesPerAccount: parsedMax,
        theme,
        accentColor: settings.accentColor,
        notifyOnOtp,
        notifyOnNewMail,
        autoCopyOtp,
        autoLoadRemoteImages,
        closeToTray,
        launchOnStartup,
        startMinimized,
        outlookDefaultClientId: outlookDefaultClientId.trim(),
        pushRelayEnabled,
        pushRelayMode,
        pushRelayUrl: pushRelayUrl.trim(),
        pushRelayToken: nextPushRelayToken,
        pushDeviceToken: pushDeviceToken.trim(),
        pushE2eeEnabled,
        aliasDomains,
      },
    };
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    const built = buildUpdatePayload();
    if (!built.ok) {
      setSection(built.section);
      setError(built.message);
      return;
    }

    setSaving(true);
    try {
      const updated = await updateSettings(built.payload);
      onSaved(updated);
    } catch (err) {
      setError(formatError(err));
    } finally {
      setSaving(false);
    }
  };

  const handleSaveAndTestPush = async () => {
    setError(null);
    setPushTestFeedback(null);

    if (!pushRelayEnabled) {
      setPushTestFeedback({
        ok: false,
        message: "请先开启「启用桌面端协同推送」，再发送测试推送。",
      });
      return;
    }
    if (pushRelayMode === "disabled") {
      setPushTestFeedback({
        ok: false,
        message: "请先选择推送通道模式（FCM 中继 / ntfy / 自定义 Webhook）。",
      });
      return;
    }
    if (!pushRelayUrl.trim()) {
      setPushTestFeedback({
        ok: false,
        message: "请先填写 HTTPS 中继地址或 ntfy Topic 地址。",
      });
      return;
    }

    const built = buildUpdatePayload();
    if (!built.ok) {
      setPushTestFeedback({ ok: false, message: built.message });
      return;
    }

    setTestingPush(true);
    try {
      const updated = await updateSettings(built.payload);
      setProxyPassword("");
      setClearProxyPassword(false);
      setPushRelayToken("");
      setClearPushRelayToken(false);
      onSettingsUpdated?.(updated);

      await testPushRelay();
      try {
        const refreshed = await getSettings();
        onSettingsUpdated?.(refreshed);
      } catch {
        // Keep previously returned updated settings
      }
      setPushTestFeedback({
        ok: true,
        message:
          "配置已保存，加密测试推送（验证码 000000）已成功发出，请检查手机端通知。",
      });
    } catch (err) {
      setPushTestFeedback({
        ok: false,
        message: `测试推送失败：${formatError(err)}`,
      });
    } finally {
      setTestingPush(false);
    }
  };

  const handleKeyChanged = async () => {
    try {
      const refreshed = await getSettings();
      onSettingsUpdated?.(refreshed);
    } catch {
      // Non-fatal
    }
  };

  const handleAddAliasDomain = async () => {
    const rawTrimmed = aliasDomainInput.trim();
    if (!rawTrimmed || aliasDomainBusy) return;

    const normalized = normalizeAliasDomainInput(rawTrimmed);
    if (normalized && aliasDomains.includes(normalized)) {
      setAliasDomainError(`该域名已添加：${normalized}`);
      return;
    }

    const candidate = normalized || rawTrimmed;
    const next = [...aliasDomains, candidate];

    setAliasDomainBusy(true);
    setAliasDomainError(null);
    try {
      const updated = await updateSettings({ aliasDomains: next });
      setAliasDomains(updated.aliasDomains);
      setAliasDomainInput("");
      onSettingsUpdated?.(updated);
    } catch (err) {
      setAliasDomainError(formatError(err));
    } finally {
      setAliasDomainBusy(false);
    }
  };

  const handleRemoveAliasDomain = async (domain: string) => {
    if (aliasDomainBusy) return;
    const next = aliasDomains.filter((d) => d !== domain);
    setAliasDomainBusy(true);
    setAliasDomainError(null);
    try {
      const updated = await updateSettings({ aliasDomains: next });
      setAliasDomains(updated.aliasDomains);
      onSettingsUpdated?.(updated);
    } catch (err) {
      setAliasDomainError(formatError(err));
    } finally {
      setAliasDomainBusy(false);
    }
  };

  const handleDataImported = async () => {
    await onDataImported();
    try {
      const refreshed = await getSettings();
      syncDraftFromSettings(refreshed);
      onSettingsUpdated?.(refreshed);
    } catch {
      // Non-fatal
    }
  };

  return (
    <div
      className="fixed inset-0 z-40 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget && !saving && !testingPush) {
          onClose();
        }
      }}
    >
      <div className="flex max-h-[88vh] w-full max-w-[660px] flex-col overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl">
        {/* Header */}
        <div className="flex shrink-0 items-center justify-between border-b border-[var(--border-hairline)] px-5 py-4">
          <div>
            <h2 className="text-[15px] font-semibold text-[var(--text-primary)]">
              偏好设置
            </h2>
            <p className="mt-0.5 text-xs text-[var(--text-muted)]">
              配置网络代理、收信策略、协同推送、多端同步与主题外观
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving || testingPush}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Section Tabs */}
        <div className="flex shrink-0 gap-1 overflow-x-auto border-b border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-2">
          {(
            [
              { id: "proxy", label: "网络代理", Icon: Globe },
              { id: "sync", label: "收信与缓存", Icon: RefreshCw },
              { id: "push", label: "协同推送", Icon: BellRing },
              { id: "transfer", label: "多端同步", Icon: QrCode },
              { id: "appearance", label: "外观与系统", Icon: Palette },
            ] as const
          ).map(({ id, label, Icon }) => {
            const active = section === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => setSection(id)}
                className={`inline-flex shrink-0 items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors duration-150 ${
                  active
                    ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                    : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
                }`}
              >
                <Icon className="h-3.5 w-3.5" />
                <span>{label}</span>
              </button>
            );
          })}
        </div>

        {/* Form Body */}
        <form
          id="settings-modal-form"
          onSubmit={(e) => void handleSubmit(e)}
          className="min-h-0 flex-1 space-y-4 overflow-y-auto px-5 py-4"
        >
          {section === "proxy" && (
            <div className="space-y-4">
              {/* Global Proxy Enable */}
              <div className="flex items-center justify-between gap-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/55 px-3.5 py-3">
                <div>
                  <div className="text-xs font-semibold text-[var(--text-primary)]">
                    启用全局网络代理
                  </div>
                  <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                    开启后，仅对勾选了「走全局代理」的邮箱（如 Gmail /
                    Outlook）生效
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={proxyEnabled}
                  onClick={() => setProxyEnabled((prev) => !prev)}
                  className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                    proxyEnabled
                      ? "bg-[var(--accent)]"
                      : "bg-[var(--border-strong)]"
                  }`}
                >
                  <span
                    className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                      proxyEnabled
                        ? "translate-x-4.5 bg-[var(--accent-fg)]"
                        : "translate-x-1 bg-white"
                    }`}
                  />
                </button>
              </div>

              {/* Protocol */}
              <div>
                <label className="mb-1.5 block text-xs font-medium text-[var(--text-secondary)]">
                  代理协议
                </label>
                <div className="grid grid-cols-2 gap-2">
                  {(["http", "socks5"] as const).map((proto) => (
                    <button
                      key={proto}
                      type="button"
                      onClick={() => setProxyProtocol(proto)}
                      className={`h-9 rounded-lg border text-xs font-semibold uppercase transition-colors duration-150 ${
                        proxyProtocol === proto
                          ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                          : "border-[var(--border-hairline)] bg-[var(--surface-elevated)] text-[var(--text-secondary)] hover:bg-[var(--surface-subtle)]"
                      }`}
                    >
                      {proto === "http" ? "HTTP (CONNECT)" : "SOCKS5"}
                    </button>
                  ))}
                </div>
              </div>

              {/* Host & Port */}
              <div className="grid grid-cols-3 gap-2.5">
                <div className="col-span-2">
                  <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                    代理主机
                  </label>
                  <input
                    type="text"
                    value={proxyHost}
                    onChange={(e) => setProxyHost(e.target.value)}
                    placeholder="127.0.0.1"
                    className="input-surface h-9 w-full rounded-lg px-3 font-mono text-xs"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                    端口
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={65535}
                    value={proxyPort}
                    onChange={(e) => setProxyPort(e.target.value)}
                    placeholder="7890"
                    className="input-surface h-9 w-full rounded-lg px-3 font-mono text-xs"
                  />
                </div>
              </div>

              {/* Optional Auth */}
              <div className="space-y-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3.5">
                <div className="text-[11px] font-medium text-[var(--text-muted)]">
                  代理认证（可选，本地客户端如 Clash / v2rayN 通常留空）
                </div>

                <div>
                  <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                    用户名
                  </label>
                  <input
                    type="text"
                    value={proxyUsername}
                    onChange={(e) => setProxyUsername(e.target.value)}
                    placeholder="留空表示无需认证"
                    className="input-surface h-8.5 w-full rounded-lg px-3 text-xs"
                  />
                </div>

                <div>
                  <div className="mb-1 flex items-center justify-between gap-2">
                    <label className="text-xs font-medium text-[var(--text-secondary)]">
                      代理密码
                    </label>
                    {settings.proxyHasPassword && (
                      <div className="flex items-center gap-2">
                        <span className="inline-flex items-center gap-1 text-[11px] text-emerald-700 dark:text-emerald-400">
                          <ShieldCheck className="h-3 w-3" />
                          <span>已通过 {vaultLabel} 加密保存</span>
                        </span>
                        <label className="inline-flex cursor-pointer items-center gap-1 text-[11px] text-red-600 dark:text-red-400">
                          <input
                            type="checkbox"
                            checked={clearProxyPassword}
                            onChange={(e) => {
                              setClearProxyPassword(e.target.checked);
                              if (e.target.checked) {
                                setProxyPassword("");
                              }
                            }}
                            className="h-3 w-3 rounded accent-red-600"
                          />
                          <span>清除密码</span>
                        </label>
                      </div>
                    )}
                  </div>
                  <input
                    type="password"
                    value={proxyPassword}
                    disabled={clearProxyPassword}
                    onChange={(e) => setProxyPassword(e.target.value)}
                    placeholder={
                      clearProxyPassword
                        ? "保存后将清除已存储的代理密码"
                        : settings.proxyHasPassword
                          ? "留空保持原密码，或输入新密码覆盖"
                          : `可选，保存时自动通过 ${vaultLabel} 加密`
                    }
                    className="input-surface h-8.5 w-full rounded-lg px-3 font-mono text-xs disabled:cursor-not-allowed disabled:opacity-50"
                  />
                </div>
              </div>
            </div>
          )}

          {section === "sync" && (
            <div className="space-y-5">
              {/* Auto-poll Interval */}
              <div>
                <div className="flex items-center justify-between">
                  <label className="text-xs font-semibold text-[var(--text-primary)]">
                    后台自动收信间隔（秒）
                  </label>
                  <span className="font-mono text-[11px] text-[var(--text-faint)]">
                    范围 15 ~ 3600s
                  </span>
                </div>
                <p className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                  间隔越短验证码到达越快，但过于频繁可能触发部分邮箱限流。
                </p>

                <div className="mt-2.5 flex items-center gap-2">
                  <input
                    type="number"
                    min={15}
                    max={3600}
                    value={pollIntervalSec}
                    onChange={(e) => setPollIntervalSec(e.target.value)}
                    className="input-surface h-9 w-28 rounded-lg px-3 font-mono text-xs"
                  />
                  <div className="flex flex-wrap gap-1.5">
                    {POLL_PRESETS.map((val) => {
                      const active = Number(pollIntervalSec) === val;
                      return (
                        <button
                          key={val}
                          type="button"
                          onClick={() => setPollIntervalSec(String(val))}
                          className={`rounded-lg border px-2.5 py-1.5 text-[11px] font-medium transition-colors duration-150 ${
                            active
                              ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                              : "border-[var(--border-hairline)] bg-[var(--surface-subtle)] text-[var(--text-secondary)] hover:bg-[var(--surface-subtle-hover)]"
                          }`}
                        >
                          <span className="font-mono">{val} 秒</span>
                          {val === 30 && (
                            <span className="ml-1 text-[10px] opacity-75">
                              推荐
                            </span>
                          )}
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Max Cached Emails */}
              <div className="border-t border-[var(--border-hairline)] pt-4">
                <div className="flex items-center justify-between">
                  <label className="text-xs font-semibold text-[var(--text-primary)]">
                    单邮箱最大本地缓存封数
                  </label>
                  <span className="font-mono text-[11px] text-[var(--text-faint)]">
                    范围 10 ~ 200 封
                  </span>
                </div>
                <p className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                  每个邮箱仅保留最新 N 封邮件的本地缓存，超出后自动清理较早缓存。
                </p>

                <div className="mt-2.5 flex items-center gap-2">
                  <input
                    type="number"
                    min={10}
                    max={200}
                    value={maxMessages}
                    onChange={(e) => setMaxMessages(e.target.value)}
                    className="input-surface h-9 w-28 rounded-lg px-3 font-mono text-xs"
                  />
                  <div className="flex flex-wrap gap-1.5">
                    {CACHE_PRESETS.map((val) => {
                      const active = Number(maxMessages) === val;
                      return (
                        <button
                          key={val}
                          type="button"
                          onClick={() => setMaxMessages(String(val))}
                          className={`rounded-lg border px-2.5 py-1.5 font-mono text-[11px] font-medium transition-colors duration-150 ${
                            active
                              ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                              : "border-[var(--border-hairline)] bg-[var(--surface-subtle)] text-[var(--text-secondary)] hover:bg-[var(--surface-subtle-hover)]"
                          }`}
                        >
                          {val} 封
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Auto-copy OTP & Remote Images Toggles */}
              <div className="border-t border-[var(--border-hairline)] pt-4">
                <div className="space-y-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3.5">
                  <label className="flex cursor-pointer items-center justify-between gap-3">
                    <div>
                      <div className="text-xs font-medium text-[var(--text-primary)]">
                        收到新验证码时自动复制到剪贴板
                      </div>
                      <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                        仅对新到达的验证码邮件生效，首次同步的历史回填邮件不会覆盖剪贴板
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={autoCopyOtp}
                      onClick={() => setAutoCopyOtp((prev) => !prev)}
                      className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                        autoCopyOtp
                          ? "bg-[var(--accent)]"
                          : "bg-[var(--border-strong)]"
                      }`}
                    >
                      <span
                        className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                          autoCopyOtp
                            ? "translate-x-4.5 bg-[var(--accent-fg)]"
                            : "translate-x-1 bg-white"
                        }`}
                      />
                    </button>
                  </label>

                  <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-[var(--border-hairline)] pt-3">
                    <div>
                      <div className="text-xs font-medium text-[var(--text-primary)]">
                        自动加载远程图片
                      </div>
                      <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                        打开邮件时直接显示正文中的远程图片；关闭后可拦截追踪像素并按需手动加载
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={autoLoadRemoteImages}
                      onClick={() => setAutoLoadRemoteImages((prev) => !prev)}
                      className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                        autoLoadRemoteImages
                          ? "bg-[var(--accent)]"
                          : "bg-[var(--border-strong)]"
                      }`}
                    >
                      <span
                        className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                          autoLoadRemoteImages
                            ? "translate-x-4.5 bg-[var(--accent-fg)]"
                            : "translate-x-1 bg-white"
                        }`}
                      />
                    </button>
                  </label>
                </div>
              </div>

              {/* Custom Alias Domains */}
              <div className="border-t border-[var(--border-hairline)] pt-4">
                <div className="rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3.5">
                  <div className="flex items-center justify-between gap-2">
                    <label
                      htmlFor="alias-domain-input"
                      className="text-xs font-semibold text-[var(--text-primary)]"
                    >
                      自定义域名与无限别名
                    </label>
                    {aliasDomains.length > 0 && (
                      <span className="font-mono text-[11px] tabular-nums text-[var(--text-faint)]">
                        {aliasDomains.length} / 20
                      </span>
                    )}
                  </div>
                  <p className="mt-0.5 text-[11px] leading-relaxed text-[var(--text-muted)]">
                    配置你在 Cloudflare Email Routing 等服务上托管的域名；开启
                    Catch-all
                    转发后，收件箱将优先识别原收件别名，账密库支持一键生成专属别名邮箱。
                  </p>

                  <div className="mt-2.5 flex items-center gap-2">
                    <input
                      id="alias-domain-input"
                      type="text"
                      value={aliasDomainInput}
                      disabled={aliasDomainBusy}
                      onChange={(e) => {
                        setAliasDomainInput(e.target.value);
                        if (aliasDomainError) setAliasDomainError(null);
                      }}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") {
                          e.preventDefault();
                          void handleAddAliasDomain();
                        }
                      }}
                      placeholder="例如 example.com"
                      className="input-surface h-9 min-w-0 flex-1 rounded-lg px-3 font-mono text-xs disabled:opacity-55"
                    />
                    <button
                      type="button"
                      onClick={() => void handleAddAliasDomain()}
                      disabled={aliasDomainBusy || !aliasDomainInput.trim()}
                      className="btn-surface inline-flex h-9 shrink-0 items-center gap-1.5 rounded-lg px-3 text-xs font-medium disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      {aliasDomainBusy ? (
                        <Loader2 className="h-3.5 w-3.5 animate-spin" />
                      ) : (
                        <Plus className="h-3.5 w-3.5" />
                      )}
                      <span>添加域名</span>
                    </button>
                  </div>

                  {aliasDomainError && (
                    <div className="mt-2 flex items-start gap-1.5 text-[11px] text-red-600 dark:text-red-400">
                      <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
                      <span className="break-words">{aliasDomainError}</span>
                    </div>
                  )}

                  {aliasDomains.length > 0 ? (
                    <div className="mt-2.5 flex flex-wrap gap-1.5">
                      {aliasDomains.map((domain) => (
                        <span
                          key={domain}
                          className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--border-hairline)] bg-[var(--surface-elevated)] py-1 pr-1.5 pl-2.5 font-mono text-[11.5px] text-[var(--text-primary)]"
                        >
                          <span>{domain}</span>
                          <button
                            type="button"
                            disabled={aliasDomainBusy}
                            onClick={() => void handleRemoveAliasDomain(domain)}
                            aria-label={`移除域名 ${domain}`}
                            title={`移除 ${domain}`}
                            className="inline-flex h-4 w-4 items-center justify-center rounded text-[var(--text-faint)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
                          >
                            <X className="h-3 w-3" />
                          </button>
                        </span>
                      ))}
                    </div>
                  ) : (
                    <p className="mt-2.5 text-[11px] text-[var(--text-faint)]">
                      暂未配置自定义域名（即使未配置，单收件人转发邮件与 +
                      别名仍会自动识别）
                    </p>
                  )}
                </div>
              </div>
            </div>
          )}

          {section === "push" && (
            <PushRelayPanel
              settings={settings}
              vaultLabel={vaultLabel}
              pushRelayEnabled={pushRelayEnabled}
              setPushRelayEnabled={setPushRelayEnabled}
              pushRelayMode={pushRelayMode}
              setPushRelayMode={setPushRelayMode}
              pushRelayUrl={pushRelayUrl}
              setPushRelayUrl={setPushRelayUrl}
              pushRelayToken={pushRelayToken}
              setPushRelayToken={setPushRelayToken}
              clearPushRelayToken={clearPushRelayToken}
              setClearPushRelayToken={setClearPushRelayToken}
              pushDeviceToken={pushDeviceToken}
              setPushDeviceToken={setPushDeviceToken}
              pushE2eeEnabled={pushE2eeEnabled}
              setPushE2eeEnabled={setPushE2eeEnabled}
              testingPush={testingPush}
              testFeedback={pushTestFeedback}
              onSaveAndTest={handleSaveAndTestPush}
              onKeyChanged={handleKeyChanged}
              onOpenTransferTab={() => setSection("transfer")}
            />
          )}

          {section === "transfer" && (
            <TransferPanel
              accounts={accounts}
              onDataImported={handleDataImported}
            />
          )}

          {section === "appearance" && (
            <div className="space-y-4">
              {/* Theme Mode */}
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-[var(--text-primary)]">
                  界面主题
                </label>
                <div className="grid grid-cols-3 gap-2">
                  {(
                    [
                      { id: "system", label: "跟随系统", Icon: Monitor },
                      { id: "light", label: "浅色模式", Icon: Sun },
                      { id: "dark", label: "深色模式", Icon: Moon },
                    ] as const
                  ).map(({ id, label, Icon }) => {
                    const active = theme === id;
                    return (
                      <button
                        key={id}
                        type="button"
                        onClick={() => {
                          setTheme(id);
                          onPreviewThemeMode?.(id);
                        }}
                        className={`flex items-center justify-center gap-1.5 rounded-xl border py-2.5 text-xs font-medium transition-colors duration-150 ${
                          active
                            ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                            : "border-[var(--border-hairline)] bg-[var(--surface-elevated)] text-[var(--text-secondary)] hover:bg-[var(--surface-subtle)]"
                        }`}
                      >
                        <Icon className="h-3.5 w-3.5" />
                        <span>{label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* Embedded Full Theme Accent Palette Card */}
              <div className="rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3.5">
                <ThemePalettePicker
                  value={settings.accentColor}
                  isDark={previewIsDark}
                  variant="full"
                  onPreview={onPreviewAccent}
                  onChange={onChangeAccent}
                />
              </div>

              {/* System Toggles */}
              <div className="space-y-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3.5">
                <label className="flex cursor-pointer items-center justify-between gap-3">
                  <div>
                    <div className="text-xs font-medium text-[var(--text-primary)]">
                      收到新验证码时弹出系统通知
                    </div>
                    <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                      后台检测到登录/注册验证码邮件时立即桌面提醒
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={notifyOnOtp}
                    onClick={() => setNotifyOnOtp((prev) => !prev)}
                    className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                      notifyOnOtp
                        ? "bg-[var(--accent)]"
                        : "bg-[var(--border-strong)]"
                    }`}
                  >
                    <span
                      className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                        notifyOnOtp
                          ? "translate-x-4.5 bg-[var(--accent-fg)]"
                          : "translate-x-1 bg-white"
                      }`}
                    />
                  </button>
                </label>

                <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-[var(--border-hairline)] pt-3">
                  <div>
                    <div className="text-xs font-medium text-[var(--text-primary)]">
                      收到新邮件时弹出通知
                    </div>
                    <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                      普通新邮件到达时弹出系统通知与应用内预览卡片；验证码邮件由上方高优提醒处理
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={notifyOnNewMail}
                    onClick={() => setNotifyOnNewMail((prev) => !prev)}
                    className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                      notifyOnNewMail
                        ? "bg-[var(--accent)]"
                        : "bg-[var(--border-strong)]"
                    }`}
                  >
                    <span
                      className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                        notifyOnNewMail
                          ? "translate-x-4.5 bg-[var(--accent-fg)]"
                          : "translate-x-1 bg-white"
                      }`}
                    />
                  </button>
                </label>

                <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-[var(--border-hairline)] pt-3">
                  <div>
                    <div className="text-xs font-medium text-[var(--text-primary)]">
                      关闭主窗口时最小化到系统托盘
                    </div>
                    <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                      保持后台静默收信与验证码捕获，可从托盘图标随时唤出
                    </div>
                    {platformInfo.os === "linux" && !platformInfo.trayAvailable && (
                      <div className="mt-1 text-[11px] text-amber-700 dark:text-amber-300">
                        当前桌面环境未检测到系统托盘，关闭窗口时将直接退出应用。
                      </div>
                    )}
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={closeToTray}
                    onClick={() => setCloseToTray((prev) => !prev)}
                    className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                      closeToTray
                        ? "bg-[var(--accent)]"
                        : "bg-[var(--border-strong)]"
                    }`}
                  >
                    <span
                      className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                        closeToTray
                          ? "translate-x-4.5 bg-[var(--accent-fg)]"
                          : "translate-x-1 bg-white"
                      }`}
                    />
                  </button>
                </label>

                <div className="border-t border-[var(--border-hairline)] pt-3">
                  <label className="flex cursor-pointer items-center justify-between gap-3">
                    <div>
                      <div className="text-xs font-medium text-[var(--text-primary)]">
                        开机自动启动
                      </div>
                      <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                        {platformInfo.os === "linux"
                          ? "写入当前用户 XDG 自启动项（~/.config/autostart），登录桌面后自动开始后台收信"
                          : "写入当前用户启动项（HKCU Run），登录桌面后自动开始后台收信"}
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={launchOnStartup}
                      onClick={() => setLaunchOnStartup((prev) => !prev)}
                      className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                        launchOnStartup
                          ? "bg-[var(--accent)]"
                          : "bg-[var(--border-strong)]"
                      }`}
                    >
                      <span
                        className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                          launchOnStartup
                            ? "translate-x-4.5 bg-[var(--accent-fg)]"
                            : "translate-x-1 bg-white"
                        }`}
                      />
                    </button>
                  </label>

                  {launchOnStartup && (
                    <label className="mt-2.5 ml-2 flex cursor-pointer items-center justify-between gap-3 border-l-2 border-[var(--border-subtle)] pl-3">
                      <div>
                        <div className="text-xs font-medium text-[var(--text-secondary)]">
                          开机时静默最小化到系统托盘
                        </div>
                        <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                          启动时不弹出主窗口，静默运行在系统托盘区
                        </div>
                      </div>
                      <button
                        type="button"
                        role="switch"
                        aria-checked={startMinimized}
                        onClick={() => setStartMinimized((prev) => !prev)}
                        className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                          startMinimized
                            ? "bg-[var(--accent)]"
                            : "bg-[var(--border-strong)]"
                        }`}
                      >
                        <span
                          className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                            startMinimized
                              ? "translate-x-4.5 bg-[var(--accent-fg)]"
                              : "translate-x-1 bg-white"
                          }`}
                        />
                      </button>
                    </label>
                  )}
                </div>
              </div>

              {/* Default Outlook Client ID */}
              <div>
                <label className="mb-1 block text-xs font-semibold text-[var(--text-primary)]">
                  默认 Outlook Azure Client ID（可选）
                </label>
                <p className="mb-1.5 text-[11px] text-[var(--text-muted)]">
                  填写后，添加多个 Outlook / Hotmail 账号时将自动预填此 Client ID。
                </p>
                <input
                  type="text"
                  value={outlookDefaultClientId}
                  onChange={(e) => setOutlookDefaultClientId(e.target.value)}
                  placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                  className="input-surface h-9 w-full rounded-lg px-3 font-mono text-xs"
                />
              </div>
            </div>
          )}

          {error && (
            <div className="flex items-start gap-2 rounded-xl border border-red-500/25 bg-red-500/[0.08] px-3.5 py-2.5 text-xs text-red-700 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{error}</span>
            </div>
          )}
        </form>

        {/* Footer */}
        <div className="flex shrink-0 items-center justify-end gap-2 border-t border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-3.5">
          {section === "transfer" ? (
            <button
              type="button"
              onClick={onClose}
              className="btn-accent inline-flex h-8.5 items-center rounded-lg px-4 text-xs font-medium"
            >
              关闭
            </button>
          ) : (
            <>
              <button
                type="button"
                onClick={onClose}
                disabled={saving || testingPush}
                className="inline-flex h-8.5 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
              >
                取消
              </button>
              <button
                type="submit"
                form="settings-modal-form"
                disabled={saving || testingPush}
                className="btn-accent inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium disabled:opacity-50"
              >
                {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                <span>保存设置</span>
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
}
