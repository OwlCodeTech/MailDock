import { useEffect, useRef, useState } from "react";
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
  Palette,
  PanelLeftClose,
  PanelLeftOpen,
  Paperclip,
  Pencil,
  Plus,
  RefreshCw,
  Send,
  Settings,
  ShieldAlert,
  Smartphone,
  SquarePen,
  Star,
  Sun,
  Trash2,
} from "lucide-react";
import { FOLDER_META, PROVIDER_GROUPS } from "../lib/format";
import { getAccentDisplayLabel } from "../lib/theme";
import { ThemePalettePicker } from "./ThemePalettePicker";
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
  isDarkTheme: boolean;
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
  onCompose: () => void;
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
  onPreviewAccent: (accent: string) => void;
  onChangeAccent: (accent: string) => void;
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
  isDarkTheme,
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
  onCompose,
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
  onPreviewAccent,
  onChangeAccent,
}: SidebarProps) {
  const [collapsedGroups, setCollapsedGroups] =
    useState<Record<string, boolean>>(readCollapsedGroups);
  const [moreExpanded, setMoreExpanded] = useState<boolean>(
    readMoreFoldersExpanded
  );
  const [paletteOpen, setPaletteOpen] = useState(false);
  const paletteRef = useRef<HTMLDivElement>(null);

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

  // Dismiss floating theme palette popover on outside click or Escape
  useEffect(() => {
    if (!paletteOpen) return;
    const handlePointerDown = (e: MouseEvent) => {
      if (
        paletteRef.current &&
        !paletteRef.current.contains(e.target as Node)
      ) {
        setPaletteOpen(false);
      }
    };
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        setPaletteOpen(false);
      }
    };
    window.addEventListener("mousedown", handlePointerDown);
    window.addEventListener("keydown", handleKeyDown);
    return () => {
      window.removeEventListener("mousedown", handlePointerDown);
      window.removeEventListener("keydown", handleKeyDown);
    };
  }, [paletteOpen]);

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
        className="flex h-full shrink-0 flex-col items-center border-r border-[var(--border-hairline)] bg-[var(--surface-rail)] select-none"
      >
        {/* Top: Expand Sidebar Button */}
        <div className="flex h-12 w-full shrink-0 items-center justify-center border-b border-[var(--border-hairline)]">
          <button
            type="button"
            onClick={onToggleCollapse}
            title="展开侧栏 (Ctrl+B)"
            aria-label="展开侧栏"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <PanelLeftOpen className="h-4 w-4" />
          </button>
        </div>

        {/* Compose + Refresh + Quick View Icons */}
        <div className="flex w-full shrink-0 flex-col items-center gap-1 border-b border-[var(--border-hairline)] py-2.5">
          <button
            type="button"
            onClick={onCompose}
            title="写邮件 (Ctrl+N)"
            aria-label="写邮件"
            className="btn-accent inline-flex h-8 w-8 items-center justify-center rounded-lg shadow-2xs"
          >
            <SquarePen className="h-3.5 w-3.5" />
          </button>

          <button
            type="button"
            onClick={onRefreshAll}
            disabled={accounts.length === 0 || anyAccountSyncing}
            title="立即刷新全部邮箱"
            aria-label="立即刷新全部邮箱"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:cursor-not-allowed disabled:opacity-40"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${
                anyAccountSyncing
                  ? "animate-spin text-[var(--accent-soft-fg)]"
                  : ""
              }`}
            />
          </button>

          <div className="my-1 h-px w-5 bg-[var(--border-hairline)]" />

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
            className={`focus-accent relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
              isInboxActive
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {syncingFolder === "inbox" ? (
              <Loader2 className="h-4 w-4 animate-spin text-[var(--accent-soft-fg)]" />
            ) : (
              <Inbox className="h-4 w-4" />
            )}
            {folderCounts.inboxUnread > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-[var(--accent)] px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-[var(--accent-fg)]">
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
            className={`focus-accent relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
              isUnreadActive
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            <Mail className="h-4 w-4" />
            {folderCounts.allUnread > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-[var(--accent)] px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-[var(--accent-fg)]">
                {folderCounts.allUnread > 99 ? "99" : folderCounts.allUnread}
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
            className={`focus-accent relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
              isStarredActive
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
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
                {folderCounts.starred > 99 ? "99" : folderCounts.starred}
              </span>
            )}
          </button>

          <div className="my-1 h-px w-5 bg-[var(--border-hairline)]" />

          {/* Vault */}
          <button
            type="button"
            onClick={() => onOpenVault()}
            title={
              totalVaultEntries > 0
                ? `账密 / 记事本（${totalVaultEntries} 条记录）`
                : "账密 / 记事本"
            }
            aria-label="账密 / 记事本"
            className={`focus-accent relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
              isVaultActive
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            <BookLock className="h-4 w-4" />
            {totalVaultEntries > 0 && (
              <span className="absolute top-0.5 right-0.5 inline-flex h-3.5 min-w-3.5 items-center justify-center rounded-full bg-[var(--surface-subtle-hover)] px-1 font-mono text-[8.5px] leading-none font-semibold tabular-nums text-[var(--text-primary)]">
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
            className={`focus-accent relative inline-flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
              isFilesActive
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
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
                className={`focus-accent relative inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg transition-colors duration-150 ${
                  isHighlighted
                    ? "bg-[var(--accent-soft)] ring-1 ring-[var(--accent-border)]"
                    : "hover:bg-[var(--surface-hover)]"
                } ${!account.enabled ? "opacity-50" : ""}`}
              >
                <span
                  className={`h-2.5 w-2.5 rounded-full ring-2 ring-[var(--surface-rail)] ${
                    isSyncing ? "animate-pulse" : ""
                  }`}
                  style={{ backgroundColor: account.color }}
                />
                {errorMessage ? (
                  <span className="absolute top-1 right-1 h-1.5 w-1.5 rounded-full bg-red-500" />
                ) : account.unreadCount > 0 ? (
                  <span className="absolute top-1 right-1 h-1.5 w-1.5 rounded-full bg-[var(--accent)]" />
                ) : null}
              </button>
            );
          })}

          <button
            type="button"
            onClick={() => onAddAccount()}
            title="添加邮箱"
            aria-label="添加邮箱"
            className="focus-accent inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-dashed border-[var(--border-subtle)] text-[var(--text-muted)] transition-colors duration-150 hover:border-[var(--border-strong)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        {/* Bottom Rail Controls: Proxy Dot, Sync to Phone, Theme, Accent Palette, Settings */}
        <div
          ref={paletteRef}
          className="relative flex w-full shrink-0 flex-col items-center gap-1 border-t border-[var(--border-hairline)] py-2.5"
        >
          {paletteOpen && (
            <div className="absolute bottom-2 left-full z-40 ml-2 w-[264px] rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] p-3.5 shadow-xl">
              <ThemePalettePicker
                value={settings.accentColor}
                isDark={isDarkTheme}
                variant="popover"
                onPreview={onPreviewAccent}
                onChange={onChangeAccent}
              />
            </div>
          )}

          <button
            type="button"
            onClick={() => onOpenSettings("proxy")}
            title={
              settings.proxyEnabled
                ? `代理已开启 (${settings.proxyHost}:${settings.proxyPort}) · 点击配置`
                : "直连模式 · 点击配置网络代理"
            }
            aria-label="网络代理状态"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 hover:bg-[var(--surface-hover)]"
          >
            <span
              className={`h-2 w-2 rounded-full ${
                settings.proxyEnabled
                  ? "bg-emerald-500 ring-2 ring-emerald-500/20"
                  : "bg-[var(--text-faint)]"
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
            className="focus-accent relative inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <Smartphone className="h-3.5 w-3.5" />
            {settings.pushRelayEnabled && (
              <span className="absolute top-1.5 right-1.5 h-1.5 w-1.5 rounded-full bg-emerald-500" />
            )}
          </button>

          <button
            type="button"
            onClick={onCycleTheme}
            title={THEME_LABELS[settings.theme]}
            aria-label="切换明暗主题"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <ThemeIcon className="h-3.5 w-3.5" />
          </button>

          <button
            type="button"
            onClick={() => setPaletteOpen((prev) => !prev)}
            title={`主题色：${getAccentDisplayLabel(settings.accentColor)}`}
            aria-label="选择主题色"
            aria-expanded={paletteOpen}
            className={`focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 ${
              paletteOpen
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            <span
              className="h-3.5 w-3.5 rounded-full ring-1 ring-black/15 dark:ring-white/20"
              style={{ backgroundColor: "var(--accent)" }}
            />
          </button>

          <button
            type="button"
            onClick={() => onOpenSettings("sync")}
            title="设置"
            aria-label="设置"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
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
      className="flex h-full shrink-0 flex-col border-r border-[var(--border-hairline)] bg-[var(--surface-rail)] select-none"
    >
      {/* Top Brand Header */}
      <div className="flex h-12 shrink-0 items-center justify-between gap-2 border-b border-[var(--border-hairline)] px-3">
        <div className="flex min-w-0 items-center gap-2">
          <div className="flex h-6.5 w-6.5 shrink-0 items-center justify-center rounded-lg bg-[var(--accent)] text-[var(--accent-fg)] transition-colors duration-150">
            <svg
              viewBox="0 0 24 24"
              fill="none"
              className="h-3.5 w-3.5"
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
          <span className="truncate text-[13.5px] font-semibold tracking-tight text-[var(--text-primary)]">
            MailDock
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-0.5">
          <button
            type="button"
            onClick={onRefreshAll}
            disabled={accounts.length === 0 || anyAccountSyncing}
            title="立即刷新全部邮箱"
            className="focus-accent inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:cursor-not-allowed disabled:opacity-40"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${
                anyAccountSyncing
                  ? "animate-spin text-[var(--accent-soft-fg)]"
                  : ""
              }`}
            />
            <span>刷新</span>
          </button>

          <button
            type="button"
            onClick={onToggleCollapse}
            title="折叠侧栏 (Ctrl+B)"
            aria-label="折叠侧栏"
            className="focus-accent inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <PanelLeftClose className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>

      {/* Primary Compose Action */}
      <div className="shrink-0 px-2.5 pt-2.5 pb-1">
        <button
          type="button"
          onClick={onCompose}
          title="写邮件 (Ctrl+N)"
          className="btn-accent flex h-9 w-full items-center justify-between rounded-xl px-3 text-[13px] font-medium shadow-2xs"
        >
          <span className="inline-flex items-center gap-2">
            <SquarePen className="h-3.5 w-3.5 shrink-0" />
            <span>写邮件</span>
          </span>
          <kbd className="rounded bg-white/15 px-1.5 py-0.5 font-mono text-[10px] font-normal opacity-85 dark:bg-black/15">
            Ctrl+N
          </kbd>
        </button>
      </div>

      {/* Tier 1: Quick Views + Collapsible More Folders */}
      <div className="border-b border-[var(--border-subtle)]/75 px-2 pt-1.5 pb-2.5">
        <nav aria-label="快捷视图" className="space-y-0.5">
          {/* Inbox */}
          <button
            type="button"
            onClick={() => onSelectFolder("inbox")}
            className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] transition-colors duration-150 ${
              isInboxActive
                ? "bg-[var(--accent-soft)] font-semibold text-[var(--text-primary)]"
                : "font-medium text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isInboxActive && (
              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2.5">
              {syncingFolder === "inbox" ? (
                <Loader2 className="h-4 w-4 shrink-0 animate-spin text-[var(--accent-soft-fg)]" />
              ) : (
                <Inbox
                  className={`h-4 w-4 shrink-0 ${
                    isInboxActive
                      ? "text-[var(--accent-soft-fg)]"
                      : "opacity-80"
                  }`}
                />
              )}
              <span className="truncate">收件箱</span>
            </span>
            {folderCounts.inboxUnread > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-semibold tabular-nums ${
                  isInboxActive
                    ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                    : "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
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
            className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] transition-colors duration-150 ${
              isUnreadActive
                ? "bg-[var(--accent-soft)] font-semibold text-[var(--text-primary)]"
                : "font-medium text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isUnreadActive && (
              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2.5">
              <Mail
                className={`h-4 w-4 shrink-0 ${
                  isUnreadActive
                    ? "text-[var(--accent-soft-fg)]"
                    : "opacity-80"
                }`}
              />
              <span className="truncate">所有未读</span>
            </span>
            {folderCounts.allUnread > 0 && (
              <span
                className={`ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none font-semibold tabular-nums ${
                  isUnreadActive
                    ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                    : "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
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
            className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[13px] transition-colors duration-150 ${
              isStarredActive
                ? "bg-[var(--accent-soft)] font-semibold text-[var(--text-primary)]"
                : "font-medium text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isStarredActive && (
              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2.5">
              <Star
                className={`h-4 w-4 shrink-0 ${
                  isStarredActive
                    ? "fill-amber-400 text-amber-500 dark:fill-amber-400 dark:text-amber-400"
                    : "opacity-80"
                }`}
              />
              <span className="truncate">已加星标</span>
            </span>
            {folderCounts.starred > 0 && (
              <span className="ml-2 inline-flex min-w-5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none tabular-nums text-[var(--text-muted)]">
                {formatBadgeCount(folderCounts.starred)}
              </span>
            )}
          </button>
        </nav>

        {/* Collapsible More Folders */}
        <div className="mt-0.5">
          <button
            type="button"
            onClick={() => setMoreExpanded((prev) => !prev)}
            aria-expanded={moreExpanded}
            className="focus-accent flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12px] font-normal text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-secondary)]"
          >
            <span className="flex items-center gap-2">
              {moreExpanded ? (
                <ChevronDown className="h-3.5 w-3.5 shrink-0" />
              ) : (
                <ChevronRight className="h-3.5 w-3.5 shrink-0" />
              )}
              <span>{moreExpanded ? "收起" : "更多文件夹"}</span>
            </span>

            {!moreExpanded && isViewingMoreFolder && (
              <span className="rounded-md bg-[var(--accent-soft)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--accent-soft-fg)]">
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
                    className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12.5px] transition-colors duration-150 ${
                      isActive
                        ? "bg-[var(--accent-soft)] font-medium text-[var(--text-primary)]"
                        : "font-normal text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
                    }`}
                  >
                    {isActive && (
                      <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
                    )}
                    <span className="flex min-w-0 items-center gap-2">
                      {isSyncingThis ? (
                        <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--accent-soft-fg)]" />
                      ) : (
                        <Icon className="h-3.5 w-3.5 shrink-0 opacity-75" />
                      )}
                      <span className="truncate">{label}</span>
                    </span>

                    {badge > 0 && (
                      <span
                        className={`ml-2 shrink-0 rounded-full px-1.5 py-0.5 font-mono text-[10px] leading-none tabular-nums ${
                          isJunkUnread
                            ? "bg-amber-500/15 font-medium text-amber-700 dark:text-amber-300"
                            : "text-[var(--text-muted)]"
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
        <div className="mt-2 space-y-0.5 border-t border-[var(--border-hairline)] pt-2">
          <button
            type="button"
            onClick={() => onOpenVault()}
            className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12.5px] transition-colors duration-150 ${
              isVaultActive
                ? "bg-[var(--accent-soft)] font-semibold text-[var(--text-primary)]"
                : "font-normal text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isVaultActive && (
              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2.5">
              <BookLock className="h-4 w-4 shrink-0 opacity-80" />
              <span className="truncate">账密 / 记事本</span>
            </span>
            {totalVaultEntries > 0 && (
              <span className="ml-2 font-mono text-[10.5px] leading-none tabular-nums text-[var(--text-muted)]">
                {formatBadgeCount(totalVaultEntries)}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => onOpenFiles()}
            className={`focus-accent relative flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[12.5px] transition-colors duration-150 ${
              isFilesActive
                ? "bg-[var(--accent-soft)] font-semibold text-[var(--text-primary)]"
                : "font-normal text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isFilesActive && (
              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2.5">
              <Paperclip className="h-4 w-4 shrink-0 opacity-80" />
              <span className="truncate">文件 / 附件</span>
            </span>
          </button>
        </div>
      </div>

      {/* Tier 2 & Tier 3: Collapsible Layered Provider Tree */}
      <div className="flex min-h-0 flex-1 flex-col px-2 pt-3">
        <div className="mb-2 flex items-center justify-between gap-1 px-2">
          <div className="flex min-w-0 items-center gap-1.5">
            <span className="truncate text-[11.5px] font-semibold tracking-wide text-[var(--text-secondary)]">
              邮箱
            </span>
            <span className="rounded bg-[var(--surface-subtle)] px-1.5 py-0.5 font-mono text-[10px] leading-none font-medium tabular-nums text-[var(--text-muted)]">
              {accounts.length}
            </span>
          </div>

          <div className="flex shrink-0 items-center gap-1">
            {viewScope.kind !== "all" && (
              <button
                type="button"
                onClick={() => onSelectScope({ kind: "all" })}
                title="清除账号筛选，查看全部邮箱"
                className="inline-flex h-5.5 items-center rounded-md bg-[var(--accent-soft)] px-1.5 text-[10.5px] font-medium text-[var(--accent-soft-fg)] transition-colors duration-150 hover:bg-[var(--accent-soft-hover)]"
              >
                全部
              </button>
            )}
            <button
              type="button"
              onClick={() => onAddAccount()}
              title="添加邮箱"
              aria-label="添加邮箱"
              className="focus-accent inline-flex h-6 w-6 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            >
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>

        <div className="min-h-0 flex-1 space-y-1 overflow-y-auto pr-0.5 pb-2">
          {accounts.length === 0 ? (
            <button
              type="button"
              onClick={() => onAddAccount()}
              className="mt-1 flex w-full flex-col items-center justify-center rounded-xl border border-dashed border-[var(--border-subtle)] px-3 py-5 text-center transition-colors duration-150 hover:border-[var(--accent-border)] hover:bg-[var(--surface-hover)]"
            >
              <div className="flex h-8 w-8 items-center justify-center rounded-full bg-[var(--surface-subtle)] text-[var(--text-secondary)]">
                <Plus className="h-4 w-4" />
              </div>
              <span className="mt-2 text-xs font-medium text-[var(--text-primary)]">
                添加第一个邮箱
              </span>
              <span className="mt-0.5 text-[11px] text-[var(--text-muted)]">
                Gmail · QQ · 163 · Outlook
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
                    className={`group relative flex w-full cursor-pointer items-center gap-1.5 rounded-lg px-1.5 py-1.5 text-left transition-colors duration-150 ${
                      isGroupActive
                        ? "bg-[var(--accent-soft)] text-[var(--text-primary)]"
                        : "text-[var(--text-primary)] hover:bg-[var(--surface-hover)]"
                    }`}
                  >
                    {isGroupActive && (
                      <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
                    )}
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        toggleGroup(group.id);
                      }}
                      title={isCollapsed ? "展开分组" : "折叠分组"}
                      className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded text-[var(--text-faint)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                    >
                      {isCollapsed ? (
                        <ChevronRight className="h-3.5 w-3.5" />
                      ) : (
                        <ChevronDown className="h-3.5 w-3.5" />
                      )}
                    </button>

                    <span
                      className={`inline-flex h-5 min-w-5 shrink-0 items-center justify-center rounded-md px-1 font-mono text-[9.5px] leading-none font-bold tracking-tight ring-1 ring-inset ring-black/[0.06] dark:ring-white/[0.08] ${group.glyphClass}`}
                    >
                      {group.glyph}
                    </span>

                    <span className="min-w-0 flex-1 truncate text-[13px] font-semibold tracking-[-0.01em] text-[var(--text-primary)]">
                      {group.label}
                    </span>

                    <span className="shrink-0 font-mono text-[10px] tabular-nums text-[var(--text-faint)] group-hover:hidden">
                      {items.length}
                    </span>

                    {/* Right side status / unread / hover actions */}
                    <div className="flex shrink-0 items-center gap-0.5">
                      {groupSyncing && (
                        <Loader2
                          className="h-3.5 w-3.5 animate-spin text-[var(--accent-soft-fg)]"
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
                          className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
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
                          className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                        >
                          <Plus className="h-3 w-3" />
                        </button>
                      </div>

                      {groupUnread > 0 && (
                        <span
                          className={`ml-0.5 inline-flex min-w-4.5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10px] leading-none font-semibold tabular-nums group-hover:hidden ${
                            isGroupActive
                              ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                              : "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                          }`}
                        >
                          {formatBadgeCount(groupUnread)}
                        </span>
                      )}
                    </div>
                  </div>

                  {/* Tier 3: Indented Account Rows */}
                  {!isCollapsed && (
                    <div className="mt-0.5 ml-3.5 space-y-0.5 border-l border-[var(--border-hairline)] pl-2">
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
                            className={`group relative flex w-full cursor-pointer items-center gap-2 rounded-lg px-2 py-1.5 text-left transition-colors duration-150 ${
                              isActive
                                ? "bg-[var(--accent-soft)] text-[var(--text-primary)]"
                                : "text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
                            } ${!account.enabled ? "opacity-55" : ""}`}
                          >
                            {isActive && (
                              <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
                            )}
                            {/* Account Color Dot */}
                            <span
                              className="h-2 w-2 shrink-0 rounded-full"
                              style={{ backgroundColor: account.color }}
                            />

                            {/* Name & Email */}
                            <div className="min-w-0 flex-1">
                              <div className="flex items-center gap-1.5">
                                <span
                                  className={`truncate text-[12.5px] leading-tight text-[var(--text-primary)] ${
                                    isActive || account.unreadCount > 0
                                      ? "font-semibold"
                                      : "font-medium"
                                  }`}
                                >
                                  {account.label}
                                </span>
                                {group.id === "netease" && (
                                  <span className="shrink-0 font-mono text-[9.5px] text-[var(--text-faint)]">
                                    {account.provider}
                                  </span>
                                )}
                                {account.useProxy && (
                                  <span className="shrink-0 text-[9.5px] text-[var(--text-muted)]">
                                    代理
                                  </span>
                                )}
                                {!account.enabled && (
                                  <span className="shrink-0 text-[9.5px] text-[var(--text-faint)]">
                                    暂停
                                  </span>
                                )}
                              </div>
                              <div className="mt-0.5 truncate text-[10.5px] leading-tight font-normal text-[var(--text-muted)]/85">
                                {account.email}
                              </div>
                            </div>

                            {/* Right side: live status / unread / hover actions */}
                            <div className="flex shrink-0 items-center gap-0.5">
                              {isSyncing && (
                                <Loader2
                                  className="h-3.5 w-3.5 animate-spin text-[var(--accent-soft-fg)]"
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
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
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
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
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
                                  className="inline-flex h-5.5 w-5.5 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                                >
                                  <Pencil className="h-3 w-3" />
                                </button>
                              </div>

                              {/* Per-account Vault & Unread counts */}
                              {account.vaultEntryCount > 0 && (
                                <button
                                  type="button"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    onOpenVault(account.id);
                                  }}
                                  title={`查看此邮箱的 ${account.vaultEntryCount} 条账密 / 记事`}
                                  className="inline-flex items-center gap-0.5 rounded px-1 py-0.5 font-mono text-[9.5px] leading-none tabular-nums text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)] group-hover:hidden"
                                >
                                  <KeyRound className="h-2.5 w-2.5" />
                                  <span>
                                    {formatBadgeCount(account.vaultEntryCount)}
                                  </span>
                                </button>
                              )}
                              {account.unreadCount > 0 && (
                                <span
                                  className={`inline-flex min-w-4.5 items-center justify-center rounded-full px-1.5 py-0.5 font-mono text-[10px] leading-none font-semibold tabular-nums group-hover:hidden ${
                                    isActive
                                      ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                                      : "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                                  }`}
                                >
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

      {/* Bottom Status & Controls Bar (Calm, flat, zero card-in-card borders) */}
      <div
        ref={paletteRef}
        className="relative shrink-0 space-y-1 border-t border-[var(--border-hairline)] px-2 py-2"
      >
        {paletteOpen && (
          <div className="absolute right-2 bottom-full left-2 z-40 mb-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] p-3.5 shadow-xl">
            <ThemePalettePicker
              value={settings.accentColor}
              isDark={isDarkTheme}
              variant="popover"
              onPreview={onPreviewAccent}
              onChange={onChangeAccent}
            />
          </div>
        )}

        {/* Proxy Status Row */}
        <button
          type="button"
          onClick={() => onOpenSettings("proxy")}
          title="点击配置网络代理"
          className="focus-accent flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs transition-colors duration-150 hover:bg-[var(--surface-hover)]"
        >
          <span className="flex min-w-0 items-center gap-2">
            <span
              className={`h-1.5 w-1.5 shrink-0 rounded-full ${
                settings.proxyEnabled
                  ? "bg-emerald-500"
                  : "bg-[var(--text-faint)]"
              }`}
            />
            <span
              className={`truncate font-medium ${
                settings.proxyEnabled
                  ? "text-emerald-700 dark:text-emerald-300"
                  : "text-[var(--text-secondary)]"
              }`}
            >
              {settings.proxyEnabled ? "代理已开启" : "直连模式"}
            </span>
          </span>
          {settings.proxyEnabled && (
            <span className="max-w-[100px] truncate font-mono text-[10.5px] text-[var(--text-muted)]">
              {settings.proxyHost}:{settings.proxyPort}
            </span>
          )}
        </button>

        {/* Sync to Phone Row */}
        <button
          type="button"
          onClick={() => onOpenSettings("transfer")}
          title="通过二维码或 .mdock 文件加密同步到手机端"
          className="focus-accent flex w-full items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <span className="flex min-w-0 items-center gap-2">
            <Smartphone className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)]" />
            <span className="truncate font-medium">同步到手机</span>
          </span>
          {settings.pushRelayEnabled && (
            <span className="inline-flex shrink-0 items-center gap-1 text-[10.5px] font-medium text-emerald-700 dark:text-emerald-400">
              <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" />
              <span>推送开</span>
            </span>
          )}
        </button>

        {/* Theme Mode + Accent Palette Trigger + Settings Row */}
        <div className="flex items-center gap-1 pt-0.5">
          <button
            type="button"
            onClick={onCycleTheme}
            title={THEME_LABELS[settings.theme]}
            aria-label="切换明暗模式"
            className="focus-accent inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <ThemeIcon className="h-3.5 w-3.5" />
          </button>

          <button
            type="button"
            onClick={() => setPaletteOpen((prev) => !prev)}
            title={`主题色：${getAccentDisplayLabel(settings.accentColor)}（点击快速切换）`}
            aria-label="切换主题色"
            aria-expanded={paletteOpen}
            className={`focus-accent inline-flex h-8 shrink-0 items-center gap-1.5 rounded-lg px-2 text-xs transition-colors duration-150 ${
              paletteOpen
                ? "bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                : "text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            <span
              className="h-3 w-3 shrink-0 rounded-full ring-1 ring-black/15 dark:ring-white/20"
              style={{ backgroundColor: "var(--accent)" }}
            />
            <Palette className="h-3.5 w-3.5 opacity-80" />
          </button>

          <button
            type="button"
            onClick={() => onOpenSettings("sync")}
            className="focus-accent flex h-8 flex-1 items-center justify-center gap-1.5 rounded-lg px-2.5 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <Settings className="h-3.5 w-3.5" />
            <span>设置</span>
          </button>
        </div>
      </div>
    </aside>
  );
}
