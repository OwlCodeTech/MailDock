import { useEffect, useState } from "react";
import {
  AlertCircle,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Eye,
  EyeOff,
  ExternalLink,
  Info,
  Loader2,
  PlugZap,
  Shield,
  Trash2,
  X,
} from "lucide-react";
import { ACCOUNT_COLORS, PROVIDER_META } from "../lib/format";
import {
  createAccount,
  deleteAccount,
  formatError,
  startOutlookOAuth,
  testConnection,
  updateAccount,
} from "../lib/tauri";
import type {
  AccountSummary,
  AppSettingsView,
  AuthType,
  ProviderKind,
  TestConnectionResult,
} from "../types";

interface AccountModalProps {
  isOpen: boolean;
  editingAccount: AccountSummary | null;
  initialPreset?: ProviderKind;
  settings: AppSettingsView;
  onClose: () => void;
  onSaved: (account: AccountSummary, isNew: boolean) => void;
  onDeleted: (accountId: string) => void;
}

type PresetGroup = "gmail" | "qq" | "netease" | "outlook" | "custom";

const PRESET_TABS: { id: PresetGroup; label: string; sub: string }[] = [
  { id: "gmail", label: "Gmail", sub: "应用专用密码" },
  { id: "qq", label: "QQ 邮箱", sub: "16 位授权码" },
  { id: "netease", label: "163 / 126", sub: "自动 IMAP ID" },
  { id: "outlook", label: "Outlook", sub: "OAuth 2.0" },
  { id: "custom", label: "自定义 IMAP", sub: "手动配置" },
];

function providerToGroup(provider: ProviderKind): PresetGroup {
  if (provider === "163" || provider === "126") {
    return "netease";
  }
  return provider;
}

