import { useEffect, useState } from "react";
import {
  AlertCircle,
  BookLock,
  ChevronDown,
  ChevronRight,
  FileEdit,
  Inbox,
  KeyRound,
  Loader2,
  Mail,
  Monitor,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Paperclip,
  Pencil,
  Plus,
  RefreshCw,
  Send,
  Settings,
  Shield,
  ShieldAlert,
  Smartphone,
  Star,
  Sun,
  Trash2,
} from "lucide-react";
import { FOLDER_META, PROVIDER_GROUPS } from "../lib/format";
import type {
  AccountSummary,
  AppSettingsView,
  FolderCounts,
  FolderKind,
  ProviderGroupId,
  ProviderKind,
  QuickViewMode,
  SettingsSection,
  SyncStatusEvent,
  ThemeMode,
  ViewScope,
  WorkspaceMode,
} from "../types";

interface SidebarProps {
  width: number;
  collapsed: boolean;
  accounts: AccountSummary[];
  settings: AppSettingsView;
  workspaceMode: WorkspaceMode;
  viewScope: ViewScope;
  quickView: QuickViewMode;
  activeFolder: FolderKind;
  folderCounts: FolderCounts;
  syncStatusMap: Record<string, SyncStatusEvent>;
  isSyncingAll: boolean;
  syncingFolder: FolderKind | null;
  onToggleCollapse: () => void;
  onSelectScope: (scope: ViewScope) => void;
  onSelectQuickView: (view: QuickViewMode) => void;
  onSelectFolder: (folder: FolderKind) => void;
  onOpenVault: (accountId?: string | null) => void;
  onOpenFiles: (accountId?: string | null) => void;
  onRefreshAll: () => void;
  onSyncProviderGroup: (providers: ProviderKind[]) => void;
  onSyncAccount: (accountId: string) => void;
  onAddAccount: (preset?: ProviderKind) => void;
  onEditAccount: (account: AccountSummary) => void;
  onOpenSettings: (section?: SettingsSection) => void;
  onCycleTheme: () => void;
}

const COLLAPSED_GROUPS_KEY = "maildock:collapsed-provider-groups";
const MORE_FOLDERS_KEY = "maildock:more-folders-expanded";

const THEME_LABELS: Record<ThemeMode, string> = {
  system: "主题：跟随系统（点击切换）",
  light: "主题：浅色模式（点击切换）",
  dark: "主题：深色模式（点击切换）",
};

