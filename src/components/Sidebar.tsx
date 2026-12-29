import { useEffect, useState } from "react";
import {
  AlertCircle,
  ChevronDown,
  ChevronRight,
  FileEdit,
  Inbox,
  Loader2,
  Monitor,
  Moon,
  Pencil,
  Plus,
  RefreshCw,
  Send,
  Settings,
  Shield,
  ShieldAlert,
  Smartphone,
  Sun,
} from "lucide-react";
import { PROVIDER_GROUPS } from "../lib/format";
import type {
  AccountSummary,
  AppSettingsView,
  FolderCounts,
  FolderKind,
  ProviderGroupId,
  ProviderKind,
  SettingsSection,
  SyncStatusEvent,
  ThemeMode,
  ViewScope,
} from "../types";

interface SidebarProps {
  width: number;
  accounts: AccountSummary[];
  settings: AppSettingsView;
  viewScope: ViewScope;
  activeFolder: FolderKind;
  folderCounts: FolderCounts;
  syncStatusMap: Record<string, SyncStatusEvent>;
  isSyncingAll: boolean;
  syncingFolder: FolderKind | null;
  onSelectScope: (scope: ViewScope) => void;
  onSelectFolder: (folder: FolderKind) => void;
  onRefreshAll: () => void;
  onSyncProviderGroup: (providers: ProviderKind[]) => void;
  onSyncAccount: (accountId: string) => void;
  onAddAccount: (preset?: ProviderKind) => void;
  onEditAccount: (account: AccountSummary) => void;
  onOpenSettings: (section?: SettingsSection) => void;
  onCycleTheme: () => void;
}

const COLLAPSED_GROUPS_KEY = "maildock:collapsed-provider-groups";

const THEME_LABELS: Record<ThemeMode, string> = {
  system: "主题：跟随系统（点击切换）",
  light: "主题：浅色模式（点击切换）",
  dark: "主题：深色模式（点击切换）",
};

const FOLDER_ITEMS: {
  id: FolderKind;
  label: string;
  Icon: typeof Inbox;
}[] = [
  { id: "inbox", label: "收件箱", Icon: Inbox },
  { id: "junk", label: "垃圾箱", Icon: ShieldAlert },
  { id: "sent", label: "已发送", Icon: Send },
  { id: "drafts", label: "草稿箱", Icon: FileEdit },
];