export function AccountModal({
  isOpen,
  editingAccount,
  initialPreset,
  settings,
  onClose,
  onSaved,
  onDeleted,
}: AccountModalProps) {
  const isEditing = editingAccount !== null;

  const [provider, setProvider] = useState<ProviderKind>("gmail");
  const [label, setLabel] = useState("");
  const [color, setColor] = useState<string>(ACCOUNT_COLORS[0]);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);

  // Custom / IMAP & optional SMTP fields
  const [imapHost, setImapHost] = useState("imap.gmail.com");
  const [imapPort, setImapPort] = useState("993");
  const [smtpHost, setSmtpHost] = useState("");
  const [smtpPort, setSmtpPort] = useState("");
  const [showSmtpFields, setShowSmtpFields] = useState(false);
  const [useTls, setUseTls] = useState(true);

  // Outlook OAuth fields
  const [oauthClientId, setOauthClientId] = useState("");
  const [oauthTenant, setOauthTenant] = useState<"consumers" | "common">(
    "consumers"
  );
  const [oauthSessionId, setOauthSessionId] = useState<string | null>(null);
  const [oauthAuthorizing, setOauthAuthorizing] = useState(false);
  const [showAzureGuide, setShowAzureGuide] = useState(false);

  // Proxy, notifications & enabled
  const [useProxy, setUseProxy] = useState(false);
  const [notifyEnabled, setNotifyEnabled] = useState(true);
  const [enabled, setEnabled] = useState(true);

  // Connection testing & save/delete state
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<TestConnectionResult | null>(
    null
  );
  const [saving, setSaving] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const applyPresetDefaults = (
    nextProvider: ProviderKind,
    resetColor = true
  ) => {
    const meta = PROVIDER_META[nextProvider];
    setProvider(nextProvider);
    setImapHost(meta.host);
    setImapPort(String(meta.port));
    setSmtpHost("");
    setSmtpPort("");
    setShowSmtpFields(false);
    setUseTls(meta.useTls);
    if (resetColor) {
      setColor(meta.defaultColor);
    }
    setUseProxy(meta.preferProxy && settings.proxyEnabled);
    setTestResult(null);
    setFormError(null);
    if (nextProvider === "outlook" && !oauthClientId.trim()) {
      setOauthClientId(settings.outlookDefaultClientId ?? "");
    }
  };

  useEffect(() => {
    if (!isOpen) return;

    setFormError(null);
    setTestResult(null);
    setConfirmDelete(false);
    setShowPassword(false);
    setPassword("");
    setOauthSessionId(null);
    setShowAzureGuide(false);

    if (editingAccount) {
      setProvider(editingAccount.provider);
      setLabel(editingAccount.label);
      setColor(editingAccount.color);
      setEmail(editingAccount.email);
      setImapHost(editingAccount.imapHost);
      setImapPort(String(editingAccount.imapPort));
      const existingSmtpHost = editingAccount.smtpHost ?? "";
      const existingSmtpPort = editingAccount.smtpPort
        ? String(editingAccount.smtpPort)
        : "";
      setSmtpHost(existingSmtpHost);
      setSmtpPort(existingSmtpPort);
      setShowSmtpFields(Boolean(existingSmtpHost || existingSmtpPort));
      setUseTls(editingAccount.useTls);
      setOauthClientId(
        editingAccount.oauthClientId ?? settings.outlookDefaultClientId ?? ""
      );
      setOauthTenant("consumers");
      setUseProxy(editingAccount.useProxy);
      setNotifyEnabled(editingAccount.notifyEnabled ?? true);
      setEnabled(editingAccount.enabled);
    } else {
      const startProvider = initialPreset ?? "gmail";
      const meta = PROVIDER_META[startProvider];
      setProvider(startProvider);
      setLabel("");
      setColor(meta.defaultColor);
      setEmail("");
      setImapHost(meta.host);
      setImapPort(String(meta.port));
      setSmtpHost("");
      setSmtpPort("");
      setShowSmtpFields(false);
      setUseTls(meta.useTls);
      setOauthClientId(settings.outlookDefaultClientId ?? "");
      setOauthTenant("consumers");
      setUseProxy(meta.preferProxy && settings.proxyEnabled);
      setNotifyEnabled(true);
      setEnabled(true);
    }
  }, [isOpen, editingAccount, initialPreset, settings]);

  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !saving && !deleting && !oauthAuthorizing) {
        onClose();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [isOpen, saving, deleting, oauthAuthorizing, onClose]);

  if (!isOpen) return null;

  const activeGroup = providerToGroup(provider);
  const authType: AuthType = provider === "outlook" ? "oauth2" : "password";

  const getSanitizedPassword = (): string => {
    if (provider === "gmail") {
      return password.replace(/\s+/g, "");
    }
    return password.trim();
  };

  const parsedPort = Number.parseInt(imapPort, 10);

  const handleSelectPresetGroup = (group: PresetGroup) => {
    if (group === "netease") {
      applyPresetDefaults("163");
    } else {
      applyPresetDefaults(group);
    }
  };

  const handleOutlookOAuth = async () => {
    const trimmedClientId = oauthClientId.trim();
    if (!trimmedClientId) {
      setFormError("请先填写 Azure 应用注册的 Client ID。");
      return;
    }

    setFormError(null);
    setOauthAuthorizing(true);
    try {
      const result = await startOutlookOAuth(
        trimmedClientId,
        oauthTenant,
        useProxy
      );
      setOauthSessionId(result.sessionId);
      if (result.emailHint && result.emailHint.trim()) {
        setEmail(result.emailHint.trim());
        if (!label.trim()) {
          setLabel(result.emailHint.trim().split("@")[0] || "Outlook");
        }
      }
    } catch (err) {
      setFormError(`Microsoft OAuth 授权失败：${formatError(err)}`);
    } finally {
      setOauthAuthorizing(false);
    }
  };

  const handleTestConnection = async () => {
    setFormError(null);
    setTestResult(null);

    const trimmedEmail = email.trim();
    if (!trimmedEmail) {
      setFormError("请先填写邮箱地址。");
      return;
    }

    if (provider === "custom") {
      if (!imapHost.trim()) {
        setFormError("请填写 IMAP 服务器地址。");
        return;
      }
      if (!Number.isInteger(parsedPort) || parsedPort < 1 || parsedPort > 65535) {
        setFormError("请输入有效的 IMAP 端口号（1~65535）。");
        return;
      }
    }

    const cleanedPass = getSanitizedPassword();
    const useStoredSecret =
      isEditing &&
      ((authType === "password" && !cleanedPass) ||
        (authType === "oauth2" && !oauthSessionId));

    if (!useStoredSecret) {
      if (authType === "password" && !cleanedPass) {
        setFormError("请先填写应用专用密码或授权码。");
        return;
      }
      if (authType === "oauth2" && !oauthSessionId) {
        setFormError("请先点击「使用 Microsoft 账号登录」完成 OAuth 授权。");
        return;
      }
    }

    setTesting(true);
    try {
      const result = await testConnection({
        provider,
        email: trimmedEmail,
        imapHost: imapHost.trim() || null,
        imapPort: Number.isInteger(parsedPort) ? parsedPort : 993,
        useTls,
        authType,
        password: authType === "password" && cleanedPass ? cleanedPass : null,
        oauthSessionId: authType === "oauth2" ? oauthSessionId : null,
        existingAccountId: useStoredSecret ? editingAccount!.id : null,
        useProxy,
      });
      setTestResult(result);
    } catch (err) {
      setTestResult({
        ok: false,
        message: formatError(err),
        inboxTotal: null,
        latencyMs: 0,
      });
    } finally {
      setTesting(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(null);

    const trimmedEmail = email.trim();
    if (!trimmedEmail) {
      setFormError("请输入邮箱地址。");
      return;
    }

    const finalLabel =
      label.trim() || trimmedEmail.split("@")[0] || PROVIDER_META[provider].name;

    const trimmedSmtpHost = smtpHost.trim();
    const trimmedSmtpPort = smtpPort.trim();
    let parsedSmtpPort: number | null = null;

    if (provider === "custom") {
      if (!imapHost.trim()) {
        setFormError("请输入 IMAP 服务器地址。");
        return;
      }
      if (!Number.isInteger(parsedPort) || parsedPort < 1 || parsedPort > 65535) {
        setFormError("请输入有效的 IMAP 端口号（1~65535）。");
        return;
      }
      if (trimmedSmtpPort) {
        const candidatePort = Number.parseInt(trimmedSmtpPort, 10);
        if (
          !Number.isInteger(candidatePort) ||
          candidatePort < 1 ||
          candidatePort > 65535
        ) {
          setFormError("请输入有效的 SMTP 端口号（1~65535）。");
          return;
        }
        parsedSmtpPort = candidatePort;
      }
    }

    const cleanedPass = getSanitizedPassword();

    if (!isEditing) {
      if (authType === "password" && !cleanedPass) {
        setFormError(
          provider === "gmail"
            ? "请输入 Google 应用专用密码。"
            : provider === "qq" || provider === "163" || provider === "126"
              ? "请输入邮箱 IMAP 授权码。"
              : "请输入邮箱密码或授权码。"
        );
        return;
      }
      if (authType === "oauth2" && !oauthSessionId) {
        setFormError("请先完成 Microsoft OAuth 2.0 授权登录。");
        return;
      }
    }

    setSaving(true);
    try {
      if (isEditing && editingAccount) {
        const updated = await updateAccount({
          id: editingAccount.id,
          label: finalLabel,
          color,
          imapHost: provider === "custom" ? imapHost.trim() : null,
          imapPort: provider === "custom" ? parsedPort : null,
          smtpHost: provider === "custom" ? trimmedSmtpHost : null,
          smtpPort:
            provider === "custom"
              ? parsedSmtpPort ?? (editingAccount.smtpPort ? 0 : null)
              : null,
          useTls: provider === "custom" ? useTls : null,
          password: authType === "password" && cleanedPass ? cleanedPass : null,
          oauthSessionId: authType === "oauth2" ? oauthSessionId : null,
          oauthClientId:
            authType === "oauth2" && oauthClientId.trim()
              ? oauthClientId.trim()
              : null,
          useProxy,
          enabled,
          notifyEnabled,
        });
        onSaved(updated, false);
      } else {
        const created = await createAccount({
          provider,
          label: finalLabel,
          color,
          email: trimmedEmail,
          imapHost: imapHost.trim() || null,
          imapPort: Number.isInteger(parsedPort) ? parsedPort : 993,
          smtpHost: provider === "custom" ? trimmedSmtpHost || null : null,
          smtpPort: provider === "custom" ? parsedSmtpPort : null,
          useTls,
          authType,
          password: authType === "password" ? cleanedPass : null,
          oauthSessionId: authType === "oauth2" ? oauthSessionId : null,
          oauthClientId:
            authType === "oauth2" && oauthClientId.trim()
              ? oauthClientId.trim()
              : null,
          useProxy,
          notifyEnabled,
        });
        onSaved(created, true);
      }
    } catch (err) {
      setFormError(formatError(err));
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!editingAccount) return;
    setDeleting(true);
    setFormError(null);
    try {
      await deleteAccount(editingAccount.id);
      onDeleted(editingAccount.id);
    } catch (err) {
      setFormError(`删除失败：${formatError(err)}`);
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-40 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      onMouseDown={(e) => {
        if (
          e.target === e.currentTarget &&
          !saving &&
          !deleting &&
          !oauthAuthorizing
        ) {
          onClose();
        }
      }}
    >
      <div className="flex max-h-[90vh] w-full max-w-[560px] flex-col overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl">
        {/* Modal Header */}
        <div className="flex shrink-0 items-center justify-between border-b border-[var(--border-hairline)] px-5 py-4">
          <div>
            <h2 className="text-[15px] font-semibold text-[var(--text-primary)]">
              {isEditing ? "编辑邮箱账号" : "添加邮箱账号"}
            </h2>
            <p className="mt-0.5 text-xs text-[var(--text-muted)]">
              {isEditing
                ? `${PROVIDER_META[provider].name} · ${editingAccount.email}`
                : "连接 IMAP 邮箱，凭据仅加密保存在本机"}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving || deleting || oauthAuthorizing}
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Scrollable Body */}
        <form
          id="account-modal-form"
          onSubmit={(e) => void handleSubmit(e)}
          className="min-h-0 flex-1 space-y-4 overflow-y-auto px-5 py-4"
        >
          {/* Provider Preset Selector (Create Mode Only) */}
          {!isEditing && (
            <div>
              <label className="mb-1.5 block text-xs font-medium text-[var(--text-secondary)]">
                选择邮箱服务商
              </label>
              <div className="grid grid-cols-5 gap-1.5">
                {PRESET_TABS.map((tab) => {
                  const selected = activeGroup === tab.id;
                  return (
                    <button
                      key={tab.id}
                      type="button"
                      onClick={() => handleSelectPresetGroup(tab.id)}
                      className={`flex flex-col items-center justify-center rounded-xl border px-2 py-2.5 text-center transition-colors duration-150 ${
                        selected
                          ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                          : "border-[var(--border-hairline)] bg-[var(--surface-subtle)]/55 text-[var(--text-secondary)] hover:border-[var(--border-subtle)] hover:bg-[var(--surface-subtle)]"
                      }`}
                    >
                      <span className="text-xs font-semibold leading-tight">
                        {tab.label}
                      </span>
                      <span
                        className={`mt-0.5 text-[10px] leading-tight ${
                          selected ? "opacity-80" : "text-[var(--text-muted)]"
                        }`}
                      >
                        {tab.sub}
                      </span>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {/* 163 / 126 Sub-selector */}
          {!isEditing && activeGroup === "netease" && (
            <div className="flex items-center gap-1 rounded-xl bg-[var(--surface-subtle)] p-1">
              <button
                type="button"
                onClick={() => applyPresetDefaults("163", false)}
                className={`flex-1 rounded-lg py-1.5 text-xs font-medium transition-colors duration-150 ${
                  provider === "163"
                    ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                    : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                }`}
              >
                163 邮箱 (imap.163.com:993)
              </button>
              <button
                type="button"
                onClick={() => applyPresetDefaults("126", false)}
                className={`flex-1 rounded-lg py-1.5 text-xs font-medium transition-colors duration-150 ${
                  provider === "126"
                    ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                    : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                }`}
              >
                126 邮箱 (imap.126.com:993)
              </button>
            </div>
          )}

          {/* Provider Inline Setup Guide */}
          {provider === "gmail" && (
            <div className="flex gap-2.5 rounded-xl border border-[var(--accent-border)] bg-[var(--accent-soft)] px-3.5 py-2.5 text-xs leading-relaxed text-[var(--text-primary)]">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--accent-soft-fg)]" />
              <div>
                Gmail 需开启两步验证，并在{" "}
                <span className="font-medium">
                  Google 账号 → 安全性 → 应用专用密码
                </span>{" "}
                中生成 16 位专用密码（粘贴时会自动去除空格）。服务器默认{" "}
                <code className="font-mono text-[11px]">imap.gmail.com:993</code>
                。
              </div>
            </div>
          )}

          {provider === "qq" && (
            <div className="flex gap-2.5 rounded-xl border border-[var(--accent-border)] bg-[var(--accent-soft)] px-3.5 py-2.5 text-xs leading-relaxed text-[var(--text-primary)]">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--accent-soft-fg)]" />
              <div>
                登录网页版 QQ 邮箱 →{" "}
                <span className="font-medium">
                  设置 → 账户 → POP3/IMAP/SMTP 服务
                </span>{" "}
                开启 IMAP 后获取 16 位授权码（请勿填写 QQ 登录密码）。服务器默认{" "}
                <code className="font-mono text-[11px]">imap.qq.com:993</code>。
              </div>
            </div>
          )}

          {(provider === "163" || provider === "126") && (
            <div className="flex gap-2.5 rounded-xl border border-emerald-500/20 bg-emerald-500/[0.07] px-3.5 py-2.5 text-xs leading-relaxed text-emerald-900 dark:text-emerald-200">
              <Shield className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <div>
                请在网页版网易邮箱开启{" "}
                <span className="font-medium">IMAP/SMTP 服务</span>{" "}
                并填入生成的客户端授权密码。MailDock 会自动发送 RFC 2971{" "}
                <code className="font-mono text-[11px]">IMAP ID</code>{" "}
                标识，避免网易返回{" "}
                <code className="font-mono text-[11px]">Unsafe Login</code>。
              </div>
            </div>
          )}

          {provider === "outlook" && (
            <div className="space-y-3 rounded-xl border border-[var(--accent-border)] bg-[var(--accent-soft)] p-3.5">
              <div className="flex items-start justify-between gap-2">
                <div className="text-xs leading-relaxed text-[var(--text-primary)]">
                  <div className="font-semibold">
                    Outlook / Hotmail OAuth 2.0 PKCE 授权
                  </div>
                  <p className="mt-0.5 text-[11px] text-[var(--text-secondary)]">
                    直连{" "}
                    <code className="font-mono">
                      outlook.office365.com:993
                    </code>
                    ，无需明文密码，令牌由本机加密刷新。
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setShowAzureGuide((prev) => !prev)}
                  className="btn-surface inline-flex shrink-0 items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium"
                >
                  <span>Azure 配置指南</span>
                  {showAzureGuide ? (
                    <ChevronUp className="h-3 w-3" />
                  ) : (
                    <ChevronDown className="h-3 w-3" />
                  )}
                </button>
              </div>

              {showAzureGuide && (
                <div className="space-y-1.5 rounded-lg border border-[var(--border-hairline)] bg-[var(--surface-elevated)] p-3 text-[11px] leading-relaxed text-[var(--text-secondary)]">
                  <p className="font-medium text-[var(--text-primary)]">
                    在 Microsoft Entra / Azure 应用注册（免费）：
                  </p>
                  <ol className="list-decimal space-y-1 pl-4">
                    <li>
                      创建新应用，受支持的账户类型选个人账户或任意组织+个人账户。
                    </li>
                    <li>
                      在 <span className="font-medium">Authentication</span>{" "}
                      添加平台{" "}
                      <code className="rounded bg-[var(--surface-subtle)] px-1 py-0.5 font-mono text-[10px]">
                        Mobile and desktop applications
                      </code>
                      ，重定向 URI 填写{" "}
                      <code className="rounded bg-[var(--surface-subtle)] px-1 py-0.5 font-mono text-[10px]">
                        http://localhost
                      </code>{" "}
                      并开启公开客户端流。
                    </li>
                    <li>
                      在 <span className="font-medium">API permissions</span>{" "}
                      添加委托权限{" "}
                      <code className="rounded bg-[var(--surface-subtle)] px-1 py-0.5 font-mono text-[10px]">
                        IMAP.AccessAsUser.All
                      </code>{" "}
                      与{" "}
                      <code className="rounded bg-[var(--surface-subtle)] px-1 py-0.5 font-mono text-[10px]">
                        offline_access
                      </code>
                      。
                    </li>
                    <li>复制「应用程序(客户端) ID」填入下方即可。</li>
                  </ol>
                </div>
              )}

              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
                <div className="sm:col-span-2">
                  <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                    Azure Client ID
                  </label>
                  <input
                    type="text"
                    value={oauthClientId}
                    onChange={(e) => setOauthClientId(e.target.value)}
                    placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                    className="input-surface h-8.5 w-full rounded-lg px-2.5 font-mono text-xs"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                    账号类型 (Tenant)
                  </label>
                  <select
                    value={oauthTenant}
                    onChange={(e) =>
                      setOauthTenant(
                        e.target.value === "common" ? "common" : "consumers"
                      )
                    }
                    className="input-surface h-8.5 w-full rounded-lg px-2 text-xs"
                  >
                    <option value="consumers">个人账号 (consumers)</option>
                    <option value="common">通用 (common)</option>
                  </select>
                </div>
              </div>

              <div className="flex flex-wrap items-center justify-between gap-2 pt-0.5">
                <button
                  type="button"
                  onClick={() => void handleOutlookOAuth()}
                  disabled={oauthAuthorizing}
                  className="btn-accent inline-flex h-8.5 items-center gap-1.5 rounded-lg px-3.5 text-xs font-medium disabled:opacity-60"
                >
                  {oauthAuthorizing ? (
                    <>
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                      <span>等待浏览器完成登录...</span>
                    </>
                  ) : (
                    <>
                      <ExternalLink className="h-3.5 w-3.5" />
                      <span>
                        {oauthSessionId || editingAccount?.oauthConnected
                          ? "重新使用 Microsoft 账号登录"
                          : "使用 Microsoft 账号登录"}
                      </span>
                    </>
                  )}
                </button>

                {(oauthSessionId || editingAccount?.oauthConnected) && (
                  <span className="inline-flex items-center gap-1 rounded-md bg-emerald-500/12 px-2 py-1 text-[11px] font-medium text-emerald-700 dark:text-emerald-300">
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    <span>{oauthSessionId ? "已授权（新会话）" : "已授权"}</span>
                  </span>
                )}
              </div>
            </div>
          )}

          {/* Nickname & Color Row */}
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                邮箱备注 / 别名
              </label>
              <input
                type="text"
                value={label}
                onChange={(e) => setLabel(e.target.value)}
                placeholder="例如：主力 Gmail、开发号"
                className="input-surface h-9 w-full rounded-lg px-3 text-xs"
              />
            </div>

            <div>
              <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                标识色标
              </label>
              <div className="flex h-9 items-center gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-subtle)]/55 px-2.5">
                {ACCOUNT_COLORS.map((swatch) => {
                  const isPicked =
                    color.toLowerCase() === swatch.toLowerCase();
                  return (
                    <button
                      key={swatch}
                      type="button"
                      onClick={() => setColor(swatch)}
                      title={swatch}
                      className={`flex h-5 w-5 items-center justify-center rounded-full transition-transform ${
                        isPicked
                          ? "scale-110 ring-2 ring-[var(--accent)] ring-offset-2 ring-offset-[var(--surface-elevated)]"
                          : "hover:scale-110"
                      }`}
                      style={{ backgroundColor: swatch }}
                    >
                      {isPicked && (
                        <Check className="h-3 w-3 text-white drop-shadow-xs" />
                      )}
                    </button>
                  );
                })}
              </div>
            </div>
          </div>

          {/* Email Address */}
          <div>
            <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
              邮箱地址
            </label>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              disabled={isEditing}
              placeholder={
                provider === "gmail"
                  ? "name@gmail.com"
                  : provider === "qq"
                    ? "123456@qq.com"
                    : provider === "163"
                      ? "name@163.com"
                      : provider === "126"
                        ? "name@126.com"
                        : provider === "outlook"
                          ? "name@outlook.com"
                          : "user@example.com"
              }
              className="input-surface h-9 w-full rounded-lg px-3 text-xs disabled:cursor-not-allowed disabled:bg-[var(--surface-subtle)] disabled:text-[var(--text-muted)]"
            />
          </div>

          {/* Password / Auth Code (Password Auth Providers) */}
          {authType === "password" && (
            <div>
              <div className="mb-1 flex items-center justify-between">
                <label className="text-xs font-medium text-[var(--text-secondary)]">
                  {provider === "gmail"
                    ? "Google 应用专用密码"
                    : provider === "qq" ||
                        provider === "163" ||
                        provider === "126"
                      ? "IMAP 授权码"
                      : "邮箱密码 / 授权码"}
                </label>
                {provider === "gmail" && (
                  <span className="text-[11px] text-[var(--text-faint)]">
                    自动去除空格
                  </span>
                )}
              </div>
              <div className="relative flex items-center">
                <input
                  type={showPassword ? "text" : "password"}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  onBlur={() => {
                    if (provider === "gmail" && /\s/.test(password)) {
                      setPassword(password.replace(/\s+/g, ""));
                    }
                  }}
                  placeholder={
                    isEditing
                      ? "留空表示保持原有加密凭据不变"
                      : provider === "gmail"
                        ? "xxxx xxxx xxxx xxxx"
                        : "请输入 16 位授权码或密码"
                  }
                  className="input-surface h-9 w-full rounded-lg pr-9 pl-3 font-mono text-xs"
                />
                <button
                  type="button"
                  onClick={() => setShowPassword((prev) => !prev)}
                  className="absolute right-2.5 text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                  title={showPassword ? "隐藏" : "显示"}
                >
                  {showPassword ? (
                    <EyeOff className="h-3.5 w-3.5" />
                  ) : (
                    <Eye className="h-3.5 w-3.5" />
                  )}
                </button>
              </div>
            </div>
          )}

          {/* Custom IMAP & Optional SMTP Server Settings */}
          {provider === "custom" && (
            <div className="space-y-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 p-3">
              <div className="grid grid-cols-12 gap-2.5">
                <div className="col-span-6">
                  <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                    IMAP 服务器
                  </label>
                  <input
                    type="text"
                    value={imapHost}
                    onChange={(e) => setImapHost(e.target.value)}
                    placeholder="imap.example.com"
                    className="input-surface h-8.5 w-full rounded-lg px-2.5 font-mono text-xs"
                  />
                </div>

                <div className="col-span-2">
                  <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                    端口
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={65535}
                    value={imapPort}
                    onChange={(e) => setImapPort(e.target.value)}
                    className="input-surface h-8.5 w-full rounded-lg px-2 font-mono text-xs"
                  />
                </div>

                <div className="col-span-4">
                  <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                    加密方式
                  </label>
                  <div className="flex h-8.5 rounded-lg bg-[var(--surface-subtle)] p-0.5">
                    <button
                      type="button"
                      onClick={() => {
                        setUseTls(true);
                        if (imapPort === "143") setImapPort("993");
                      }}
                      className={`flex-1 rounded-md text-[11px] font-medium transition-colors duration-150 ${
                        useTls
                          ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                          : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                      }`}
                    >
                      TLS
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setUseTls(false);
                        if (imapPort === "993") setImapPort("143");
                      }}
                      className={`flex-1 rounded-md text-[11px] font-medium transition-colors duration-150 ${
                        !useTls
                          ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                          : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                      }`}
                    >
                      STARTTLS
                    </button>
                  </div>
                </div>
              </div>

              <div className="border-t border-[var(--border-hairline)] pt-2.5">
                <button
                  type="button"
                  onClick={() => setShowSmtpFields((prev) => !prev)}
                  className="inline-flex items-center gap-1.5 text-[11.5px] font-medium text-[var(--text-secondary)] transition-colors hover:text-[var(--text-primary)]"
                >
                  {showSmtpFields ? (
                    <ChevronUp className="h-3.5 w-3.5" />
                  ) : (
                    <ChevronDown className="h-3.5 w-3.5" />
                  )}
                  <span>发信服务器 (SMTP，可选)</span>
                  <span className="font-normal text-[var(--text-faint)]">
                    留空自动推断
                  </span>
                </button>

                {showSmtpFields && (
                  <div className="mt-2.5 grid grid-cols-12 gap-2.5">
                    <div className="col-span-9">
                      <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                        SMTP 服务器
                      </label>
                      <input
                        type="text"
                        value={smtpHost}
                        onChange={(e) => setSmtpHost(e.target.value)}
                        placeholder="留空自动推断，如 smtp.example.com"
                        className="input-surface h-8.5 w-full rounded-lg px-2.5 font-mono text-xs"
                      />
                    </div>
                    <div className="col-span-3">
                      <label className="mb-1 block text-[11px] font-medium text-[var(--text-secondary)]">
                        SMTP 端口
                      </label>
                      <input
                        type="number"
                        min={1}
                        max={65535}
                        value={smtpPort}
                        onChange={(e) => setSmtpPort(e.target.value)}
                        placeholder="465"
                        className="input-surface h-8.5 w-full rounded-lg px-2 font-mono text-xs"
                      />
                    </div>
                  </div>
                )}
              </div>
            </div>
          )}

          {/* Per-Account Proxy Toggle & Enabled Toggle */}
          <div className="space-y-2.5 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 px-3.5 py-3">
            <label className="flex cursor-pointer items-center justify-between gap-3">
              <div>
                <div className="text-xs font-medium text-[var(--text-primary)]">
                  此账号走全局代理
                </div>
                <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                  {settings.proxyEnabled
                    ? `当前代理：${settings.proxyProtocol.toUpperCase()} ${settings.proxyHost}:${settings.proxyPort}`
                    : "全局代理未开启；可在「设置 → 网络代理」中启用"}
                </div>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={useProxy}
                onClick={() => setUseProxy((prev) => !prev)}
                className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                  useProxy
                    ? "bg-[var(--accent)]"
                    : "bg-[var(--border-strong)]"
                }`}
              >
                <span
                  className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                    useProxy
                      ? "translate-x-4.5 bg-[var(--accent-fg)]"
                      : "translate-x-1 bg-white"
                  }`}
                />
              </button>
            </label>

            <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-[var(--border-hairline)] pt-2.5">
              <div>
                <div className="text-xs font-medium text-[var(--text-primary)]">
                  接收此邮箱的验证码通知
                </div>
                <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                  收到新验证码时弹出桌面提醒，并在开启协同推送时转发到手机端
                </div>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={notifyEnabled}
                onClick={() => setNotifyEnabled((prev) => !prev)}
                className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                  notifyEnabled
                    ? "bg-[var(--accent)]"
                    : "bg-[var(--border-strong)]"
                }`}
              >
                <span
                  className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                    notifyEnabled
                      ? "translate-x-4.5 bg-[var(--accent-fg)]"
                      : "translate-x-1 bg-white"
                  }`}
                />
              </button>
            </label>

            {isEditing && (
              <label className="flex cursor-pointer items-center justify-between gap-3 border-t border-[var(--border-hairline)] pt-2.5">
                <div>
                  <div className="text-xs font-medium text-[var(--text-primary)]">
                    启用自动同步
                  </div>
                  <div className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                    暂停后保留本地缓存邮件，但不再后台拉取
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  onClick={() => setEnabled((prev) => !prev)}
                  className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors duration-150 ${
                    enabled
                      ? "bg-[var(--accent)]"
                      : "bg-[var(--border-strong)]"
                  }`}
                >
                  <span
                    className={`inline-block h-3.5 w-3.5 transform rounded-full shadow-xs transition-transform duration-150 ${
                      enabled
                        ? "translate-x-4.5 bg-[var(--accent-fg)]"
                        : "translate-x-1 bg-white"
                    }`}
                  />
                </button>
              </label>
            )}
          </div>

          {/* Connection Test Result */}
          {testResult && (
            <div
              className={`flex items-start gap-2.5 rounded-xl border px-3.5 py-2.5 text-xs ${
                testResult.ok
                  ? "border-emerald-500/25 bg-emerald-500/[0.08] text-emerald-900 dark:text-emerald-200"
                  : "border-red-500/25 bg-red-500/[0.08] text-red-700 dark:text-red-300"
              }`}
            >
              {testResult.ok ? (
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              ) : (
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-600 dark:text-red-400" />
              )}
              <div className="min-w-0 flex-1">
                <div className="font-medium">
                  {testResult.ok ? "连接测试通过" : "连接测试失败"}
                  {testResult.ok && (
                    <span className="ml-2 font-mono text-[11px] font-normal opacity-80">
                      {testResult.latencyMs} ms
                      {testResult.inboxTotal !== null
                        ? ` · 收件箱共 ${testResult.inboxTotal} 封`
                        : ""}
                    </span>
                  )}
                </div>
                {testResult.message && (
                  <p className="mt-0.5 break-words opacity-90">
                    {testResult.message}
                  </p>
                )}
              </div>
            </div>
          )}

          {/* Inline Form Validation / API Error */}
          {formError && (
            <div className="flex items-start gap-2 rounded-xl border border-red-500/25 bg-red-500/[0.08] px-3.5 py-2.5 text-xs text-red-700 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{formError}</span>
            </div>
          )}
        </form>

        {/* Modal Footer */}
        <div className="flex shrink-0 items-center justify-between gap-2 border-t border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-3.5">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void handleTestConnection()}
              disabled={testing || saving || deleting || oauthAuthorizing}
              className="btn-surface inline-flex h-8.5 items-center gap-1.5 rounded-lg px-3 text-xs font-medium disabled:opacity-50"
            >
              {testing ? (
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
              ) : (
                <PlugZap className="h-3.5 w-3.5" />
              )}
              <span>测试连接</span>
            </button>

            {isEditing && !confirmDelete && (
              <button
                type="button"
                onClick={() => setConfirmDelete(true)}
                disabled={saving || deleting}
                className="inline-flex h-8.5 items-center gap-1 rounded-lg px-2.5 text-xs font-medium text-red-600 transition-colors hover:bg-red-500/10 disabled:opacity-50 dark:text-red-400"
              >
                <Trash2 className="h-3.5 w-3.5" />
                <span>删除</span>
              </button>
            )}

            {isEditing && confirmDelete && (
              <div className="inline-flex items-center gap-1 rounded-lg border border-red-500/30 bg-red-500/10 px-2 py-1">
                <button
                  type="button"
                  onClick={() => void handleDelete()}
                  disabled={deleting}
                  className="inline-flex items-center gap-1 rounded bg-red-600 px-2 py-0.5 text-[11px] font-medium text-white hover:bg-red-700 disabled:opacity-50"
                >
                  {deleting && <Loader2 className="h-3 w-3 animate-spin" />}
                  <span>确认删除</span>
                </button>
                <button
                  type="button"
                  onClick={() => setConfirmDelete(false)}
                  disabled={deleting}
                  className="rounded px-1.5 py-0.5 text-[11px] text-[var(--text-secondary)] hover:bg-[var(--surface-hover)]"
                >
                  取消
                </button>
              </div>
            )}
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              disabled={saving || deleting || oauthAuthorizing}
              className="inline-flex h-8.5 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
            >
              取消
            </button>
            <button
              type="submit"
              form="account-modal-form"
              disabled={saving || deleting || oauthAuthorizing}
              className="btn-accent inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium disabled:opacity-50"
            >
              {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              <span>{isEditing ? "保存修改" : "添加邮箱"}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
