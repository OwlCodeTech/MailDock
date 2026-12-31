import {
  forwardRef,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import {
  AlertCircle,
  AtSign,
  Bell,
  BellOff,
  BellRing,
  Check,
  CheckCheck,
  CheckCircle2,
  Copy,
  Forward,
  Inbox,
  KeyRound,
  Link2,
  Loader2,
  Mail,
  MailOpen,
  Package,
  Plus,
  Printer,
  Receipt,
  RefreshCw,
  Reply,
  ReplyAll,
  RotateCcw,
  Search,
  Settings2,
  ShieldAlert,
  Star,
  Tag,
  Trash2,
  X,
} from "lucide-react";
import { extractRecipientAlias } from "../lib/alias";
import {
  FOLDER_META,
  formatOtpDisplay,
  formatRelativeTime,
  getProviderGroupMeta,
  isOtpFresh,
} from "../lib/format";
import {
  getSenderNotificationState,
  senderMatchesRuleList,
} from "../lib/notifications";
import type {
  AccountSummary,
  FolderKind,
  MailCategory,
  MessageSummary,
  ProviderKind,
  QuickViewMode,
  SyncStatusEvent,
  ViewScope,
} from "../types";

interface MessageListProps {
  width: number;
  isExpanded?: boolean;
  accounts: AccountSummary[];
  messages: MessageSummary[];
  aliasDomains: string[];
  vipSenders: string[];
  mutedSenders: string[];
  viewScope: ViewScope;
  quickView: QuickViewMode;
  activeFolder: FolderKind;
  activeCategory: MailCategory | null;
  selectedMessageId: string | null;
  searchQuery: string;
  syncStatusMap: Record<string, SyncStatusEvent>;
  isLoading: boolean;
  isLoadingMore: boolean;
  hasMore: boolean;
  isSyncing: boolean;
  isEmptyingTrash?: boolean;
  onSearchChange: (value: string) => void;
  onSelectCategory: (category: MailCategory | null) => void;
  onSelectMessage: (message: MessageSummary) => void;
  onLoadMore: () => void;
  onToggleStar: (messageId: string, nextStarred: boolean) => void;
  onToggleRead: (messageId: string, nextIsRead: boolean) => void;
  onReplyMessage: (message: MessageSummary) => void;
  onReplyAllMessage: (message: MessageSummary) => void;
  onForwardMessage: (message: MessageSummary) => void;
  onDeleteMessage: (message: MessageSummary) => void;
  onRestoreMessage: (message: MessageSummary) => void;
  onEmptyTrash?: () => void;
  onFilterBySender: (fromEmail: string) => void;
  onCopySenderEmail: (fromEmail: string) => void;
  onToggleVipSender: (fromEmail: string) => void;
  onToggleMuteSender: (fromEmail: string) => void;
  onPrintMessage: (message: MessageSummary) => void;
  onMarkAllRead: () => void;
  onCopyOtp: (code: string) => Promise<void>;
  onAddAccountWithPreset: (provider?: ProviderKind) => void;
  onRefresh: () => void;
  onRetryAccount: (accountId: string) => void;
  onEditAccount: (account: AccountSummary) => void;
  onClearFilters: () => void;
}

const QUICK_PROVIDERS: { id: ProviderKind; label: string; dot: string }[] = [
  { id: "gmail", label: "Gmail", dot: "#EF4444" },
  { id: "qq", label: "QQ 邮箱", dot: "#3B82F6" },
  { id: "163", label: "163 邮箱", dot: "#10B981" },
  { id: "outlook", label: "Outlook", dot: "#6366F1" },
  { id: "custom", label: "自定义 IMAP", dot: "#8B5CF6" },
];

const CATEGORY_TABS: { id: MailCategory | null; label: string }[] = [
  { id: null, label: "全部" },
  { id: "otp", label: "验证码" },
  { id: "security", label: "安全" },
  { id: "billing", label: "账单" },
  { id: "order", label: "订单" },
  { id: "promotion", label: "推广" },
];

export const MessageList = forwardRef<HTMLInputElement, MessageListProps>(
  function MessageList(
    {
      width,
      isExpanded = false,
      accounts,
      messages,
      aliasDomains,
      vipSenders,
      mutedSenders,
      viewScope,
      quickView,
      activeFolder,
      activeCategory,
      selectedMessageId,
      searchQuery,
      syncStatusMap,
      isLoading,
      isLoadingMore,
      hasMore,
      isSyncing,
      isEmptyingTrash = false,
      onSearchChange,
      onSelectCategory,
      onSelectMessage,
      onLoadMore,
      onToggleStar,
      onToggleRead,
      onReplyMessage,
      onReplyAllMessage,
      onForwardMessage,
      onDeleteMessage,
      onRestoreMessage,
      onEmptyTrash,
      onFilterBySender,
      onCopySenderEmail,
      onToggleVipSender,
      onToggleMuteSender,
      onPrintMessage,
      onMarkAllRead,
      onCopyOtp,
      onAddAccountWithPreset,
      onRefresh,
      onRetryAccount,
      onEditAccount,
      onClearFilters,
    },
    searchInputRef
  ) {
    const [copiedId, setCopiedId] = useState<string | null>(null);
    const [nowMs, setNowMs] = useState<number>(() => Date.now());
    const copyTimerRef = useRef<number | null>(null);
    const [contextMenu, setContextMenu] = useState<{
      message: MessageSummary;
      x: number;
      y: number;
    } | null>(null);
    const [menuPos, setMenuPos] = useState<{ left: number; top: number }>({
      left: 0,
      top: 0,
    });
    const menuRef = useRef<HTMLDivElement>(null);

    // Periodically re-evaluate 15-minute OTP freshness decay every 30s
    useEffect(() => {
      const interval = window.setInterval(() => {
        setNowMs(Date.now());
      }, 30_000);
      return () => window.clearInterval(interval);
    }, []);

    useEffect(() => {
      return () => {
        if (copyTimerRef.current !== null) {
          window.clearTimeout(copyTimerRef.current);
        }
      };
    }, []);

    useLayoutEffect(() => {
      if (!contextMenu) return;
      const padding = 8;
      const menuEl = menuRef.current;
      const rect = menuEl?.getBoundingClientRect();
      const menuWidth = rect?.width ?? 232;
      const menuHeight = rect?.height ?? 360;
      const clampedLeft = Math.max(
        padding,
        Math.min(contextMenu.x, window.innerWidth - menuWidth - padding)
      );
      const clampedTop = Math.max(
        padding,
        Math.min(contextMenu.y, window.innerHeight - menuHeight - padding)
      );
      setMenuPos({ left: clampedLeft, top: clampedTop });
    }, [contextMenu]);

    useEffect(() => {
      if (!contextMenu) return;

      const handleMouseDown = (e: MouseEvent) => {
        if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
          setContextMenu(null);
        }
      };
      const handleKeyDown = (e: KeyboardEvent) => {
        if (e.key === "Escape") {
          e.preventDefault();
          e.stopPropagation();
          setContextMenu(null);
        }
      };
      const handleClose = () => setContextMenu(null);

      window.addEventListener("mousedown", handleMouseDown, true);
      window.addEventListener("keydown", handleKeyDown, true);
      window.addEventListener("resize", handleClose);
      window.addEventListener("blur", handleClose);
      return () => {
        window.removeEventListener("mousedown", handleMouseDown, true);
        window.removeEventListener("keydown", handleKeyDown, true);
        window.removeEventListener("resize", handleClose);
        window.removeEventListener("blur", handleClose);
      };
    }, [contextMenu]);

    const selectedAccount =
      viewScope.kind === "account"
        ? accounts.find((a) => a.id === viewScope.accountId) ?? null
        : null;

    const selectedGroupMeta =
      viewScope.kind === "provider"
        ? getProviderGroupMeta(viewScope.groupId)
        : null;

    const folderLabel = FOLDER_META[activeFolder].label;
    const scopePrefix =
      viewScope.kind === "account"
        ? selectedAccount?.label ?? "邮箱"
        : viewScope.kind === "provider" && selectedGroupMeta
          ? selectedGroupMeta.label
          : "全部邮箱";
    const viewSuffix =
      quickView === "unread"
        ? "所有未读"
        : quickView === "starred"
          ? "已加星标"
          : folderLabel;
    const scopeTitle = `${scopePrefix} · ${viewSuffix}`;

    // Find failing accounts inside the active scope
    const failingAccounts = useMemo(() => {
      const scopedAccounts =
        viewScope.kind === "account"
          ? accounts.filter((a) => a.id === viewScope.accountId)
          : viewScope.kind === "provider"
            ? accounts.filter((a) => viewScope.providers.includes(a.provider))
            : accounts;

      const failures: { account: AccountSummary; error: string }[] = [];
      for (const acc of scopedAccounts) {
        const live = syncStatusMap[acc.id];
        const err =
          live?.state === "error"
            ? live.error
            : live?.state === "idle"
              ? null
              : acc.lastError;
        if (err && err.trim()) {
          failures.push({ account: acc, error: err.trim() });
        }
      }
      return failures;
    }, [accounts, viewScope, syncStatusMap]);

    const firstFailure = failingAccounts[0] ?? null;
    const isRetryingFirst = firstFailure
      ? syncStatusMap[firstFailure.account.id]?.state === "syncing"
      : false;

    const hasUnreadInList = messages.some((m) => !m.isReadLocal);
    const hasActiveFilter =
      searchQuery.trim().length > 0 || activeCategory !== null;

    const handleCardCopy = async (
      e: React.MouseEvent,
      messageId: string,
      otpCode: string
    ) => {
      e.stopPropagation();
      try {
        await onCopyOtp(otpCode);
        setCopiedId(messageId);
        if (copyTimerRef.current !== null) {
          window.clearTimeout(copyTimerRef.current);
        }
        copyTimerRef.current = window.setTimeout(() => {
          setCopiedId((current) => (current === messageId ? null : current));
        }, 1800);
      } catch {
        // Error toast handled in parent
      }
    };

    const handleListScroll = (e: React.UIEvent<HTMLDivElement>) => {
      if (contextMenu) {
        setContextMenu(null);
      }
      if (!hasMore || isLoading || isLoadingMore) return;
      const el = e.currentTarget;
      if (el.scrollHeight - el.scrollTop - el.clientHeight < 120) {
        onLoadMore();
      }
    };

    return (
      <section
        style={isExpanded ? undefined : { width }}
        className={`flex h-full flex-col bg-[var(--surface-list)] ${
          isExpanded
            ? "min-w-0 flex-1"
            : "shrink-0 border-r border-[var(--border-hairline)]"
        }`}
      >
        {/* Pane Header */}
        <div
          className={`flex h-12 shrink-0 items-center justify-between gap-2 border-b border-[var(--border-hairline)] ${
            isExpanded ? "px-6" : "px-4"
          }`}
        >
          <div className="flex min-w-0 items-center gap-2">
            {selectedAccount && (
              <span
                className="h-2 w-2 shrink-0 rounded-full"
                style={{ backgroundColor: selectedAccount.color }}
              />
            )}
            {selectedGroupMeta && (
              <span
                className={`inline-flex h-4.5 min-w-4.5 shrink-0 items-center justify-center rounded px-1 font-mono text-[9px] leading-none font-bold ${selectedGroupMeta.glyphClass}`}
              >
                {selectedGroupMeta.glyph}
              </span>
            )}
            <h2 className="truncate text-[13.5px] font-semibold tracking-tight text-[var(--text-primary)]">
              {scopeTitle}
            </h2>
            <span className="shrink-0 font-mono text-[11px] tabular-nums text-[var(--text-faint)]">
              {messages.length}
            </span>
          </div>

          <div className="flex shrink-0 items-center gap-1">
            {quickView === "folder" &&
              activeFolder === "trash" &&
              onEmptyTrash && (
                <button
                  type="button"
                  onClick={onEmptyTrash}
                  disabled={
                    accounts.length === 0 ||
                    messages.length === 0 ||
                    isEmptyingTrash
                  }
                  title="彻底清空当前范围回收站中的全部邮件"
                  className="focus-accent inline-flex h-7 shrink-0 items-center gap-1 rounded-md px-2 text-xs font-medium text-[var(--text-muted)] transition-colors duration-150 hover:bg-rose-500/10 hover:text-rose-600 disabled:cursor-not-allowed disabled:opacity-35 dark:hover:text-rose-400"
                >
                  {isEmptyingTrash ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Trash2 className="h-3.5 w-3.5" />
                  )}
                  <span>{isEmptyingTrash ? "清空中..." : "清空回收站"}</span>
                </button>
              )}

            <button
              type="button"
              onClick={onMarkAllRead}
              disabled={!hasUnreadInList || accounts.length === 0}
              title="将当前视图的邮件全部标记为已读"
              className="focus-accent inline-flex h-7 shrink-0 items-center gap-1 rounded-md px-2 text-xs font-medium text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:cursor-not-allowed disabled:opacity-35"
            >
              <CheckCheck className="h-3.5 w-3.5" />
              <span>全部已读</span>
            </button>
          </div>
        </div>

        {/* Search & Streamlined Category Filter Strip */}
        <div
          className={`shrink-0 border-b border-[var(--border-hairline)] ${
            isExpanded
              ? "flex flex-wrap items-center justify-between gap-3 px-6 py-2.5"
              : "space-y-2 px-3 py-2.5"
          }`}
        >
          <div
            className={`relative flex items-center ${
              isExpanded ? "min-w-[220px] max-w-[440px] flex-1" : "w-full"
            }`}
          >
            <Search className="pointer-events-none absolute left-2.5 h-3.5 w-3.5 text-[var(--text-faint)]" />
            <input
              ref={searchInputRef}
              type="text"
              value={searchQuery}
              onChange={(e) => onSearchChange(e.target.value)}
              placeholder="搜索发件人、别名、主题、正文或验证码..."
              className="h-8 w-full rounded-lg border border-transparent bg-[var(--surface-subtle)] pr-14 pl-8 text-xs text-[var(--text-primary)] placeholder-[var(--text-faint)] transition-all duration-150 focus:border-[var(--accent)] focus:bg-[var(--surface-elevated)] focus:shadow-[0_0_0_2.5px_var(--accent-soft)] focus:outline-none"
            />
            {searchQuery ? (
              <button
                type="button"
                onClick={() => onSearchChange("")}
                title="清空搜索"
                className="absolute right-2 inline-flex h-5 w-5 items-center justify-center rounded text-[var(--text-muted)] hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
              >
                <X className="h-3 w-3" />
              </button>
            ) : (
              <kbd className="pointer-events-none absolute right-2 rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-faint)]">
                Ctrl K
              </kbd>
            )}
          </div>

          <div
            className={`flex items-center gap-2.5 ${
              isExpanded ? "shrink-0" : "justify-between"
            }`}
          >
            <div
              role="tablist"
              aria-label="智能分类筛选"
              className="flex items-center gap-1 overflow-x-auto"
            >
              {CATEGORY_TABS.map((tab) => {
                const active = activeCategory === tab.id;
                return (
                  <button
                    key={tab.id ?? "all"}
                    type="button"
                    role="tab"
                    aria-selected={active}
                    onClick={() => onSelectCategory(tab.id)}
                    className={`shrink-0 rounded-md px-2 py-0.5 text-[11px] font-medium transition-colors duration-150 ${
                      active
                        ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                        : "text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
                    }`}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>

            {selectedAccount?.email && (
              <span className="hidden truncate font-mono text-[10px] text-[var(--text-faint)] sm:inline">
                {selectedAccount.email}
              </span>
            )}
          </div>
        </div>

        {/* Sync Error Diagnostic Banner */}
        {firstFailure && (
          <div
            className={`shrink-0 border-b border-red-500/20 bg-red-500/[0.06] py-2.5 dark:bg-red-500/10 ${
              isExpanded ? "px-6" : "px-3.5"
            }`}
          >
            <div className="flex items-start gap-2">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-red-600 dark:text-red-400" />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-1.5 text-[11.5px]">
                  <span className="font-semibold text-red-900 dark:text-red-200">
                    {firstFailure.account.label} 同步失败
                  </span>
                  {failingAccounts.length > 1 && (
                    <span className="text-[10.5px] font-medium text-red-700/80 dark:text-red-300/80">
                      +{failingAccounts.length - 1} 个其他报错
                    </span>
                  )}
                </div>
                <p
                  title={firstFailure.error}
                  className="mt-0.5 line-clamp-2 break-words text-[11px] leading-snug text-red-700/90 dark:text-red-300/85"
                >
                  {firstFailure.error}
                </p>
                <div className="mt-1.5 flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => onRetryAccount(firstFailure.account.id)}
                    disabled={isRetryingFirst || !firstFailure.account.enabled}
                    className="inline-flex h-6 items-center gap-1 rounded-md border border-red-500/30 bg-[var(--surface-elevated)] px-2 text-[11px] font-medium text-red-700 transition-colors hover:bg-red-50 disabled:opacity-50 dark:text-red-200 dark:hover:bg-red-950/60"
                  >
                    <RefreshCw
                      className={`h-3 w-3 ${isRetryingFirst ? "animate-spin" : ""}`}
                    />
                    <span>立即重试</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => onEditAccount(firstFailure.account)}
                    className="inline-flex h-6 items-center gap-1 rounded-md px-1.5 text-[11px] font-medium text-red-700/90 transition-colors hover:bg-red-500/10 dark:text-red-300"
                  >
                    <Settings2 className="h-3 w-3" />
                    <span>修改配置</span>
                  </button>
                </div>
              </div>
            </div>
          </div>
        )}

        {/* Scrollable Message List */}
        <div
          onScroll={handleListScroll}
          className="min-h-0 flex-1 overflow-y-auto"
        >
          {accounts.length === 0 ? (
            /* Zero Accounts Onboarding Empty State */
            <div className="flex h-full flex-col items-center justify-center px-6 py-8 text-center">
              <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-[var(--surface-subtle)] text-[var(--text-secondary)]">
                <Inbox className="h-5 w-5" />
              </div>
              <h3 className="mt-4 text-sm font-semibold text-[var(--text-primary)]">
                开始聚合你的邮箱
              </h3>
              <p className="mt-1.5 max-w-[240px] text-xs leading-relaxed text-[var(--text-muted)]">
                添加常用邮箱账号，在一个窗口中统一收信并自动识别验证码。
              </p>

              <button
                type="button"
                onClick={() => onAddAccountWithPreset()}
                className="btn-accent mt-5 inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>添加第一个邮箱</span>
              </button>

              <div className="mt-6 w-full border-t border-[var(--border-hairline)] pt-4">
                <p className="mb-2.5 text-[11px] text-[var(--text-faint)]">
                  常用服务商
                </p>
                <div className="flex flex-wrap justify-center gap-1.5">
                  {QUICK_PROVIDERS.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => onAddAccountWithPreset(p.id)}
                      className="btn-surface inline-flex items-center gap-1.5 rounded-md px-2.5 py-1 text-[11px] font-medium"
                    >
                      <span
                        className="h-1.5 w-1.5 rounded-full"
                        style={{ backgroundColor: p.dot }}
                      />
                      {p.label}
                    </button>
                  ))}
                </div>
              </div>
            </div>
          ) : isLoading && messages.length === 0 ? (
            /* Subtle loading skeletons */
            <div className="divide-y divide-[var(--border-hairline)]">
              {[0, 1, 2, 3, 4].map((idx) => (
                <div key={idx} className="space-y-2 px-4 py-3.5">
                  <div className="flex items-center justify-between">
                    <div className="h-3 w-28 animate-pulse rounded bg-[var(--surface-subtle)]" />
                    <div className="h-3 w-12 animate-pulse rounded bg-[var(--surface-subtle)]" />
                  </div>
                  <div className="h-3.5 w-3/4 animate-pulse rounded bg-[var(--surface-subtle)]" />
                  <div className="h-3 w-full animate-pulse rounded bg-[var(--surface-subtle)] opacity-70" />
                </div>
              ))}
            </div>
          ) : messages.length === 0 ? (
            /* Zero Matching Messages Empty State */
            <div className="flex h-full flex-col items-center justify-center px-6 py-8 text-center">
              <div
                className={`flex h-10 w-10 items-center justify-center rounded-xl ${
                  !hasActiveFilter && quickView === "starred"
                    ? "bg-amber-500/10 text-amber-500 dark:text-amber-400"
                    : !hasActiveFilter && quickView === "unread"
                      ? "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400"
                      : "bg-[var(--surface-subtle)] text-[var(--text-muted)]"
                }`}
              >
                {hasActiveFilter && activeCategory === "otp" ? (
                  <KeyRound className="h-4.5 w-4.5" />
                ) : !hasActiveFilter && quickView === "starred" ? (
                  <Star className="h-4.5 w-4.5" />
                ) : !hasActiveFilter && quickView === "unread" ? (
                  <CheckCircle2 className="h-4.5 w-4.5" />
                ) : (
                  <Inbox className="h-4.5 w-4.5" />
                )}
              </div>
              <p className="mt-3 text-sm font-medium text-[var(--text-primary)]">
                {hasActiveFilter
                  ? "没有匹配的邮件"
                  : quickView === "starred"
                    ? "暂无星标邮件"
                    : quickView === "unread"
                      ? "所有邮件均已阅读"
                      : `${folderLabel}暂时为空`}
              </p>
              <p className="mt-1 max-w-[250px] text-xs leading-relaxed text-[var(--text-muted)]">
                {hasActiveFilter
                  ? "尝试更换关键词或清除筛选条件"
                  : quickView === "starred"
                    ? "给重要邮件加星标（如激活码、账单、恢复码），本地将永久保留且不会被自动清理。"
                    : quickView === "unread"
                      ? "当前范围下没有未读邮件"
                      : "点击下方按钮立即拉取最新邮件"}
              </p>
              <div className="mt-4 flex items-center gap-2">
                {hasActiveFilter && (
                  <button
                    type="button"
                    onClick={onClearFilters}
                    className="btn-surface inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium"
                  >
                    <X className="h-3.5 w-3.5" />
                    <span>清除筛选</span>
                  </button>
                )}
                {(hasActiveFilter || quickView !== "starred") && (
                  <button
                    type="button"
                    onClick={onRefresh}
                    disabled={isSyncing}
                    className="btn-accent inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium disabled:opacity-50"
                  >
                    <RefreshCw
                      className={`h-3.5 w-3.5 ${isSyncing ? "animate-spin" : ""}`}
                    />
                    <span>立即刷新</span>
                  </button>
                )}
              </div>
            </div>
          ) : (
            <div className="divide-y divide-[var(--border-hairline)]">
              {messages.map((msg) => {
                const isSelected = msg.id === selectedMessageId;
                const isUnread = !msg.isReadLocal;
                const senderLabel = msg.fromName.trim() || msg.fromEmail;
                const isCopied = copiedId === msg.id;
                const freshOtp = msg.otpCode
                  ? isOtpFresh(msg.dateTs, nowMs)
                  : false;
                const isSecurityUnread =
                  isUnread && msg.category === "security" && !isSelected;
                const recipientAlias = extractRecipientAlias(
                  msg.toRaw,
                  msg.accountEmail,
                  aliasDomains
                );
                const showFolderTag =
                  quickView !== "folder" && msg.folder !== "inbox";
                const hasCategoryTag =
                  msg.category === "security" ||
                  msg.category === "billing" ||
                  msg.category === "order" ||
                  msg.category === "promotion";
                const showActionLinkChip = msg.hasActionLink && !msg.otpCode;
                const hasLeftMeta = Boolean(
                  recipientAlias ||
                    showFolderTag ||
                    hasCategoryTag ||
                    showActionLinkChip
                );
                const hasBottomRow = hasLeftMeta || Boolean(msg.otpCode);
                const isContextTarget = contextMenu?.message.id === msg.id;

                const starButton = (
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      onToggleStar(msg.id, !msg.isStarred);
                    }}
                    aria-label={msg.isStarred ? "取消星标" : "加星标"}
                    aria-pressed={msg.isStarred}
                    title={
                      msg.isStarred
                        ? "取消星标（取消免清理保护）"
                        : "加星标（本地永久保留，免自动清理）"
                    }
                    className={`inline-flex h-5 w-5 shrink-0 items-center justify-center rounded transition-all duration-120 ${
                      msg.isStarred
                        ? "text-amber-500 opacity-100 hover:bg-amber-500/10 dark:text-amber-400"
                        : "text-[var(--text-faint)] opacity-0 group-hover:opacity-100 focus-visible:opacity-100 hover:bg-[var(--surface-subtle-hover)] hover:text-amber-500"
                    }`}
                  >
                    <Star
                      className={`h-3.5 w-3.5 ${
                        msg.isStarred
                          ? "fill-amber-400 text-amber-500 dark:fill-amber-400 dark:text-amber-400"
                          : ""
                      }`}
                    />
                  </button>
                );

                const metaBadges = hasLeftMeta ? (
                  <div className="flex min-w-0 flex-wrap items-center gap-x-2.5 gap-y-1 text-[10.5px] text-[var(--text-muted)]">
                    {recipientAlias && (
                      <span
                        title={recipientAlias}
                        className="inline-flex max-w-[200px] items-center rounded bg-[var(--surface-subtle)] px-1.5 py-0.5 font-mono text-[10px] leading-none text-[var(--text-secondary)]"
                      >
                        <span className="truncate">→ {recipientAlias}</span>
                      </span>
                    )}

                    {showFolderTag && (
                      <span className="text-[var(--text-faint)]">
                        {FOLDER_META[msg.folder].shortLabel}
                      </span>
                    )}

                    {msg.category === "security" && (
                      <span className="inline-flex items-center gap-1 text-amber-700/90 dark:text-amber-400/90">
                        <ShieldAlert className="h-3 w-3 shrink-0" />
                        <span>安全</span>
                      </span>
                    )}

                    {msg.category === "billing" && (
                      <span className="inline-flex items-center gap-1 text-[var(--text-muted)]">
                        <Receipt className="h-3 w-3 shrink-0" />
                        <span>账单</span>
                      </span>
                    )}

                    {msg.category === "order" && (
                      <span className="inline-flex items-center gap-1 text-[var(--text-muted)]">
                        <Package className="h-3 w-3 shrink-0" />
                        <span>订单</span>
                      </span>
                    )}

                    {msg.category === "promotion" && (
                      <span className="inline-flex items-center gap-1 text-[var(--text-faint)]">
                        <Tag className="h-3 w-3 shrink-0" />
                        <span>推广</span>
                      </span>
                    )}

                    {showActionLinkChip && (
                      <span className="inline-flex items-center gap-1 text-[var(--accent-soft-fg)]">
                        <Link2 className="h-3 w-3 shrink-0" />
                        <span>链接</span>
                      </span>
                    )}
                  </div>
                ) : null;

                const otpChip = msg.otpCode ? (
                  <div
                    onClick={(e) => e.stopPropagation()}
                    className={`inline-flex shrink-0 items-center gap-1.5 rounded-md border py-0.5 pr-1 pl-2 transition-colors duration-150 ${
                      freshOtp
                        ? "border-[var(--accent-border)] bg-[var(--accent-soft)] text-[var(--accent-soft-fg)]"
                        : "border-[var(--border-hairline)] bg-[var(--surface-subtle)] text-[var(--text-muted)]"
                    }`}
                  >
                    {freshOtp && (
                      <span className="text-[10px] font-semibold tracking-tight opacity-85">
                        新
                      </span>
                    )}
                    <span
                      className={`font-mono text-[12px] tracking-wider tabular-nums ${
                        freshOtp
                          ? "font-semibold text-[var(--accent-soft-fg)]"
                          : "font-medium text-[var(--text-secondary)]"
                      }`}
                    >
                      {formatOtpDisplay(msg.otpCode)}
                    </span>
                    <button
                      type="button"
                      onClick={(e) =>
                        void handleCardCopy(e, msg.id, msg.otpCode!)
                      }
                      className={`inline-flex items-center gap-1 rounded px-1.5 py-0.5 text-[11px] font-medium transition-colors duration-120 ${
                        isCopied
                          ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                          : freshOtp
                            ? "bg-[var(--accent)]/12 text-[var(--accent-soft-fg)] hover:bg-[var(--accent)] hover:text-[var(--accent-fg)]"
                            : "text-[var(--text-secondary)] hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                      }`}
                    >
                      {isCopied ? (
                        <>
                          <Check className="h-3 w-3" />
                          <span>已复制</span>
                        </>
                      ) : (
                        <>
                          <Copy className="h-3 w-3" />
                          <span>复制</span>
                        </>
                      )}
                    </button>
                  </div>
                ) : null;

                return (
                  <div
                    key={msg.id}
                    role="button"
                    tabIndex={0}
                    onClick={() => onSelectMessage(msg)}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      setMenuPos({ left: e.clientX, top: e.clientY });
                      setContextMenu({
                        message: msg,
                        x: e.clientX,
                        y: e.clientY,
                      });
                    }}
                    onKeyDown={(e) => {
                      if (e.key === "Enter" || e.key === " ") {
                        e.preventDefault();
                        onSelectMessage(msg);
                      }
                    }}
                    className={`group relative cursor-pointer text-left transition-colors duration-120 ${
                      isExpanded ? "px-6 py-3" : "px-4 py-3"
                    } ${
                      isSelected
                        ? "bg-[var(--accent-soft)]"
                        : isUnread
                          ? "bg-[var(--surface-subtle)]/55 hover:bg-[var(--surface-hover)]"
                          : "hover:bg-[var(--surface-hover)]"
                    } ${
                      isContextTarget
                        ? "ring-1 ring-inset ring-[var(--accent-border)]"
                        : ""
                    }`}
                  >
                    {/* Active Selected Bar or Unread Left Accent */}
                    {isSelected ? (
                      <span className="absolute inset-y-2 left-0 w-[3px] rounded-r-full bg-[var(--accent)]" />
                    ) : isSecurityUnread ? (
                      <span className="absolute inset-y-2 left-0 w-[2.5px] rounded-r-full bg-amber-500/85" />
                    ) : isUnread ? (
                      <span className="absolute inset-y-2 left-0 w-[2.5px] rounded-r-full bg-[var(--accent)]/85" />
                    ) : null}

                    {isExpanded ? (
                      /* Expanded Full-Width Desktop Row Layout */
                      <div className="flex items-center gap-3.5">
                        {/* Level 1 — Left Column: Unread Dot + Star + Sender */}
                        <div className="flex w-[188px] shrink-0 items-center gap-2 lg:w-[200px]">
                          <span className="flex w-2 shrink-0 items-center justify-center">
                            {isUnread && (
                              <span
                                className="h-2 w-2 rounded-full bg-[var(--accent)]"
                                aria-label="未读"
                              />
                            )}
                          </span>
                          {starButton}
                          <span
                            className={`min-w-0 flex-1 truncate leading-snug tracking-[-0.01em] text-[var(--text-primary)] ${
                              isUnread
                                ? "text-[14px] font-bold"
                                : "text-[13.5px] font-semibold"
                            }`}
                          >
                            {senderLabel}
                          </span>
                        </div>

                        {/* Level 2 & Level 3 — Middle Column: Subject + Snippet + Optional Compact Meta Badges */}
                        <div className="min-w-0 flex-1">
                          <div className="flex min-w-0 items-baseline gap-2">
                            <span
                              className={`max-w-[55%] shrink-0 truncate text-[13px] leading-snug ${
                                isUnread
                                  ? "font-semibold text-[var(--text-primary)]"
                                  : "font-medium text-[var(--text-primary)]/85"
                              }`}
                            >
                              {msg.subject.trim() || "(无主题)"}
                            </span>
                            {msg.snippet.trim() && (
                              <span className="min-w-0 flex-1 truncate text-[12px] leading-snug font-normal text-[var(--text-muted)]/80">
                                <span className="mr-1 text-[var(--text-faint)]">
                                  —
                                </span>
                                {msg.snippet}
                              </span>
                            )}
                          </div>
                          {metaBadges && (
                            <div className="mt-1">{metaBadges}</div>
                          )}
                        </div>

                        {/* Right Column: OTP Copy Pill + Timestamp */}
                        <div className="flex shrink-0 items-center gap-3">
                          {otpChip}
                          <span
                            className={`min-w-[58px] text-right font-mono text-[11px] tabular-nums ${
                              isUnread
                                ? "font-medium text-[var(--text-secondary)]"
                                : "font-normal text-[var(--text-faint)]"
                            }`}
                          >
                            {formatRelativeTime(msg.dateTs)}
                          </span>
                        </div>
                      </div>
                    ) : (
                      /* Split-Pane Compact Card Layout */
                      <>
                        {/* Level 1 — Row 1: Unread dot + Sender + Star + Timestamp */}
                        <div className="flex items-center justify-between gap-2">
                          <div className="flex min-w-0 items-center gap-1.5">
                            {isUnread && (
                              <span
                                className="h-2 w-2 shrink-0 rounded-full bg-[var(--accent)]"
                                aria-label="未读"
                              />
                            )}
                            <span
                              className={`truncate text-[13.5px] leading-snug tracking-[-0.01em] text-[var(--text-primary)] ${
                                isUnread ? "font-bold" : "font-semibold"
                              }`}
                            >
                              {senderLabel}
                            </span>
                          </div>

                          <div className="flex shrink-0 items-center gap-1">
                            {starButton}
                            <span
                              className={`font-mono text-[11px] tabular-nums ${
                                isUnread
                                  ? "font-medium text-[var(--text-secondary)]"
                                  : "font-normal text-[var(--text-faint)]"
                              }`}
                            >
                              {formatRelativeTime(msg.dateTs)}
                            </span>
                          </div>
                        </div>

                        {/* Level 2 — Row 2: Subject */}
                        <div
                          className={`mt-1 truncate text-[13px] leading-snug ${
                            isUnread
                              ? "font-semibold text-[var(--text-primary)]"
                              : "font-medium text-[var(--text-primary)]/85"
                          }`}
                        >
                          {msg.subject.trim() || "(无主题)"}
                        </div>

                        {/* Level 3 — Row 3: Snippet */}
                        {msg.snippet.trim() && (
                          <p className="mt-0.5 truncate text-[12px] leading-relaxed font-normal text-[var(--text-muted)]/80">
                            {msg.snippet}
                          </p>
                        )}

                        {/* Row 4: Useful Micro-Indicators & Calm OTP Chip (omitted when none exist) */}
                        {hasBottomRow && (
                          <div className="mt-2 flex flex-wrap items-center justify-between gap-1.5">
                            {metaBadges ?? <span />}
                            {otpChip}
                          </div>
                        )}
                      </>
                    )}
                  </div>
                );
              })}

              {/* Pagination Footer */}
              <div className="flex items-center justify-center px-4 py-3.5">
                {hasMore ? (
                  <button
                    type="button"
                    onClick={onLoadMore}
                    disabled={isLoadingMore}
                    className="btn-surface inline-flex h-8 items-center gap-1.5 rounded-lg px-4 text-xs font-medium disabled:opacity-55"
                  >
                    {isLoadingMore && (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    )}
                    <span>{isLoadingMore ? "正在加载更多..." : "加载更多"}</span>
                  </button>
                ) : (
                  <span className="text-[11px] text-[var(--text-faint)]">
                    共 {messages.length} 封邮件
                  </span>
                )}
              </div>
            </div>
          )}
        </div>

        {/* Desktop Right-Click Context Menu */}
        {contextMenu && (
          <div
            ref={menuRef}
            role="menu"
            style={{ left: menuPos.left, top: menuPos.top }}
            className="fixed z-50 w-[236px] rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)]/98 p-1.5 text-xs shadow-xl backdrop-blur-md select-none"
          >
            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onReplyMessage(target);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <Reply className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>回复</span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                Ctrl+R
              </span>
            </button>

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onReplyAllMessage(target);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <ReplyAll className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>回复全部</span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                Ctrl+Shift+R
              </span>
            </button>

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onForwardMessage(target);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <Forward className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>转发</span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                Shift+F
              </span>
            </button>

            <div className="my-1 h-px bg-[var(--border-hairline)]" />

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onToggleStar(target.id, !target.isStarred);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <Star
                  className={`h-3.5 w-3.5 ${
                    contextMenu.message.isStarred
                      ? "fill-amber-400 text-amber-500"
                      : "text-[var(--text-muted)]"
                  }`}
                />
                <span>
                  {contextMenu.message.isStarred ? "取消星标" : "标为星标"}
                </span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                S
              </span>
            </button>

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onToggleRead(target.id, !target.isReadLocal);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                {contextMenu.message.isReadLocal ? (
                  <Mail className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                ) : (
                  <MailOpen className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                )}
                <span>
                  {contextMenu.message.isReadLocal ? "标为未读" : "标为已读"}
                </span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                U
              </span>
            </button>

            {contextMenu.message.otpCode && (
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  const code = contextMenu.message.otpCode!;
                  setContextMenu(null);
                  void onCopyOtp(code);
                }}
                className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
              >
                <span className="inline-flex items-center gap-2">
                  <Copy className="h-3.5 w-3.5 text-[var(--accent-soft-fg)]" />
                  <span>复制验证码</span>
                </span>
                <span className="font-mono text-[10px] text-[var(--text-muted)]">
                  {contextMenu.message.otpCode}
                </span>
              </button>
            )}

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const fromEmail = contextMenu.message.fromEmail;
                setContextMenu(null);
                onFilterBySender(fromEmail);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <Search className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>查看发件人的往来邮件</span>
              </span>
            </button>

            {contextMenu.message.fromEmail.trim() && (() => {
              const fromEmail = contextMenu.message.fromEmail;
              const vipMatch = senderMatchesRuleList(fromEmail, vipSenders);
              const mutedMatch = senderMatchesRuleList(fromEmail, mutedSenders);
              const effectiveState = getSenderNotificationState(
                fromEmail,
                vipSenders,
                mutedSenders
              );
              return (
                <>
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setContextMenu(null);
                      onToggleVipSender(fromEmail);
                    }}
                    className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 transition-colors hover:bg-[var(--surface-hover)] ${
                      vipMatch.exact
                        ? "font-medium text-[var(--accent-soft-fg)]"
                        : "text-[var(--text-primary)]"
                    }`}
                  >
                    <span className="inline-flex items-center gap-2">
                      <BellRing
                        className={`h-3.5 w-3.5 ${
                          vipMatch.exact || effectiveState === "vip"
                            ? "text-[var(--accent-soft-fg)]"
                            : "text-[var(--text-muted)]"
                        }`}
                      />
                      <span>
                        {vipMatch.exact
                          ? "取消重要发件人 (VIP)"
                          : "设为重要发件人 (VIP)"}
                      </span>
                    </span>
                    {!vipMatch.exact && effectiveState === "vip" && (
                      <span className="text-[10px] text-[var(--text-faint)]">
                        域名生效
                      </span>
                    )}
                  </button>

                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setContextMenu(null);
                      onToggleMuteSender(fromEmail);
                    }}
                    className={`flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 transition-colors hover:bg-[var(--surface-hover)] ${
                      mutedMatch.exact
                        ? "font-medium text-amber-700 dark:text-amber-400"
                        : "text-[var(--text-primary)]"
                    }`}
                  >
                    <span className="inline-flex items-center gap-2">
                      {mutedMatch.exact ? (
                        <Bell className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400" />
                      ) : (
                        <BellOff
                          className={`h-3.5 w-3.5 ${
                            effectiveState === "muted"
                              ? "text-amber-600 dark:text-amber-400"
                              : "text-[var(--text-muted)]"
                          }`}
                        />
                      )}
                      <span>
                        {mutedMatch.exact
                          ? "取消静音此发件人"
                          : "静音此发件人通知"}
                      </span>
                    </span>
                    {!mutedMatch.exact && effectiveState === "muted" && (
                      <span className="text-[10px] text-[var(--text-faint)]">
                        域名生效
                      </span>
                    )}
                  </button>
                </>
              );
            })()}

            <div className="my-1 h-px bg-[var(--border-hairline)]" />

            {contextMenu.message.folder === "trash" && (
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  const target = contextMenu.message;
                  setContextMenu(null);
                  onRestoreMessage(target);
                }}
                className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
              >
                <span className="inline-flex items-center gap-2">
                  <RotateCcw className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                  <span>放回原处</span>
                </span>
              </button>
            )}

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onDeleteMessage(target);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-rose-600 transition-colors hover:bg-rose-500/10 dark:text-rose-400"
            >
              <span className="inline-flex items-center gap-2">
                <Trash2 className="h-3.5 w-3.5" />
                <span>
                  {contextMenu.message.folder === "trash"
                    ? "彻底删除"
                    : "移至回收站"}
                </span>
              </span>
              <span className="font-mono text-[10px] opacity-75">Del</span>
            </button>

            <div className="my-1 h-px bg-[var(--border-hairline)]" />

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const fromEmail = contextMenu.message.fromEmail;
                setContextMenu(null);
                onCopySenderEmail(fromEmail);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <AtSign className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>复制发件人地址</span>
              </span>
            </button>

            <button
              type="button"
              role="menuitem"
              onClick={() => {
                const target = contextMenu.message;
                setContextMenu(null);
                onPrintMessage(target);
              }}
              className="flex w-full items-center justify-between rounded-lg px-2.5 py-1.5 text-[var(--text-primary)] transition-colors hover:bg-[var(--surface-hover)]"
            >
              <span className="inline-flex items-center gap-2">
                <Printer className="h-3.5 w-3.5 text-[var(--text-muted)]" />
                <span>打印邮件</span>
              </span>
              <span className="font-mono text-[10px] text-[var(--text-faint)]">
                Ctrl+P
              </span>
            </button>
          </div>
        )}
      </section>
    );
  }
);