function readCollapsedGroups(): Record<string, boolean> {
  try {
    const raw = window.localStorage.getItem(COLLAPSED_GROUPS_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    if (parsed && typeof parsed === "object") {
      return parsed as Record<string, boolean>;
    }
  } catch {
    // Ignore storage read errors
  }
  return {};
}

function getAccountError(
  account: AccountSummary,
  syncStatusMap: Record<string, SyncStatusEvent>
): string | null {
  const liveStatus = syncStatusMap[account.id];
  if (liveStatus?.state === "error") {
    return liveStatus.error;
  }
  if (liveStatus?.state === "idle") {
    return null;
  }
  return account.lastError;
}

export function Sidebar({
  width,
  accounts,
  settings,
  viewScope,
  activeFolder,
  folderCounts,
  syncStatusMap,
  isSyncingAll,
  syncingFolder,
  onSelectScope,
  onSelectFolder,
  onRefreshAll,
  onSyncProviderGroup,
  onSyncAccount,
  onAddAccount,
  onEditAccount,
  onOpenSettings,
  onCycleTheme,
}: SidebarProps) {
  const [collapsedGroups, setCollapsedGroups] =
    useState<Record<string, boolean>>(readCollapsedGroups);

  useEffect(() => {
    try {
      window.localStorage.setItem(
        COLLAPSED_GROUPS_KEY,
        JSON.stringify(collapsedGroups)
      );
    } catch {
      // Ignore storage write errors
    }
  }, [collapsedGroups]);

  const toggleGroup = (groupId: ProviderGroupId) => {
    setCollapsedGroups((prev) => ({
      ...prev,
      [groupId]: !prev[groupId],
    }));
  };

  const totalUnread = accounts.reduce((sum, acc) => sum + acc.unreadCount, 0);
  const anyAccountSyncing =
    isSyncingAll ||
    syncingFolder !== null ||
    Object.values(syncStatusMap).some((status) => status.state === "syncing");

  const ThemeIcon =
    settings.theme === "light"
      ? Sun
      : settings.theme === "dark"
        ? Moon
        : Monitor;

  const groupedAccounts = PROVIDER_GROUPS.map((group) => ({
    group,
    items: accounts.filter((acc) => group.providers.includes(acc.provider)),
  })).filter((entry) => entry.items.length > 0);

  const getFolderBadge = (folder: FolderKind): number => {
    switch (folder) {
      case "inbox":
        return folderCounts.inboxUnread;
      case "junk":
        return folderCounts.junkUnread;
      case "sent":
        return folderCounts.sent;
      case "drafts":
        return folderCounts.drafts;
    }
  };

  return (
    <aside
      style={{ width }}
      className="flex h-full shrink-0 flex-col border-r border-zinc-200/80 bg-zinc-50/90 select-none dark:border-zinc-800/80 dark:bg-zinc-950"
    >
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

      {/* Tier 1: Unified Inbox + Compact 4-Folder Switcher */}
      <div className="space-y-2 border-b border-zinc-200/60 px-2.5 pt-3 pb-2.5 dark:border-zinc-800/60">
        <nav aria-label="统一收件箱">
          <button
            type="button"
            onClick={() => onSelectScope({ kind: "all" })}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-2 text-[13px] font-medium transition-colors ${
              viewScope.kind === "all"
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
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
        </nav>

        {/* Compact 4-Folder Switcher */}
        <div
          role="tablist"
          aria-label="文件夹切换"
          className="grid grid-cols-2 gap-1 rounded-lg bg-zinc-200/45 p-1 dark:bg-zinc-900/80"
        >
          {FOLDER_ITEMS.map(({ id, label, Icon }) => {
            const isActive = activeFolder === id;
            const badge = getFolderBadge(id);
            const isSyncingThis = syncingFolder === id;
            const isJunkUnread = id === "junk" && badge > 0;

            return (
              <button
                key={id}
                type="button"
                role="tab"
                aria-selected={isActive}
                onClick={() => onSelectFolder(id)}
                className={`flex items-center justify-between gap-1 rounded-md px-2 py-1.5 text-[11.5px] font-medium transition-colors ${
                  isActive
                    ? "bg-white text-zinc-950 shadow-2xs dark:bg-zinc-800 dark:text-zinc-50"
                    : "text-zinc-500 hover:bg-white/55 hover:text-zinc-800 dark:text-zinc-400 dark:hover:bg-zinc-800/60 dark:hover:text-zinc-200"
                }`}
              >
                <span className="flex min-w-0 items-center gap-1.5">
                  {isSyncingThis ? (
                    <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-blue-600 dark:text-blue-400" />
                  ) : (
                    <Icon
                      className={`h-3.5 w-3.5 shrink-0 ${
                        isActive
                          ? id === "junk"
                            ? "text-amber-600 dark:text-amber-400"
                            : "text-zinc-900 dark:text-zinc-100"
                          : "opacity-75"
                      }`}
                    />
                  )}
                  <span className="truncate">{label}</span>
                </span>

                {badge > 0 && (
                  <span
                    className={`shrink-0 rounded-full px-1.5 py-0.25 font-mono text-[10px] leading-tight tabular-nums ${
                      isJunkUnread
                        ? "bg-amber-500/15 font-semibold text-amber-700 dark:bg-amber-500/20 dark:text-amber-300"
                        : isActive
                          ? "bg-zinc-900/10 font-semibold text-zinc-800 dark:bg-zinc-100/15 dark:text-zinc-100"
                          : "bg-zinc-200/80 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-400"
                    }`}
                  >
                    {badge > 99 ? "99+" : badge}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      </div>

      {/* Tier 2 & Tier 3: Collapsible Layered Provider Tree */}
      <div className="flex min-h-0 flex-1 flex-col px-2.5 pt-2.5">
        <div className="mb-1.5 flex items-center justify-between px-1.5">
          <div className="flex items-center gap-1.5">
            <span className="text-[11px] font-semibold tracking-wider text-zinc-400 uppercase dark:text-zinc-500">
              邮箱分组
            </span>
            <span className="rounded bg-zinc-200/70 px-1.5 py-0.25 font-mono text-[10px] font-medium tabular-nums text-zinc-500 dark:bg-zinc-800/80 dark:text-zinc-400">
              {accounts.length}
            </span>
          </div>
          <button
            type="button"
            onClick={() => onAddAccount()}
            title="添加邮箱"
            className="inline-flex h-6 w-6 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-200/70 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        <div className="min-h-0 flex-1 space-y-1.5 overflow-y-auto pr-0.5 pb-2">
          {accounts.length === 0 ? (
            <button
              type="button"
              onClick={() => onAddAccount()}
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
            groupedAccounts.map(({ group, items }) => {
              const isCollapsed = Boolean(collapsedGroups[group.id]);
              const isGroupActive =
                viewScope.kind === "provider" &&
                viewScope.groupId === group.id;
              const groupUnread = items.reduce(
                (sum, acc) => sum + acc.unreadCount,
                0
              );
              const groupSyncing = items.some(
                (acc) => syncStatusMap[acc.id]?.state === "syncing"
              );
              const groupErrors = items.filter((acc) =>
                Boolean(getAccountError(acc, syncStatusMap))
              );
              const groupHasEnabled = items.some((acc) => acc.enabled);

              return (
                <div key={group.id}>
                  {/* Tier 2: Provider Group Header Row */}
                  <div
                    role="button"
                    tabIndex={0}
                    onClick={() =>
                      onSelectScope({
                        kind: "provider",
                        groupId: group.id,
                        providers: group.providers,
                      })
                    }
                    onKeyDown={(e) => {
                      if (e.key === "Enter" || e.key === " ") {
                        e.preventDefault();
                        onSelectScope({
                          kind: "provider",
                          groupId: group.id,
                          providers: group.providers,
                        });
                      }
                    }}
                    className={`group flex w-full cursor-pointer items-center gap-1.5 rounded-lg px-1.5 py-1.5 text-left transition-colors ${
                      isGroupActive
                        ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                        : "text-zinc-700 hover:bg-zinc-200/45 dark:text-zinc-300 dark:hover:bg-zinc-900"
                    }`}
                  >
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        toggleGroup(group.id);
                      }}
                      title={isCollapsed ? "展开分组" : "折叠分组"}
                      className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded text-zinc-400 transition-colors hover:bg-zinc-300/60 hover:text-zinc-700 dark:text-zinc-500 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-200"
                    >
                      {isCollapsed ? (
                        <ChevronRight className="h-3.5 w-3.5" />
                      ) : (
                        <ChevronDown className="h-3.5 w-3.5" />
                      )}
                    </button>

                    {/* Subtle Brand Monogram Glyph */}
                    <span
                      className={`inline-flex h-5 min-w-5 shrink-0 items-center justify-center rounded-md px-1 font-mono text-[9.5px] leading-none font-bold tracking-tight ${group.glyphClass}`}
                    >
                      {group.glyph}
                    </span>

                    <span className="min-w-0 flex-1 truncate text-[12.5px] font-semibold">
                      {group.label}
                    </span>

                    <span className="shrink-0 rounded bg-zinc-200/70 px-1 py-0.25 font-mono text-[10px] leading-none font-medium tabular-nums text-zinc-500 group-hover:hidden dark:bg-zinc-800/90 dark:text-zinc-400">
                      {items.length}
                    </span>

                    {/* Right side status / unread / hover actions */}
                    <div className="flex shrink-0 items-center gap-0.5">
                      {groupSyncing && (
                        <Loader2
                          className="h-3.5 w-3.5 animate-spin text-blue-600 dark:text-blue-400"
                          aria-label="正在同步分组"
                        />
                      )}

                      {!groupSyncing && groupErrors.length > 0 && (
                        <span
                          title={`${groupErrors.length} 个邮箱同步异常`}
                          className="inline-flex text-red-500 group-hover:hidden dark:text-red-400"
                        >
                          <AlertCircle className="h-3.5 w-3.5" />
                        </span>
                      )}

                      {/* Hover group actions */}
                      <div className="hidden items-center gap-0.5 group-hover:flex group-focus-within:flex">
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onSyncProviderGroup(group.providers);
                          }}
                          disabled={groupSyncing || !groupHasEnabled}
                          title={`同步全部 ${group.label}`}
                          className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 disabled:opacity-40 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                        >
                          <RefreshCw className="h-3 w-3" />
                        </button>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onAddAccount(group.defaultPreset);
                          }}
                          title={`添加 ${group.label} 账号`}
                          className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                        >
                          <Plus className="h-3 w-3" />
                        </button>
                      </div>

                      {groupUnread > 0 && (
                        <span className="ml-0.5 inline-flex min-w-4.5 items-center justify-center rounded-full bg-zinc-200 px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums text-zinc-700 group-hover:hidden dark:bg-zinc-800 dark:text-zinc-200">
                          {groupUnread > 99 ? "99+" : groupUnread}
                        </span>
                      )}
                    </div>
                  </div>

                  {/* Tier 3: Indented Account Rows */}
                  {!isCollapsed && (
                    <div className="mt-0.5 ml-3.5 space-y-0.5 border-l border-zinc-200/80 pl-2.5 dark:border-zinc-800/80">
                      {items.map((account) => {
                        const isActive =
                          viewScope.kind === "account" &&
                          viewScope.accountId === account.id;
                        const liveStatus = syncStatusMap[account.id];
                        const isSyncing = liveStatus?.state === "syncing";
                        const errorMessage = getAccountError(
                          account,
                          syncStatusMap
                        );

                        return (
                          <div
                            key={account.id}
                            role="button"
                            tabIndex={0}
                            onClick={() =>
                              onSelectScope({
                                kind: "account",
                                accountId: account.id,
                              })
                            }
                            onKeyDown={(e) => {
                              if (e.key === "Enter" || e.key === " ") {
                                e.preventDefault();
                                onSelectScope({
                                  kind: "account",
                                  accountId: account.id,
                                });
                              }
                            }}
                            className={`group relative flex w-full cursor-pointer items-center gap-2 rounded-lg px-2 py-1.5 text-left transition-colors ${
                              isActive
                                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                                : "text-zinc-700 hover:bg-zinc-200/45 dark:text-zinc-300 dark:hover:bg-zinc-900"
                            } ${!account.enabled ? "opacity-60" : ""}`}
                          >
                            {/* Color dot */}
                            <span
                              className="h-2 w-2 shrink-0 rounded-full ring-2 ring-white dark:ring-zinc-950"
                              style={{ backgroundColor: account.color }}
                            />

                            {/* Name & Email */}
                            <div className="min-w-0 flex-1">
                              <div className="flex items-center gap-1">
                                <span className="truncate text-[12.5px] font-medium leading-tight">
                                  {account.label}
                                </span>
                                {group.id === "netease" && (
                                  <span className="shrink-0 rounded bg-zinc-200/75 px-1 py-0.25 font-mono text-[9px] font-medium text-zinc-500 dark:bg-zinc-800 dark:text-zinc-400">
                                    {account.provider}
                                  </span>
                                )}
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
                              <div className="mt-0.5 truncate text-[10.5px] leading-tight text-zinc-400 dark:text-zinc-500">
                                {account.email}
                              </div>
                            </div>

                            {/* Right side: live status / unread / hover actions */}
                            <div className="flex shrink-0 items-center gap-0.5">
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
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 disabled:opacity-40 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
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
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                                >
                                  <Pencil className="h-3 w-3" />
                                </button>
                              </div>

                              {/* Unread badge (hidden while hovering) */}
                              {account.unreadCount > 0 && (
                                <span className="inline-flex min-w-4.5 items-center justify-center rounded-full bg-zinc-200 px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums text-zinc-700 group-hover:hidden dark:bg-zinc-800 dark:text-zinc-200">
                                  {account.unreadCount > 99
                                    ? "99+"
                                    : account.unreadCount}
                                </span>
                              )}
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  )}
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

        {/* Sync to Phone quick entry */}
        <button
          type="button"
          onClick={() => onOpenSettings("transfer")}
          title="通过二维码或 .mdock 文件加密同步到手机端"
          className="flex w-full items-center justify-between gap-2 rounded-lg border border-zinc-200/80 bg-white px-2.5 py-1.5 text-left text-xs text-zinc-700 transition-colors hover:bg-zinc-100 hover:text-zinc-950 dark:border-zinc-800 dark:bg-zinc-900/80 dark:text-zinc-300 dark:hover:bg-zinc-800/80 dark:hover:text-zinc-100"
        >
          <span className="flex min-w-0 items-center gap-1.5">
            <Smartphone className="h-3.5 w-3.5 shrink-0 text-zinc-500 dark:text-zinc-400" />
            <span className="truncate font-medium">同步到手机</span>
          </span>
          {settings.pushRelayEnabled && (
            <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-emerald-500/12 px-1.5 py-0.5 text-[10px] font-medium text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" />
              <span>推送开</span>
            </span>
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
