import { useEffect, useState } from "react";
import {
  AlertCircle,
  Globe,
  Loader2,
  Monitor,
  Moon,
  Palette,
  RefreshCw,
  ShieldCheck,
  Sun,
  X,
} from "lucide-react";
import { formatError, updateSettings } from "../lib/tauri";
import type {
  AppSettingsView,
  ProxyProtocol,
  SettingsSection,
  ThemeMode,
} from "../types";

interface SettingsModalProps {
  isOpen: boolean;
  initialSection: SettingsSection;
  settings: AppSettingsView;
  onClose: () => void;
  onSaved: (settings: AppSettingsView) => void;
}

const POLL_PRESETS = [30, 60, 120, 300] as const;
const CACHE_PRESETS = [30, 50, 100, 200] as const;

export function SettingsModal({
  isOpen,
  initialSection,
  settings,
  onClose,
  onSaved,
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

  // Appearance & System fields
  const [theme, setTheme] = useState<ThemeMode>(settings.theme);
  const [notifyOnOtp, setNotifyOnOtp] = useState(settings.notifyOnOtp);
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

  useEffect(() => {
    if (!isOpen) return;
    setSection(initialSection);
    setProxyEnabled(settings.proxyEnabled);
    setProxyProtocol(settings.proxyProtocol);
    setProxyHost(settings.proxyHost);
    setProxyPort(String(settings.proxyPort));
    setProxyUsername(settings.proxyUsername ?? "");
    setProxyPassword("");
    setClearProxyPassword(false);
    setPollIntervalSec(String(settings.pollIntervalSec));
    setMaxMessages(String(settings.maxMessagesPerAccount));
    setAutoCopyOtp(settings.autoCopyOtp);
    setTheme(settings.theme);
    setNotifyOnOtp(settings.notifyOnOtp);
    setCloseToTray(settings.closeToTray);
    setLaunchOnStartup(settings.launchOnStartup);
    setStartMinimized(settings.startMinimized);
    setOutlookDefaultClientId(settings.outlookDefaultClientId ?? "");
    setError(null);
  }, [isOpen, initialSection, settings]);

  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !saving) {
        onClose();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [isOpen, saving, onClose]);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    const parsedProxyPort = Number.parseInt(proxyPort, 10);
    if (
      !Number.isInteger(parsedProxyPort) ||
      parsedProxyPort < 1 ||
      parsedProxyPort > 65535
    ) {
      setSection("proxy");
      setError("代理端口必须为 1 ~ 65535 之间的整数。");
      return;
    }

    if (proxyEnabled && !proxyHost.trim()) {
      setSection("proxy");
      setError("开启代理时必须填写代理服务器地址。");
      return;
    }

    const parsedPoll = Number.parseInt(pollIntervalSec, 10);
    if (!Number.isInteger(parsedPoll) || parsedPoll < 15 || parsedPoll > 3600) {
      setSection("sync");
      setError("自动轮询间隔必须在 15 ~ 3600 秒之间。");
      return;
    }

    const parsedMax = Number.parseInt(maxMessages, 10);
    if (!Number.isInteger(parsedMax) || parsedMax < 10 || parsedMax > 200) {
      setSection("sync");
      setError("单邮箱最大缓存邮件数必须在 10 ~ 200 之间。");
      return;
    }

    const nextProxyPassword = clearProxyPassword
      ? ""
      : proxyPassword.length > 0
        ? proxyPassword
        : null;

    setSaving(true);
    try {
      const updated = await updateSettings({
        proxyEnabled,
        proxyProtocol,
        proxyHost: proxyHost.trim() || "127.0.0.1",
        proxyPort: parsedProxyPort,
        proxyUsername: proxyUsername.trim(),
        proxyPassword: nextProxyPassword,
        pollIntervalSec: parsedPoll,
        maxMessagesPerAccount: parsedMax,
        theme,
        notifyOnOtp,
        autoCopyOtp,
        closeToTray,
        launchOnStartup,
        startMinimized,
        outlookDefaultClientId: outlookDefaultClientId.trim(),
      });
      onSaved(updated);
    } catch (err) {
      setError(formatError(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-40 flex items-center justify-center bg-zinc-950/45 p-4 backdrop-blur-[2px]"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget && !saving) {
          onClose();
        }
      }}
    >
      <div className="flex max-h-[88vh] w-full max-w-[540px] flex-col overflow-hidden rounded-2xl border border-zinc-200/90 bg-white shadow-2xl dark:border-zinc-800 dark:bg-zinc-900">
        {/* Header */}
        <div className="flex shrink-0 items-center justify-between border-b border-zinc-200/80 px-5 py-4 dark:border-zinc-800">
          <div>
            <h2 className="text-[15px] font-semibold text-zinc-900 dark:text-zinc-100">
              偏好设置
            </h2>
            <p className="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
              配置全局网络代理、后台轮询策略与桌面外观
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-zinc-400 transition-colors hover:bg-zinc-100 hover:text-zinc-700 disabled:opacity-40 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Section Tabs */}
        <div className="flex shrink-0 gap-1 border-b border-zinc-200/75 bg-zinc-50/70 px-5 py-2 dark:border-zinc-800 dark:bg-zinc-950/50">
          {(
            [
              { id: "proxy", label: "网络代理", Icon: Globe },
              { id: "sync", label: "收信与缓存", Icon: RefreshCw },
              { id: "appearance", label: "外观与桌面行为", Icon: Palette },
            ] as const
          ).map(({ id, label, Icon }) => {
            const active = section === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => setSection(id)}
                className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium transition-colors ${
                  active
                    ? "bg-white text-zinc-950 shadow-2xs ring-1 ring-zinc-200/80 dark:bg-zinc-800 dark:text-zinc-50 dark:ring-zinc-700"
                    : "text-zinc-500 hover:text-zinc-900 dark:text-zinc-400 dark:hover:text-zinc-100"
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
              <div className="flex items-center justify-between gap-3 rounded-xl border border-zinc-200/80 bg-zinc-50/60 px-3.5 py-3 dark:border-zinc-800 dark:bg-zinc-950/40">
                <div>
                  <div className="text-xs font-semibold text-zinc-900 dark:text-zinc-100">
                    启用全局网络代理
                  </div>
                  <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                    开启后，仅对勾选了「走全局代理」的邮箱（如 Gmail /
                    Outlook）生效
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={proxyEnabled}
                  onClick={() => setProxyEnabled((prev) => !prev)}
                  className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                    proxyEnabled
                      ? "bg-emerald-600 dark:bg-emerald-500"
                      : "bg-zinc-300 dark:bg-zinc-700"
                  }`}
                >
                  <span
                    className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform ${
                      proxyEnabled ? "translate-x-4.5" : "translate-x-1"
                    }`}
                  />
                </button>
              </div>

              {/* Protocol */}
              <div>
                <label className="mb-1.5 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
                  代理协议
                </label>
                <div className="grid grid-cols-2 gap-2">
                  {(["http", "socks5"] as const).map((proto) => (
                    <button
                      key={proto}
                      type="button"
                      onClick={() => setProxyProtocol(proto)}
                      className={`h-9 rounded-lg border text-xs font-semibold uppercase transition-colors ${
                        proxyProtocol === proto
                          ? "border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-950"
                          : "border-zinc-200 bg-white text-zinc-600 hover:bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950 dark:text-zinc-400 dark:hover:bg-zinc-800"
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
                  <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
                    代理主机
                  </label>
                  <input
                    type="text"
                    value={proxyHost}
                    onChange={(e) => setProxyHost(e.target.value)}
                    placeholder="127.0.0.1"
                    className="h-9 w-full rounded-lg border border-zinc-200/90 bg-white px-3 font-mono text-xs text-zinc-900 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
                    端口
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={65535}
                    value={proxyPort}
                    onChange={(e) => setProxyPort(e.target.value)}
                    placeholder="7890"
                    className="h-9 w-full rounded-lg border border-zinc-200/90 bg-white px-3 font-mono text-xs text-zinc-900 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
                  />
                </div>
              </div>

              {/* Optional Auth */}
              <div className="space-y-3 rounded-xl border border-zinc-200/75 bg-zinc-50/50 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
                <div className="text-[11px] font-medium text-zinc-500 dark:text-zinc-400">
                  代理认证（可选，本地客户端如 Clash / v2rayN 通常留空）
                </div>

                <div>
                  <label className="mb-1 block text-xs font-medium text-zinc-700 dark:text-zinc-300">
                    用户名
                  </label>
                  <input
                    type="text"
                    value={proxyUsername}
                    onChange={(e) => setProxyUsername(e.target.value)}
                    placeholder="留空表示无需认证"
                    className="h-8.5 w-full rounded-lg border border-zinc-200 bg-white px-3 text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100"
                  />
                </div>

                <div>
                  <div className="mb-1 flex items-center justify-between gap-2">
                    <label className="text-xs font-medium text-zinc-700 dark:text-zinc-300">
                      代理密码
                    </label>
                    {settings.proxyHasPassword && (
                      <div className="flex items-center gap-2">
                        <span className="inline-flex items-center gap-1 text-[11px] text-emerald-700 dark:text-emerald-400">
                          <ShieldCheck className="h-3 w-3" />
                          <span>已通过 Windows DPAPI 加密保存</span>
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
                          : "可选，保存时自动 DPAPI 加密"
                    }
                    className="h-8.5 w-full rounded-lg border border-zinc-200 bg-white px-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none disabled:cursor-not-allowed disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100"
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
                  <label className="text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                    后台自动收信间隔（秒）
                  </label>
                  <span className="font-mono text-[11px] text-zinc-400">
                    范围 15 ~ 3600s
                  </span>
                </div>
                <p className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                  间隔越短验证码到达越快，但过于频繁可能触发部分邮箱限流。
                </p>

                <div className="mt-2.5 flex items-center gap-2">
                  <input
                    type="number"
                    min={15}
                    max={3600}
                    value={pollIntervalSec}
                    onChange={(e) => setPollIntervalSec(e.target.value)}
                    className="h-9 w-28 rounded-lg border border-zinc-200/90 bg-white px-3 font-mono text-xs text-zinc-900 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
                  />
                  <div className="flex flex-wrap gap-1.5">
                    {POLL_PRESETS.map((val) => {
                      const active = Number(pollIntervalSec) === val;
                      return (
                        <button
                          key={val}
                          type="button"
                          onClick={() => setPollIntervalSec(String(val))}
                          className={`rounded-lg border px-2.5 py-1.5 font-mono text-[11px] font-medium transition-colors ${
                            active
                              ? "border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-950"
                              : "border-zinc-200 bg-zinc-50 text-zinc-600 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800"
                          }`}
                        >
                          {val}s
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Max Cached Emails */}
              <div className="border-t border-zinc-200/70 pt-4 dark:border-zinc-800/70">
                <div className="flex items-center justify-between">
                  <label className="text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                    单邮箱最大本地缓存封数
                  </label>
                  <span className="font-mono text-[11px] text-zinc-400">
                    范围 10 ~ 200 封
                  </span>
                </div>
                <p className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                  每个邮箱仅保留最新 N 封邮件的本地缓存，超出后自动清理较早缓存。
                </p>

                <div className="mt-2.5 flex items-center gap-2">
                  <input
                    type="number"
                    min={10}
                    max={200}
                    value={maxMessages}
                    onChange={(e) => setMaxMessages(e.target.value)}
                    className="h-9 w-28 rounded-lg border border-zinc-200/90 bg-white px-3 font-mono text-xs text-zinc-900 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
                  />
                  <div className="flex flex-wrap gap-1.5">
                    {CACHE_PRESETS.map((val) => {
                      const active = Number(maxMessages) === val;
                      return (
                        <button
                          key={val}
                          type="button"
                          onClick={() => setMaxMessages(String(val))}
                          className={`rounded-lg border px-2.5 py-1.5 font-mono text-[11px] font-medium transition-colors ${
                            active
                              ? "border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-950"
                              : "border-zinc-200 bg-zinc-50 text-zinc-600 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800"
                          }`}
                        >
                          {val} 封
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Auto-copy OTP Toggle */}
              <div className="border-t border-zinc-200/70 pt-4 dark:border-zinc-800/70">
                <div className="rounded-xl border border-zinc-200/80 bg-zinc-50/50 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
                  <label className="flex cursor-pointer items-center justify-between gap-3">
                    <div>
                      <div className="text-xs font-medium text-zinc-800 dark:text-zinc-200">
                        收到新验证码时自动复制到剪贴板
                      </div>
                      <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                        仅对新到达的验证码邮件生效，首次同步的历史回填邮件不会覆盖剪贴板
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={autoCopyOtp}
                      onClick={() => setAutoCopyOtp((prev) => !prev)}
                      className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                        autoCopyOtp
                          ? "bg-emerald-600 dark:bg-emerald-500"
                          : "bg-zinc-300 dark:bg-zinc-700"
                      }`}
                    >
                      <span
                        className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform ${
                          autoCopyOtp ? "translate-x-4.5" : "translate-x-1"
                        }`}
                      />
                    </button>
                  </label>
                </div>
              </div>
            </div>
          )}

          {section === "appearance" && (
            <div className="space-y-4">
              {/* Theme Mode */}
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-zinc-800 dark:text-zinc-200">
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
                        onClick={() => setTheme(id)}
                        className={`flex items-center justify-center gap-1.5 rounded-xl border py-2.5 text-xs font-medium transition-colors ${
                          active
                            ? "border-zinc-900 bg-zinc-900 text-white dark:border-zinc-100 dark:bg-zinc-100 dark:text-zinc-950"
                            : "border-zinc-200 bg-white text-zinc-600 hover:bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950 dark:text-zinc-400 dark:hover:bg-zinc-800"
                        }`}
                      >
                        <Icon className="h-3.5 w-3.5" />
                        <span>{label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* System Toggles */}
              <div className="space-y-3 rounded-xl border border-zinc-200/80 bg-zinc-50/50 p-3.5 dark:border-zinc-800 dark:bg-zinc-950/40">
                <label className="flex cursor-pointer items-center justify-between gap-3">
                  <div>
                    <div className="text-xs font-medium text-zinc-800 dark:text-zinc-200">
                      收到新验证码时弹出 Windows 系统通知
                    </div>
                    <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                      后台检测到登录/注册验证码邮件时立即桌面提醒
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={notifyOnOtp}
                    onClick={() => setNotifyOnOtp((prev) => !prev)}
                    className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                      notifyOnOtp
                        ? "bg-zinc-900 dark:bg-zinc-100"
                        : "bg-zinc-300 dark:bg-zinc-700"
                    }`}
                  >
                    <span
                      className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform dark:bg-zinc-950 ${
                        notifyOnOtp ? "translate-x-4.5" : "translate-x-1"
                      }`}
                    />
                  </button>
                </label>

                <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-zinc-200/70 pt-3 dark:border-zinc-800/70">
                  <div>
                    <div className="text-xs font-medium text-zinc-800 dark:text-zinc-200">
                      关闭主窗口时最小化到系统托盘
                    </div>
                    <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                      保持后台静默收信与验证码捕获，可从托盘图标随时唤出
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={closeToTray}
                    onClick={() => setCloseToTray((prev) => !prev)}
                    className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                      closeToTray
                        ? "bg-zinc-900 dark:bg-zinc-100"
                        : "bg-zinc-300 dark:bg-zinc-700"
                    }`}
                  >
                    <span
                      className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform dark:bg-zinc-950 ${
                        closeToTray ? "translate-x-4.5" : "translate-x-1"
                      }`}
                    />
                  </button>
                </label>

                <div className="border-t border-zinc-200/70 pt-3 dark:border-zinc-800/70">
                  <label className="flex cursor-pointer items-center justify-between gap-3">
                    <div>
                      <div className="text-xs font-medium text-zinc-800 dark:text-zinc-200">
                        Windows 开机自动启动
                      </div>
                      <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                        写入当前用户启动项（HKCU Run），登录桌面后自动开始后台收信
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={launchOnStartup}
                      onClick={() => setLaunchOnStartup((prev) => !prev)}
                      className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                        launchOnStartup
                          ? "bg-zinc-900 dark:bg-zinc-100"
                          : "bg-zinc-300 dark:bg-zinc-700"
                      }`}
                    >
                      <span
                        className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform dark:bg-zinc-950 ${
                          launchOnStartup ? "translate-x-4.5" : "translate-x-1"
                        }`}
                      />
                    </button>
                  </label>

                  {launchOnStartup && (
                    <label className="mt-2.5 ml-2 flex cursor-pointer items-center justify-between gap-3 border-l-2 border-zinc-200/90 pl-3 dark:border-zinc-700/90">
                      <div>
                        <div className="text-xs font-medium text-zinc-700 dark:text-zinc-300">
                          开机时静默最小化到系统托盘
                        </div>
                        <div className="mt-0.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                          启动时不弹出主窗口，静默运行在右下角托盘区
                        </div>
                      </div>
                      <button
                        type="button"
                        role="switch"
                        aria-checked={startMinimized}
                        onClick={() => setStartMinimized((prev) => !prev)}
                        className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                          startMinimized
                            ? "bg-zinc-900 dark:bg-zinc-100"
                            : "bg-zinc-300 dark:bg-zinc-700"
                        }`}
                      >
                        <span
                          className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-xs transition-transform dark:bg-zinc-950 ${
                            startMinimized ? "translate-x-4.5" : "translate-x-1"
                          }`}
                        />
                      </button>
                    </label>
                  )}
                </div>
              </div>

              {/* Default Outlook Client ID */}
              <div>
                <label className="mb-1 block text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                  默认 Outlook Azure Client ID（可选）
                </label>
                <p className="mb-1.5 text-[11px] text-zinc-500 dark:text-zinc-400">
                  填写后，添加多个 Outlook / Hotmail 账号时将自动预填此 Client ID。
                </p>
                <input
                  type="text"
                  value={outlookDefaultClientId}
                  onChange={(e) => setOutlookDefaultClientId(e.target.value)}
                  placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                  className="h-9 w-full rounded-lg border border-zinc-200/90 bg-white px-3 font-mono text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-500 focus:outline-none dark:border-zinc-700/80 dark:bg-zinc-950 dark:text-zinc-100"
                />
              </div>
            </div>
          )}

          {error && (
            <div className="flex items-start gap-2 rounded-xl border border-red-200/90 bg-red-50/80 px-3.5 py-2.5 text-xs text-red-800 dark:border-red-500/25 dark:bg-red-500/10 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{error}</span>
            </div>
          )}
        </form>

        {/* Footer */}
        <div className="flex shrink-0 items-center justify-end gap-2 border-t border-zinc-200/80 bg-zinc-50/70 px-5 py-3.5 dark:border-zinc-800 dark:bg-zinc-950/60">
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            className="inline-flex h-8.5 items-center rounded-lg px-3 text-xs font-medium text-zinc-600 transition-colors hover:bg-zinc-200/60 hover:text-zinc-900 disabled:opacity-50 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            取消
          </button>
          <button
            type="submit"
            form="settings-modal-form"
            disabled={saving}
            className="inline-flex h-8.5 items-center gap-1.5 rounded-lg bg-zinc-900 px-4 text-xs font-medium text-white shadow-2xs transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
          >
            {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            <span>保存设置</span>
          </button>
        </div>
      </div>
    </div>
  );
}