const MORE_FOLDER_ITEMS: {
  id: Exclude<FolderKind, "inbox">;
  label: string;
  Icon: typeof ShieldAlert;
}[] = [
  { id: "junk", label: "垃圾邮件", Icon: ShieldAlert },
  { id: "sent", label: "已发送", Icon: Send },
  { id: "drafts", label: "草稿箱", Icon: FileEdit },
  { id: "trash", label: "已删除邮件", Icon: Trash2 },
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

function readMoreFoldersExpanded(): boolean {
  try {
    return window.localStorage.getItem(MORE_FOLDERS_KEY) === "true";
  } catch {
    return false;
  }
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

function formatBadgeCount(count: number): string {
  return count > 99 ? "99+" : String(count);
}

export function Sidebar({
  width,
  collapsed,
  accounts,
  settings,
  workspaceMode,
  viewScope,
  quickView,
  activeFolder,
  folderCounts,
  syncStatusMap,
  isSyncingAll,
  syncingFolder,
  onToggleCollapse,
  onSelectScope,
  onSelectQuickView,
  onSelectFolder,
  onOpenVault,
  onOpenFiles,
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
  const [moreExpanded, setMoreExpanded] = useState<boolean>(
    readMoreFoldersExpanded
  );

  const isViewingMoreFolder =
    quickView === "folder" && activeFolder !== "inbox";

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

  useEffect(() => {
    try {
      window.localStorage.setItem(MORE_FOLDERS_KEY, String(moreExpanded));
    } catch {
      // Ignore storage write errors
    }
  }, [moreExpanded]);

  useEffect(() => {
    if (isViewingMoreFolder) {
      setMoreExpanded(true);
    }
  }, [isViewingMoreFolder]);

  const toggleGroup = (groupId: ProviderGroupId) => {
    setCollapsedGroups((prev) => ({
      ...prev,
      [groupId]: !prev[groupId],
    }));
  };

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

  const getMoreFolderBadge = (
    folder: Exclude<FolderKind, "inbox">
  ): number => {
    switch (folder) {
      case "junk":
        return folderCounts.junkUnread;
      case "sent":
        return folderCounts.sent;
      case "drafts":
        return folderCounts.drafts;
      case "trash":
        return folderCounts.trash;
    }
  };

  const isInboxActive =
    workspaceMode === "mail" &&
    quickView === "folder" &&
    activeFolder === "inbox";
  const isUnreadActive = workspaceMode === "mail" && quickView === "unread";
  const isStarredActive = workspaceMode === "mail" && quickView === "starred";
  const isVaultActive = workspaceMode === "vault";
  const isFilesActive = workspaceMode === "files";
  const totalVaultEntries = accounts.reduce(
    (sum, acc) => sum + acc.vaultEntryCount,
    0
  );

  if (collapsed) {
    return (
      <aside
        style={{ width: 56 }}
        aria-label="折叠侧边栏"
        className="flex h-full shrink-0 flex-col items-center border-r border-zinc-200/80 bg-zinc-50/95 select-none dark:border-zinc-800/80 dark:bg-zinc-950"
      >
        {/* Top: Expand Sidebar Button */}
        <div className="flex h-13 w-full shrink-0 items-center justify-center border-b border-zinc-200/70 dark:border-zinc-800/70">
          <button
            type="button"
            onClick={onToggleCollapse}
            title="展开侧栏 (Ctrl+B)"
            aria-label="展开侧栏"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-zinc-600 transition-colors hover:bg-zinc-200/70 hover:text-zinc-950 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <PanelLeftOpen className="h-4 w-4" />
          </button>
        </div>

        {/* Refresh + Quick View Icons */}
        <div className="flex w-full shrink-0 flex-col items-center gap-1.5 border-b border-zinc-200/60 py-2.5 dark:border-zinc-800/60">
          <button
            type="button"
            onClick={onRefreshAll}
            disabled={accounts.length === 0 || anyAccountSyncing}
            title="立即刷新全部邮箱 (Ctrl+R)"
            aria-label="立即刷新全部邮箱"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-200/80 bg-white text-zinc-600 shadow-2xs transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-45 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${anyAccountSyncing ? "animate-spin text-blue-600 dark:text-blue-400" : ""}`}
            />
          </button>

          <div className="my-0.5 h-px w-6 bg-zinc-200/80 dark:bg-zinc-800/80" />

          {/* Inbox */}
          <button
            type="button"
            onClick={() => onSelectFolder("inbox")}
            title={
              folderCounts.inboxUnread > 0
                ? `收件箱（${folderCounts.inboxUnread} 封未读）`
                : "收件箱"
            }
            aria-label="收件箱"
            className={`relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors ${
              isInboxActive
                ? "bg-zinc-200/90 text-zinc-950 dark:bg-zinc-800 dark:text-zinc-50"
                : "text-zinc-500 hover:bg-zinc-200/50 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            {syncingFolder === "inbox" ? (
              <Loader2 className="h-4 w-4 animate-spin text-blue-600 dark:text-blue-400" />
            ) : (
              <Inbox className="h-4 w-4" />
            )}
            {folderCounts.inboxUnread > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-zinc-900 px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-white dark:bg-zinc-100 dark:text-zinc-950">
                {folderCounts.inboxUnread > 99
                  ? "99"
                  : folderCounts.inboxUnread}
              </span>
            )}
          </button>

          {/* All Unread */}
          <button
            type="button"
            onClick={() => onSelectQuickView("unread")}
            title={
              folderCounts.allUnread > 0
                ? `所有未读（${folderCounts.allUnread} 封）`
                : "所有未读"
            }
            aria-label="所有未读"
            className={`relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors ${
              isUnreadActive
                ? "bg-blue-500/15 text-blue-700 dark:bg-blue-500/20 dark:text-blue-300"
                : "text-zinc-500 hover:bg-zinc-200/50 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <Mail className="h-4 w-4" />
            {folderCounts.allUnread > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-blue-600 px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-white dark:bg-blue-500">
                {folderCounts.allUnread > 99
                  ? "99"
                  : folderCounts.allUnread}
              </span>
            )}
          </button>

          {/* Starred */}
          <button
            type="button"
            onClick={() => onSelectQuickView("starred")}
            title={
              folderCounts.starred > 0
                ? `已加星标（${folderCounts.starred} 封）`
                : "已加星标"
            }
            aria-label="已加星标"
            className={`relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors ${
              isStarredActive
                ? "bg-amber-500/15 text-amber-600 dark:bg-amber-500/20 dark:text-amber-400"
                : "text-zinc-500 hover:bg-zinc-200/50 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <Star
              className={`h-4 w-4 ${
                isStarredActive
                  ? "fill-amber-400 text-amber-500 dark:fill-amber-400 dark:text-amber-400"
                  : ""
              }`}
            />
            {folderCounts.starred > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-amber-500 px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-white dark:bg-amber-400 dark:text-zinc-950">
                {folderCounts.starred > 99
                  ? "99"
                  : folderCounts.starred}
              </span>
            )}
          </button>

          <div className="my-0.5 h-px w-6 bg-zinc-200/80 dark:bg-zinc-800/80" />

          {/* Vault */}
          <button
            type="button"
            onClick={() => onOpenVault()}
            title={
              totalVaultEntries > 0
                ? `账密 / 记事本（${totalVaultEntries} 条加密记录）`
                : "账密 / 记事本"
            }
            aria-label="账密 / 记事本"
            className={`relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors ${
              isVaultActive
                ? "bg-zinc-200/90 text-zinc-950 dark:bg-zinc-800 dark:text-zinc-50"
                : "text-zinc-500 hover:bg-zinc-200/50 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <BookLock className="h-4 w-4" />
            {totalVaultEntries > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-zinc-700 px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-white dark:bg-zinc-200 dark:text-zinc-950">
                {totalVaultEntries > 99 ? "99" : totalVaultEntries}
              </span>
            )}
          </button>

          {/* Files / Attachments Hub */}
          <button
            type="button"
            onClick={() => onOpenFiles()}
            title="文件 / 附件"
            aria-label="文件 / 附件"
            className={`relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors ${
              isFilesActive
                ? "bg-zinc-200/90 text-zinc-950 dark:bg-zinc-800 dark:text-zinc-50"
                : "text-zinc-500 hover:bg-zinc-200/50 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <Paperclip className="h-4 w-4" />
          </button>
        </div>

        {/* Account Color Dots Rail */}
        <div className="flex min-h-0 w-full flex-1 flex-col items-center gap-1.5 overflow-y-auto py-2.5">
          {accounts.map((account) => {
            const isSelectedAccount =
              viewScope.kind === "account" &&
              viewScope.accountId === account.id;
            const isInSelectedProvider =
              viewScope.kind === "provider" &&
              viewScope.providers.includes(account.provider);
            const isHighlighted = isSelectedAccount || isInSelectedProvider;
            const isSyncing = syncStatusMap[account.id]?.state === "syncing";
            const errorMessage = getAccountError(account, syncStatusMap);
            const tooltipParts = [
              `${account.label} (${account.email})`,
              account.unreadCount > 0 ? `${account.unreadCount} 封未读` : null,
              errorMessage ? "同步异常" : null,
              isSelectedAccount ? "点击返回全部邮箱" : null,
            ].filter(Boolean);

            return (
              <button
                key={account.id}
                type="button"
                onClick={() => {
                  if (isSelectedAccount) {
                    onSelectScope({ kind: "all" });
                  } else {
                    onSelectScope({
                      kind: "account",
                      accountId: account.id,
                    });
                  }
                }}
                title={tooltipParts.join(" · ")}
                aria-label={account.label}
                className={`relative inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg transition-colors ${
                  isHighlighted
                    ? "bg-zinc-200/90 ring-1 ring-zinc-400/70 dark:bg-zinc-800 dark:ring-zinc-600"
                    : "hover:bg-zinc-200/55 dark:hover:bg-zinc-900"
                } ${!account.enabled ? "opacity-50" : ""}`}
              >
                <span
                  className={`h-3 w-3 rounded-full ring-2 ring-white dark:ring-zinc-950 ${
                    isSyncing ? "animate-pulse" : ""
                  }`}
                  style={{ backgroundColor: account.color }}
                />
                {errorMessage ? (
                  <span className="absolute top-1 right-1 h-1.5 w-1.5 rounded-full bg-red-500" />
                ) : account.unreadCount > 0 ? (
                  <span className="absolute top-1 right-1 h-1.5 w-1.5 rounded-full bg-blue-600 dark:bg-blue-400" />
                ) : null}
              </button>
            );
          })}

          <button
            type="button"
            onClick={() => onAddAccount()}
            title="添加邮箱"
            aria-label="添加邮箱"
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-dashed border-zinc-300 text-zinc-500 transition-colors hover:border-zinc-400 hover:bg-zinc-200/60 hover:text-zinc-900 dark:border-zinc-700 dark:text-zinc-400 dark:hover:border-zinc-600 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        {/* Bottom Rail Controls: Proxy Dot, Sync to Phone, Theme, Settings */}
        <div className="flex w-full shrink-0 flex-col items-center gap-1.5 border-t border-zinc-200/80 py-2.5 dark:border-zinc-800/80">
          <button
            type="button"
            onClick={() => onOpenSettings("proxy")}
            title={
              settings.proxyEnabled
                ? `代理已开启 (${settings.proxyHost}:${settings.proxyPort}) · 点击配置`
                : "直连模式 · 点击配置网络代理"
            }
            aria-label="网络代理状态"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-200/80 bg-white transition-colors hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:hover:bg-zinc-800"
          >
            <span
              className={`h-2 w-2 rounded-full ${
                settings.proxyEnabled
                  ? "bg-emerald-500 shadow-[0_0_0_3px_rgba(16,185,129,0.2)]"
                  : "bg-zinc-400 dark:bg-zinc-600"
              }`}
            />
          </button>

          <button
            type="button"
            onClick={() => onOpenSettings("transfer")}
            title={
              settings.pushRelayEnabled
                ? "同步到手机 · 推送已开启"
                : "通过二维码或 .mdock 文件加密同步到手机端"
            }
            aria-label="同步到手机"
            className="relative inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-200/80 bg-white text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Smartphone className="h-3.5 w-3.5" />
            {settings.pushRelayEnabled && (
              <span className="absolute top-1 right-1 h-1.5 w-1.5 rounded-full bg-emerald-500" />
            )}
          </button>

          <button
            type="button"
            onClick={onCycleTheme}
            title={THEME_LABELS[settings.theme]}
            aria-label="切换主题"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-200/80 bg-white text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <ThemeIcon className="h-3.5 w-3.5" />
          </button>

          <button
            type="button"
            onClick={() => onOpenSettings("sync")}
            title="设置"
            aria-label="设置"
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-zinc-200/80 bg-white text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <Settings className="h-3.5 w-3.5" />
          </button>
        </div>
      </aside>
    );
  }

  return (
    <aside
      style={{ width }}
      className="flex h-full shrink-0 flex-col border-r border-zinc-200/80 bg-zinc-50/90 select-none dark:border-zinc-800/80 dark:bg-zinc-950"
    >
      {/* Top Brand Header */}
      <div className="flex h-13 shrink-0 items-center justify-between gap-2 border-b border-zinc-200/70 px-3 dark:border-zinc-800/70">
        <div className="flex min-w-0 items-center gap-2">
          <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-zinc-900 text-white shadow-xs dark:bg-zinc-100 dark:text-zinc-950">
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
          <span className="truncate text-[14px] font-semibold tracking-tight text-zinc-900 dark:text-zinc-100">
            MailDock
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-1">
          <button
            type="button"
            onClick={onRefreshAll}
            disabled={accounts.length === 0 || anyAccountSyncing}
            title="立即刷新全部邮箱 (Ctrl+R)"
            className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-200/80 bg-white px-2 text-xs font-medium text-zinc-600 shadow-2xs transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-45 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${anyAccountSyncing ? "animate-spin text-blue-600 dark:text-blue-400" : ""}`}
            />
            <span>刷新</span>
          </button>

          <button
            type="button"
            onClick={onToggleCollapse}
            title="折叠侧栏 (Ctrl+B)"
            aria-label="折叠侧栏"
            className="inline-flex h-7 w-7 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-200/70 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <PanelLeftClose className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      {/* Tier 1: Quick Views + Collapsible More Folders */}
      <div className="border-b border-zinc-200/60 px-2.5 pt-2.5 pb-2 dark:border-zinc-800/60">
        <div className="mb-1.5 flex items-center justify-between px-1.5">
          <span className="text-[11px] font-semibold tracking-wider text-zinc-400 uppercase dark:text-zinc-500">
            快捷视图
          </span>
        </div>

        <nav aria-label="快捷视图" className="space-y-0.5">
          {/* Inbox */}
          <button
            type="button"
            onClick={() => onSelectFolder("inbox")}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] font-medium transition-colors ${
              isInboxActive
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              {syncingFolder === "inbox" ? (
                <Loader2 className="h-4 w-4 shrink-0 animate-spin text-blue-600 dark:text-blue-400" />
              ) : (
                <Inbox className="h-4 w-4 shrink-0" />
              )}
              <span className="truncate">收件箱</span>
            </span>
            {folderCounts.inboxUnread > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums ${
                  isInboxActive
                    ? "bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-950"
                    : "bg-zinc-200/90 text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300"
                }`}
              >
                {formatBadgeCount(folderCounts.inboxUnread)}
              </span>
            )}
          </button>

          {/* All Unread */}
          <button
            type="button"
            onClick={() => onSelectQuickView("unread")}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] font-medium transition-colors ${
              isUnreadActive
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <Mail
                className={`h-4 w-4 shrink-0 ${
                  isUnreadActive ? "text-blue-600 dark:text-blue-400" : ""
                }`}
              />
              <span className="truncate">所有未读</span>
            </span>
            {folderCounts.allUnread > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-semibold tabular-nums ${
                  isUnreadActive
                    ? "bg-blue-600 text-white dark:bg-blue-500 dark:text-white"
                    : "bg-blue-500/12 text-blue-700 dark:bg-blue-500/20 dark:text-blue-300"
                }`}
              >
                {formatBadgeCount(folderCounts.allUnread)}
              </span>
            )}
          </button>

          {/* Starred */}
          <button
            type="button"
            onClick={() => onSelectQuickView("starred")}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] font-medium transition-colors ${
              isStarredActive
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <Star
                className={`h-4 w-4 shrink-0 ${
                  isStarredActive
                    ? "fill-amber-400 text-amber-500 dark:fill-amber-400 dark:text-amber-400"
                    : ""
                }`}
              />
              <span className="truncate">已加星标</span>
            </span>
            {folderCounts.starred > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums ${
                  isStarredActive
                    ? "bg-amber-500/20 text-amber-800 dark:bg-amber-500/25 dark:text-amber-300"
                    : "bg-zinc-200/90 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300"
                }`}
              >
                {formatBadgeCount(folderCounts.starred)}
              </span>
            )}
          </button>
        </nav>

        {/* Collapsible More Folders (Gmail style, default collapsed) */}
        <div className="mt-1">
          <button
            type="button"
            onClick={() => setMoreExpanded((prev) => !prev)}
            aria-expanded={moreExpanded}
            className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12px] font-medium text-zinc-500 transition-colors hover:bg-zinc-200/45 hover:text-zinc-800 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-200"
          >
            <span className="flex items-center gap-2">
              {moreExpanded ? (
                <ChevronDown className="h-3.5 w-3.5 shrink-0" />
              ) : (
                <ChevronRight className="h-3.5 w-3.5 shrink-0" />
              )}
              <span>{moreExpanded ? "收起" : "更多"}</span>
            </span>

            {!moreExpanded && isViewingMoreFolder && (
              <span className="rounded-full bg-zinc-200/90 px-1.5 py-0.5 text-[10px] font-medium text-zinc-700 dark:bg-zinc-800 dark:text-zinc-200">
                {FOLDER_META[activeFolder].shortLabel}
              </span>
            )}
          </button>

          {moreExpanded && (
            <div className="mt-0.5 space-y-0.5 pl-2">
              {MORE_FOLDER_ITEMS.map(({ id, label, Icon }) => {
                const isActive =
                  workspaceMode === "mail" &&
                  quickView === "folder" &&
                  activeFolder === id;
                const badge = getMoreFolderBadge(id);
                const isSyncingThis = syncingFolder === id;
                const isJunkUnread = id === "junk" && badge > 0;

                return (
                  <button
                    key={id}
                    type="button"
                    onClick={() => onSelectFolder(id)}
                    className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12.5px] font-medium transition-colors ${
                      isActive
                        ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                        : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
                    }`}
                  >
                    <span className="flex min-w-0 items-center gap-2">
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
                        className={`ml-2 shrink-0 rounded-full px-1.5 py-0.5 font-mono text-[10px] leading-none tabular-nums ${
                          isJunkUnread
                            ? "bg-amber-500/15 font-semibold text-amber-700 dark:bg-amber-500/20 dark:text-amber-300"
                            : isActive
                              ? "bg-zinc-900/12 font-semibold text-zinc-800 dark:bg-zinc-100/15 dark:text-zinc-100"
                              : "bg-zinc-200/80 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-400"
                        }`}
                      >
                        {formatBadgeCount(badge)}
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {/* Dedicated Local Hubs: Vault & Files/Attachments */}
        <div className="mt-2 space-y-0.5 border-t border-zinc-200/60 pt-2 dark:border-zinc-800/60">
          <button
            type="button"
            onClick={() => onOpenVault()}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] font-medium transition-colors ${
              isVaultActive
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <BookLock className="h-4 w-4 shrink-0" />
              <span className="truncate">账密 / 记事本</span>
            </span>
            {totalVaultEntries > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums ${
                  isVaultActive
                    ? "bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-950"
                    : "bg-zinc-200/90 text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300"
                }`}
              >
                {formatBadgeCount(totalVaultEntries)}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => onOpenFiles()}
            className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] font-medium transition-colors ${
              isFilesActive
                ? "bg-zinc-200/85 text-zinc-950 dark:bg-zinc-800/90 dark:text-zinc-50"
                : "text-zinc-600 hover:bg-zinc-200/45 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <Paperclip className="h-4 w-4 shrink-0" />
              <span className="truncate">文件 / 附件</span>
            </span>
          </button>
        </div>
      </div>

      {/* Tier 2 & Tier 3: Collapsible Layered Provider Tree */}
      <div className="flex min-h-0 flex-1 flex-col px-2.5 pt-2.5">
        <div className="mb-1.5 flex items-center justify-between gap-1 px-1.5">
          <div className="flex min-w-0 items-center gap-1.5">
            <span className="truncate text-[11px] font-semibold tracking-wider text-zinc-400 uppercase dark:text-zinc-500">
              邮箱列表
            </span>
            <span className="shrink-0 rounded bg-zinc-200/70 px-1.5 py-0.25 font-mono text-[10px] font-medium tabular-nums text-zinc-500 dark:bg-zinc-800/80 dark:text-zinc-400">
              {accounts.length}
            </span>
          </div>

          <div className="flex shrink-0 items-center gap-1">
            {viewScope.kind !== "all" && (
              <button
                type="button"
                onClick={() => onSelectScope({ kind: "all" })}
                title="清除账号筛选，查看全部邮箱"
                className="inline-flex h-5.5 items-center rounded-full border border-blue-200/85 bg-blue-50/90 px-2 text-[10.5px] font-medium text-blue-700 transition-colors hover:bg-blue-100 dark:border-blue-500/30 dark:bg-blue-500/15 dark:text-blue-300 dark:hover:bg-blue-500/25"
              >
                全部邮箱
              </button>
            )}
            <button
              type="button"
              onClick={() => onAddAccount()}
              title="添加邮箱"
              className="inline-flex h-6 w-6 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-200/70 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
            >
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>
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
                          {formatBadgeCount(groupUnread)}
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
                                    onOpenVault(account.id);
                                  }}
                                  title="打开此邮箱的账密 / 记事本"
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-zinc-500 transition-colors hover:bg-zinc-300/60 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-700/70 dark:hover:text-zinc-100"
                                >
                                  <BookLock className="h-3 w-3" />
                                </button>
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

                              {/* Per-account Vault badge & Unread badge (hidden while hovering) */}
                              {account.vaultEntryCount > 0 && (
                                <button
                                  type="button"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    onOpenVault(account.id);
                                  }}
                                  title={`查看此邮箱的 ${account.vaultEntryCount} 条加密账密 / 记事`}
                                  className="inline-flex items-center gap-0.5 rounded-full bg-blue-500/10 px-1.5 py-0.5 font-mono text-[9.5px] leading-none font-medium tabular-nums text-blue-700 transition-colors hover:bg-blue-500/20 group-hover:hidden dark:bg-blue-500/15 dark:text-blue-300"
                                >
                                  <KeyRound className="h-2.5 w-2.5" />
                                  <span>{formatBadgeCount(account.vaultEntryCount)}</span>
                                </button>
                              )}
                              {account.unreadCount > 0 && (
                                <span className="inline-flex min-w-4.5 items-center justify-center rounded-full bg-zinc-200 px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-medium tabular-nums text-zinc-700 group-hover:hidden dark:bg-zinc-800 dark:text-zinc-200">
                                  {formatBadgeCount(account.unreadCount)}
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
