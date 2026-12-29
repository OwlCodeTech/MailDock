import {
  AlertCircle,
  Inbox,
  KeyRound,
  Loader2,
  Monitor,
  Moon,
  Pencil,
  Plus,
  RefreshCw,
  Settings,
  Shield,
  Sun,
} from "lucide-react";
import type {
  AccountSummary,
  AppSettingsView,
  SettingsSection,
  SyncStatusEvent,
  ThemeMode,
  ViewScope,
} from "../types";

interface SidebarProps {
  accounts: AccountSummary[];
  settings: AppSettingsView;
  viewScope: ViewScope;
  syncStatusMap: Record<string, SyncStatusEvent>;
  isSyncingAll: boolean;
  onSelectScope: (scope: ViewScope) => void;
  onRefreshAll: () => void;
  onSyncAccount: (accountId: string) => void;
  onAddAccount: () => void;
  onEditAccount: (account: AccountSummary) => void;
  onOpenSettings: (section?: SettingsSection) => void;
  onCycleTheme: () => void;
}

const THEME_LABELS: Record<ThemeMode, string> = {
  system: "主题：跟随系统（点击切换）",
  light: "主题：浅色模式（点击切换）",
  dark: "主题：深色模式（点击切换）",
};

export function Sidebar({
  accounts,
  settings,
  viewScope,
  syncStatusMap,
  isSyncingAll,
  onSelectScope,
  onRefreshAll,
  onSyncAccount,
  onAddAccount,
  onEditAccount,
  onOpenSettings,
  onCycleTheme,
}: SidebarProps) {
  const totalUnread = accounts.reduce((sum, acc) => sum + acc.unreadCount, 0);
  const totalOtp = accounts.reduce((sum, acc) => sum + acc.otpCount, 0);
  const anyAccountSyncing =
    isSyncingAll ||
    Object.values(syncStatusMap).some((status) => status.state === "syncing");

  const ThemeIcon =
    settings.theme === "light"
      ? Sun
      : settings.theme === "dark"
        ? Moon
        : Monitor;

  return (
    <aside className="flex h-full w-[244px] shrink-0 flex-col border-r border-zinc-200/80 bg-zinc-50/90 select-none dark:border-zinc-800/80 dark:bg-zinc-950">
      {/* Top Brand Header */}
      <div className="flex h-13 shrink-0 items-center justify-between border-b border-zinc-200/70 px-3.5 dark:border-zinc-800/70">
        <div className="flex items-center gap-2.5">
          <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-zinc-900 text-white shadow-xs dark:bg-zinc-100 dark:text-zinc-950">
            <svg
              viewBox="0 0 24 24"
              fill="none"
              className="h-4 w-4"
              aria-hidden="true"
            >
              <rect
                x="3"
                y="5"
                width="18"
                height="14"
                rx="3"
                stroke="currentColor"
                strokeWidth="2"
              />
              <path
                d="M4.5 7.5L12 13L19.5 7.5"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
              <circle cx="17.5" cy="15.5" r="1.5" fill="currentColor" />
            </svg>
          </div>
          <div className="leading-none">
            <span className="text-[14px] font-semibold tracking-tight text-zinc-900 dark:text-zinc-100">
              MailDock
            </span>
          </div>
        </div>

        <button
          type="button"
          onClick={onRefreshAll}
          disabled={accounts.length === 0 || anyAccountSyncing}
          title="立即刷新全部邮箱 (Ctrl+R)"
          className="inline-flex h-7 items-center gap-1.5 rounded-md border border-zinc-200/80 bg-white px-2 text-xs font-medium text-zinc-600 shadow-2xs transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-45 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
        >
          <RefreshCw
            className={`h-3.5 w-3.5 ${anyAccountSyncing ? "animate-spin text-blue-600 dark:text-blue-400" : ""}`}
          />
          <span>刷新</span>
        </button>
      </div>

      {/* Primary Unified Views */}
      <div className="px-2.5 pt-3 pb-2">
        <nav className="space-y-0.5" aria-label="主视图">
          <button
            type="button"
            onClick={() => onSelectScope({ kind: "all" })}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-2 text-[13px] font-medium transition-colors ${
              viewScope.kind === "all"
                ? "bg-zinc-200/80 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex items-center gap-2.5 truncate">
              <Inbox className="h-4 w-4 shrink-0" />
              <span className="truncate">全部收件箱</span>
            </span>
            {totalUnread > 0 && (
              <span className="ml-2 inline-flex min-w-5 items-center justify-center rounded-full bg-zinc-900 px-1.5 py-0.5 font-mono text-[11px] leading-none font-medium tabular-nums text-white dark:bg-zinc-100 dark:text-zinc-900">
                {totalUnread > 99 ? "99+" : totalUnread}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => onSelectScope({ kind: "otp" })}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-2 text-[13px] font-medium transition-colors ${
              viewScope.kind === "otp"
                ? "bg-emerald-500/12 text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-300"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex items-center gap-2.5 truncate">
              <KeyRound
                className={`h-4 w-4 shrink-0 ${
                  viewScope.kind === "otp"
                    ? "text-emerald-600 dark:text-emerald-400"
                    : ""
                }`}
              />
              <span className="truncate">验证码收件箱</span>
            </span>
            {totalOtp > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[11px] leading-none font-medium tabular-nums ${
                  viewScope.kind === "otp"
                    ? "bg-emerald-600 text-white dark:bg-emerald-500 dark:text-zinc-950"
                    : "bg-emerald-500/12 text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300"
                }`}
              >
                {totalOtp > 99 ? "99+" : totalOtp}
              </span>
            )}
          </button>
        </nav>
      </div>

      {/* Mailbox Accounts List */}
      <div className="flex min-h-0 flex-1 flex-col px-2.5 pt-2">
        <div className="mb-1.5 flex items-center justify-between px-2">
          <div className="flex items-center gap-1.5">
            <span className="text-[11px] font-semibold tracking-wider text-zinc-400 uppercase dark:text-zinc-500">
              邮箱列表
            </span>
            <span className="rounded bg-zinc-200/70 px-1.5 py-0.25 font-mono text-[10px] font-medium tabular-nums text-zinc-500 dark:bg-zinc-800/80 dark:text-zinc-400">
              {accounts.length}
            </span>
          </div>
          <button
            type="button"
            onClick={onAddAccount}
            title="添加邮箱"
            className="inline-flex h-6 w-6 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-200/70 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        <div className="min-h-0 flex-1 space-y-0.5 overflow-y-auto pr-0.5 pb-2">
          {accounts.length === 0 ? (
            <button
              type="button"
              onClick={onAddAccount}
              className="mt-1 flex w-full flex-col items-center justify-center rounded-xl border border-dashed border-zinc-300/90 px-3 py-5 text-center transition-colors hover:border-zinc-400 hover:bg-zinc-100/70 dark:border-zinc-800 dark:hover:border-zinc-700 dark:hover:bg-zinc-900/60"
            >
              <div className="flex h-8 w-8 items-center justify-center rounded-full bg-zinc-200/70 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300">
                <Plus className="h-4 w-4" />
              </div>
              <span className="mt-2 text-xs font-medium text-zinc-700 dark:text-zinc-300">
                添加第一个邮箱
              </span>
              <span className="mt-0.5 text-[11px] text-zinc-400 dark:text-zinc-500">
                支持 Gmail / QQ / 163 / Outlook
              </span>
            </button>
          ) : (
            accounts.map((account) => {
              const isActive =
                viewScope.kind === "account" &&
                viewScope.accountId === account.id;
              const liveStatus = syncStatusMap[account.id];
              const isSyncing = liveStatus?.state === "syncing";
              const errorMessage =
                liveStatus?.state === "error"
                  ? liveStatus.error
                  : liveStatus?.state === "idle"
                    ? null
                    : account.lastError;

              return (
                <div
                  key={account.id}
                  role="button"
                  tabIndex={0}
                  onClick={() =>
                    onSelectScope({ kind: "account", accountId: account.id })
                  }
                  onKeyDown={(e) => {
                    if (e.key === "Enter" || e.key === " ") {
                      e.preventDefault();
                      onSelectScope({ kind: "account", accountId: account.id });
                    }
                  }}
                  className={`group relative flex w-full cursor-pointer items-center gap-2.5 rounded-lg px-2.5 py-2 text-left transition-colors ${
                    isActive
                      ? "bg-zinc-200/80 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                      : "text-zinc-700 hover:bg-zinc-200/45 dark:text-zinc-300 dark:hover:bg-zinc-900"
                  } ${!account.enabled ? "opacity-60" : ""}`}
                >
                  {/* Color dot */}
                  <span
                    className="h-2.5 w-2.5 shrink-0 rounded-full ring-2 ring-white dark:ring-zinc-950"
                    style={{ backgroundColor: account.color }}
                  />

                  {/* Name & Email */}
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-1.5">
                      <span className="truncate text-[13px] font-medium leading-tight">
                        {account.label}
                      </span>
                      {account.useProxy && (
                        <span className="shrink-0 rounded bg-zinc-200/85 px-1 py-0.25 text-[9px] font-medium text-zinc-600 dark:bg-zinc-800 dark:text-zinc-400">
                          代理
                        </span>
                      )}
                      {!account.enabled && (
                        <span className="shrink-0 rounded bg-zinc-200/80 px-1 py-0.25 text-[9px] font-medium text-zinc-500 dark:bg-zinc-800 dark:text-zinc-500">
                          暂停
                        </span>
                      )}
                    </div>
                    <div className="mt-0.5 truncate text-[11px] leading-tight text-zinc-400 dark:text-zinc-500">
                      {account.email}
                    </div>
                  </div>

                  {/* Right side: live status / unread / hover actions */}
                  <div className="flex shrink-0 items-center gap-1">
                    {isSyncing && (
                      <Loader2
                        className="h-3.5 w-3.5 animate-spin text-blue-600 dark:text-blue-400"
                        aria-label="正在同步"
                      />
                    )}

                    {!isSyncing && errorMessage && (
                      <span
                        title={`同步失败：${errorMessage}`}
                        className="inline-flex text-red-500 dark:text-red-400"
                      >
                        <AlertCircle className="h-3.5 w-3.5" />
                      </span>
                    )}

                    {/* Hover quick actions */}
                    <div className="hidden items-center gap-0.5 group-hover:flex group-focus-within:flex">
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          onSyncAccount(account.id);
                        }}
                        disabled={isSyncing || !account.enabled}
                        title="同步此邮箱"
                        className="inline-flex h-6 w-6 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 disabled:opacity-40 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                      >
                        <RefreshCw className="h-3 w-3" />
                      </button>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          onEditAccount(account);
                        }}
                        title="编辑邮箱设置"
                        className="inline-flex h-6 w-6 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                      >
                        <Pencil className="h-3 w-3" />
                      </button>
                    </div>

                    {/* Unread badge (hidden while hovering to keep row clean) */}
                    {account.unreadCount > 0 && (
                      <span className="inline-flex min-w-4.5 items-center justify-center rounded-full bg-zinc-200 px-1.5 py-0.5 font-mono text-[11px] leading-none font-medium tabular-nums text-zinc-700 group-hover:hidden dark:bg-zinc-800 dark:text-zinc-200">
                        {account.unreadCount > 99 ? "99+" : account.unreadCount}
                      </span>
                    )}
                  </div>
                </div>
              );
            })
          )}
        </div>
      </div>

      {/* Bottom Status & Controls Bar */}
      <div className="shrink-0 space-y-2 border-t border-zinc-200/80 p-2.5 dark:border-zinc-800/80">
        {/* Proxy status pill */}
        <button
          type="button"
          onClick={() => onOpenSettings("proxy")}
          title="点击配置网络代理"
          className={`flex w-full items-center justify-between gap-2 rounded-lg border px-2.5 py-1.5 text-left text-xs transition-colors ${
            settings.proxyEnabled
              ? "border-emerald-200/80 bg-emerald-50/80 text-emerald-800 hover:bg-emerald-100/70 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-300 dark:hover:bg-emerald-500/15"
              : "border-zinc-200/80 bg-white text-zinc-600 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900/80 dark:text-zinc-400 dark:hover:bg-zinc-800/80"
          }`}
        >
          <span className="flex min-w-0 items-center gap-1.5">
            <span
              className={`h-1.5 w-1.5 shrink-0 rounded-full ${
                settings.proxyEnabled
                  ? "bg-emerald-500"
                  : "bg-zinc-400 dark:bg-zinc-600"
              }`}
            />
            <span className="truncate font-medium">
              {settings.proxyEnabled ? "代理已开启" : "直连模式"}
            </span>
          </span>
          {settings.proxyEnabled ? (
            <span className="max-w-[105px] truncate font-mono text-[10px] opacity-80">
              {settings.proxyHost}:{settings.proxyPort}
            </span>
          ) : (
            <Shield className="h-3 w-3 shrink-0 opacity-50" />
          )}
        </button>

        {/* Theme & Settings row */}
        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={onCycleTheme}
            title={THEME_LABELS[settings.theme]}
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-zinc-200/80 bg-white text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <ThemeIcon className="h-3.5 w-3.5" />
          </button>

          <button
            type="button"
            onClick={() => onOpenSettings("sync")}
            className="flex h-8 flex-1 items-center justify-center gap-1.5 rounded-lg border border-zinc-200/80 bg-white px-2.5 text-xs font-medium text-zinc-700 transition-colors hover:bg-zinc-100 hover:text-zinc-950 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Settings className="h-3.5 w-3.5" />
            <span>设置</span>
          </button>
        </div>
      </div>
    </aside>
  );
}
