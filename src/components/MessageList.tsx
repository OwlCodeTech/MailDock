import { forwardRef, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertCircle,
  Check,
  CheckCheck,
  CheckCircle2,
  Copy,
  Inbox,
  KeyRound,
  Link2,
  Loader2,
  Package,
  Plus,
  Receipt,
  RefreshCw,
  Search,
  Settings2,
  ShieldAlert,
  Star,
  X,
} from "lucide-react";
import {
  FOLDER_META,
  formatOtpDisplay,
  formatRelativeTime,
  getProviderGroupMeta,
  isOtpFresh,
} from "../lib/format";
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
  accounts: AccountSummary[];
  messages: MessageSummary[];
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
  onSearchChange: (value: string) => void;
  onSelectCategory: (category: MailCategory | null) => void;
  onSelectMessage: (message: MessageSummary) => void;
  onLoadMore: () => void;
  onToggleStar: (messageId: string, nextStarred: boolean) => void;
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
];

export const MessageList = forwardRef<HTMLInputElement, MessageListProps>(
  function MessageList(
    {
      width,
      accounts,
      messages,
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
      onSearchChange,
      onSelectCategory,
      onSelectMessage,
      onLoadMore,
      onToggleStar,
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
      if (!hasMore || isLoading || isLoadingMore) return;
      const el = e.currentTarget;
      if (el.scrollHeight - el.scrollTop - el.clientHeight < 120) {
        onLoadMore();
      }
    };

    return (
      <section
        style={{ width }}
        className="flex h-full shrink-0 flex-col border-r border-zinc-200/80 bg-white dark:border-zinc-800/80 dark:bg-zinc-900/60"
      >
        {/* Pane Header */}
        <div className="flex h-13 shrink-0 items-center justify-between gap-2 border-b border-zinc-200/70 px-4 dark:border-zinc-800/70">
          <div className="flex min-w-0 items-center gap-2">
            {selectedAccount && (
              <span
                className="h-2.5 w-2.5 shrink-0 rounded-full"
                style={{ backgroundColor: selectedAccount.color }}
              />
            )}
            {selectedGroupMeta && (
              <span
                className={`inline-flex h-5 min-w-5 shrink-0 items-center justify-center rounded-md px-1 font-mono text-[9.5px] leading-none font-bold ${selectedGroupMeta.glyphClass}`}
              >
                {selectedGroupMeta.glyph}
              </span>
            )}
            <h2 className="truncate text-[14px] font-semibold tracking-tight text-zinc-900 dark:text-zinc-100">
              {scopeTitle}
            </h2>
            <span className="shrink-0 rounded-md bg-zinc-100 px-1.5 py-0.5 font-mono text-[11px] font-medium tabular-nums text-zinc-500 dark:bg-zinc-800 dark:text-zinc-400">
              {messages.length}
            </span>
          </div>

          <button
            type="button"
            onClick={onMarkAllRead}
            disabled={!hasUnreadInList || accounts.length === 0}
            title="将当前视图的邮件全部标记为已读"
            className="inline-flex h-7 shrink-0 items-center gap-1 rounded-md px-2 text-xs font-medium text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-40 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <CheckCheck className="h-3.5 w-3.5" />
            <span>全部已读</span>
          </button>
        </div>

        {/* Search & Subtle Category Filter Strip */}
        <div className="shrink-0 space-y-2 border-b border-zinc-200/70 px-3 py-2.5 dark:border-zinc-800/70">
          <div className="relative flex items-center">
            <Search className="pointer-events-none absolute left-2.5 h-3.5 w-3.5 text-zinc-400 dark:text-zinc-500" />
            <input
              ref={searchInputRef}
              type="text"
              value={searchQuery}
              onChange={(e) => onSearchChange(e.target.value)}
              placeholder="搜索发件人、主题、正文或验证码..."
              className="h-8 w-full rounded-lg border border-zinc-200/90 bg-zinc-50/80 pr-14 pl-8 text-xs text-zinc-900 placeholder-zinc-400 transition-colors focus:border-zinc-400 focus:bg-white focus:outline-none dark:border-zinc-800 dark:bg-zinc-950/70 dark:text-zinc-100 dark:placeholder-zinc-500 dark:focus:border-zinc-600 dark:focus:bg-zinc-950"
            />
            {searchQuery ? (
              <button
                type="button"
                onClick={() => onSearchChange("")}
                title="清空搜索"
                className="absolute right-2 inline-flex h-5 w-5 items-center justify-center rounded text-zinc-400 hover:bg-zinc-200/70 hover:text-zinc-700 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
              >
                <X className="h-3 w-3" />
              </button>
            ) : (
              <kbd className="pointer-events-none absolute right-2 rounded border border-zinc-200/90 bg-white px-1.5 py-0.5 font-mono text-[10px] text-zinc-400 dark:border-zinc-700/80 dark:bg-zinc-900 dark:text-zinc-500">
                Ctrl K
              </kbd>
            )}
          </div>

          <div className="flex items-center justify-between gap-2">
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
                    className={`shrink-0 rounded-full px-2.5 py-0.5 text-[11px] font-medium transition-colors ${
                      active
                        ? "bg-zinc-900 text-white dark:bg-zinc-100 dark:text-zinc-950"
                        : "text-zinc-500 hover:bg-zinc-100 hover:text-zinc-800 dark:text-zinc-400 dark:hover:bg-zinc-800/80 dark:hover:text-zinc-200"
                    }`}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>

            {selectedAccount?.email && (
              <span className="hidden truncate font-mono text-[10px] text-zinc-400 sm:inline dark:text-zinc-500">
                {selectedAccount.email}
              </span>
            )}
          </div>
        </div>

        {/* Sync Error Diagnostic Banner */}
        {firstFailure && (
          <div className="shrink-0 border-b border-red-200/80 bg-red-50/85 px-3 py-2 dark:border-red-500/20 dark:bg-red-500/10">
            <div className="flex items-start gap-2">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-red-600 dark:text-red-400" />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-1.5 text-[11.5px]">
                  <span className="font-semibold text-red-900 dark:text-red-200">
                    {firstFailure.account.label} 同步失败
                  </span>
                  {failingAccounts.length > 1 && (
                    <span className="rounded-full bg-red-200/80 px-1.5 py-0.25 text-[10px] font-medium text-red-800 dark:bg-red-500/25 dark:text-red-200">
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
                <div className="mt-1.5 flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => onRetryAccount(firstFailure.account.id)}
                    disabled={isRetryingFirst || !firstFailure.account.enabled}
                    className="inline-flex h-6 items-center gap-1 rounded-md border border-red-300/80 bg-white px-2 text-[11px] font-medium text-red-700 transition-colors hover:bg-red-50 disabled:opacity-50 dark:border-red-500/35 dark:bg-red-950/40 dark:text-red-200 dark:hover:bg-red-950/70"
                  >
                    <RefreshCw
                      className={`h-3 w-3 ${isRetryingFirst ? "animate-spin" : ""}`}
                    />
                    <span>立即重试</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => onEditAccount(firstFailure.account)}
                    className="inline-flex h-6 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-red-700/90 transition-colors hover:bg-red-100/80 dark:text-red-300 dark:hover:bg-red-500/20"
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
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl border border-zinc-200/80 bg-zinc-50 text-zinc-700 shadow-2xs dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200">
                <Inbox className="h-5 w-5" />
              </div>
              <h3 className="mt-4 text-sm font-semibold text-zinc-900 dark:text-zinc-100">
                开始聚合你的邮箱
              </h3>
              <p className="mt-1.5 text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
                所有凭据仅使用 Windows DPAPI 加密存储在本地，直连官方 IMAP
                服务器，自动提取登录验证码。
              </p>

              <button
                type="button"
                onClick={() => onAddAccountWithPreset()}
                className="mt-5 inline-flex h-9 items-center gap-1.5 rounded-lg bg-zinc-900 px-4 text-xs font-medium text-white shadow-xs transition-colors hover:bg-zinc-800 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>添加第一个邮箱</span>
              </button>

              <div className="mt-6 w-full border-t border-zinc-200/70 pt-5 dark:border-zinc-800/70">
                <p className="mb-2.5 text-[11px] font-medium text-zinc-400 dark:text-zinc-500">
                  快速选择邮箱服务商
                </p>
                <div className="flex flex-wrap justify-center gap-1.5">
                  {QUICK_PROVIDERS.map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      onClick={() => onAddAccountWithPreset(p.id)}
                      className="inline-flex items-center gap-1.5 rounded-md border border-zinc-200/90 bg-zinc-50/70 px-2.5 py-1 text-[11px] font-medium text-zinc-700 transition-colors hover:border-zinc-300 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-zinc-700 dark:hover:bg-zinc-800"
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
            <div className="divide-y divide-zinc-100 dark:divide-zinc-800/60">
              {[0, 1, 2, 3, 4].map((idx) => (
                <div key={idx} className="space-y-2 px-4 py-3.5">
                  <div className="flex items-center justify-between">
                    <div className="h-3 w-28 animate-pulse rounded bg-zinc-200/70 dark:bg-zinc-800" />
                    <div className="h-3 w-12 animate-pulse rounded bg-zinc-200/60 dark:bg-zinc-800/80" />
                  </div>
                  <div className="h-3.5 w-3/4 animate-pulse rounded bg-zinc-200/80 dark:bg-zinc-800" />
                  <div className="h-3 w-full animate-pulse rounded bg-zinc-100 dark:bg-zinc-800/50" />
                </div>
              ))}
            </div>
          ) : messages.length === 0 ? (
            /* Zero Matching Messages Empty State */
            <div className="flex h-full flex-col items-center justify-center px-6 py-8 text-center">
              <div
                className={`flex h-11 w-11 items-center justify-center rounded-xl border ${
                  !hasActiveFilter && quickView === "starred"
                    ? "border-amber-200/80 bg-amber-50/80 text-amber-500 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-400"
                    : !hasActiveFilter && quickView === "unread"
                      ? "border-emerald-200/80 bg-emerald-50/80 text-emerald-600 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-400"
                      : "border-zinc-200/80 bg-zinc-50 text-zinc-400 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-500"
                }`}
              >
                {hasActiveFilter && activeCategory === "otp" ? (
                  <KeyRound className="h-5 w-5" />
                ) : !hasActiveFilter && quickView === "starred" ? (
                  <Star className="h-5 w-5" />
                ) : !hasActiveFilter && quickView === "unread" ? (
                  <CheckCircle2 className="h-5 w-5" />
                ) : (
                  <Inbox className="h-5 w-5" />
                )}
              </div>
              <p className="mt-3 text-sm font-medium text-zinc-800 dark:text-zinc-200">
                {hasActiveFilter
                  ? "没有匹配的邮件"
                  : quickView === "starred"
                    ? "暂无星标邮件"
                    : quickView === "unread"
                      ? "太棒了，所有邮件均已阅读 ✓"
                      : `${folderLabel}暂时为空`}
              </p>
              <p className="mt-1 max-w-[260px] text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
                {hasActiveFilter
                  ? "尝试更换关键词或清除筛选条件"
                  : quickView === "starred"
                    ? "给重要邮件加星标（如激活码、账单、恢复码），本地将永久保留且不会被自动清理。"
                    : quickView === "unread"
                      ? "当前范围下没有未读邮件，点击下方可检查新邮件"
                      : "点击下方按钮立即拉取最新邮件"}
              </p>
              <div className="mt-4 flex items-center gap-2">
                {hasActiveFilter && (
                  <button
                    type="button"
                    onClick={onClearFilters}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-3 text-xs font-medium text-zinc-700 transition-colors hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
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
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg bg-zinc-900 px-3 text-xs font-medium text-white transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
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
            <div className="divide-y divide-zinc-200/60 dark:divide-zinc-800/60">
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

                return (
                  <div
                    key={msg.id}
                    role="button"
                    tabIndex={0}
                    onClick={() => onSelectMessage(msg)}
                    onKeyDown={(e) => {
                      if (e.key === "Enter" || e.key === " ") {
                        e.preventDefault();
                        onSelectMessage(msg);
                      }
                    }}
                    className={`group relative cursor-pointer px-3.5 py-3 text-left transition-colors ${
                      isSelected
                        ? "bg-blue-50/75 dark:bg-blue-500/10"
                        : "hover:bg-zinc-50/95 dark:hover:bg-zinc-800/45"
                    }`}
                  >
                    {/* Active Selected Indicator or Unread Security Left Accent */}
                    {isSelected ? (
                      <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-blue-600 dark:bg-blue-400" />
                    ) : isSecurityUnread ? (
                      <span className="absolute inset-y-2 left-0 w-[2.5px] rounded-r-full bg-amber-400/85 dark:bg-amber-400/75" />
                    ) : null}

                    {/* Row 1: Unread dot + Sender + Star + Timestamp */}
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex min-w-0 items-center gap-1.5">
                        {isUnread && (
                          <span
                            className="h-1.5 w-1.5 shrink-0 rounded-full bg-blue-600 dark:bg-blue-400"
                            aria-label="未读"
                          />
                        )}
                        <span
                          className={`truncate text-[13px] leading-snug ${
                            isUnread
                              ? "font-semibold text-zinc-950 dark:text-zinc-50"
                              : "font-medium text-zinc-700 dark:text-zinc-300"
                          }`}
                        >
                          {senderLabel}
                        </span>
                      </div>

                      <div className="flex shrink-0 items-center gap-1">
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
                          className={`inline-flex h-5 w-5 items-center justify-center rounded transition-all ${
                            msg.isStarred
                              ? "text-amber-500 opacity-100 hover:bg-amber-500/10 dark:text-amber-400"
                              : "text-zinc-400 opacity-0 group-hover:opacity-100 focus-visible:opacity-100 hover:bg-zinc-200/70 hover:text-amber-500 dark:text-zinc-500 dark:hover:bg-zinc-800 dark:hover:text-amber-400"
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
                        <span className="font-mono text-[11px] tabular-nums text-zinc-400 dark:text-zinc-500">
                          {formatRelativeTime(msg.dateTs)}
                        </span>
                      </div>
                    </div>

                    {/* Row 2: Subject */}
                    <div
                      className={`mt-1 truncate text-[13px] leading-snug ${
                        isUnread
                          ? "font-medium text-zinc-900 dark:text-zinc-100"
                          : "text-zinc-600 dark:text-zinc-400"
                      }`}
                    >
                      {msg.subject.trim() || "(无主题)"}
                    </div>

                    {/* Row 3: Snippet */}
                    {msg.snippet.trim() && (
                      <p className="mt-1 truncate text-xs leading-relaxed text-zinc-500 dark:text-zinc-500">
                        {msg.snippet}
                      </p>
                    )}

                    {/* Row 4: Account Badge + Smart Category Cues + Freshness-Aware OTP Pill */}
                    <div className="mt-2 flex flex-wrap items-center justify-between gap-1.5">
                      <div className="flex min-w-0 flex-wrap items-center gap-1.5">
                        <span className="inline-flex max-w-[125px] items-center gap-1.5 rounded-md border border-zinc-200/75 bg-zinc-50/90 px-1.5 py-0.5 text-[10px] font-medium text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900/90 dark:text-zinc-400">
                          <span
                            className="h-1.5 w-1.5 shrink-0 rounded-full"
                            style={{ backgroundColor: msg.accountColor }}
                          />
                          <span className="truncate">{msg.accountLabel}</span>
                        </span>

                        {quickView !== "folder" && msg.folder !== "inbox" && (
                          <span className="inline-flex items-center rounded-md border border-zinc-200/70 bg-zinc-100/75 px-1.5 py-0.5 text-[10px] font-medium text-zinc-500 dark:border-zinc-800 dark:bg-zinc-800/80 dark:text-zinc-400">
                            {FOLDER_META[msg.folder].shortLabel}
                          </span>
                        )}

                        {msg.category === "security" && (
                          <span className="inline-flex items-center gap-1 rounded-md border border-amber-200/80 bg-amber-50/90 px-1.5 py-0.5 text-[10px] font-medium text-amber-700 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-300">
                            <ShieldAlert className="h-2.5 w-2.5 shrink-0" />
                            <span>安全提醒</span>
                          </span>
                        )}

                        {msg.category === "billing" && (
                          <span className="inline-flex items-center gap-1 rounded-md border border-violet-200/80 bg-violet-50/90 px-1.5 py-0.5 text-[10px] font-medium text-violet-700 dark:border-violet-500/25 dark:bg-violet-500/10 dark:text-violet-300">
                            <Receipt className="h-2.5 w-2.5 shrink-0" />
                            <span>账单</span>
                          </span>
                        )}

                        {msg.category === "order" && (
                          <span className="inline-flex items-center gap-1 rounded-md border border-sky-200/80 bg-sky-50/90 px-1.5 py-0.5 text-[10px] font-medium text-sky-700 dark:border-sky-500/25 dark:bg-sky-500/10 dark:text-sky-300">
                            <Package className="h-2.5 w-2.5 shrink-0" />
                            <span>物流/订单</span>
                          </span>
                        )}

                        {msg.hasActionLink && !msg.otpCode && (
                          <span className="inline-flex items-center gap-1 rounded-md border border-blue-200/80 bg-blue-50/90 px-1.5 py-0.5 text-[10px] font-medium text-blue-700 dark:border-blue-500/25 dark:bg-blue-500/10 dark:text-blue-300">
                            <Link2 className="h-2.5 w-2.5 shrink-0" />
                            <span>验证链接</span>
                          </span>
                        )}
                      </div>

                      {msg.otpCode && (
                        <div
                          onClick={(e) => e.stopPropagation()}
                          className={`inline-flex items-center gap-1.5 rounded-md border py-0.5 pr-1 pl-2 shadow-2xs transition-colors ${
                            freshOtp
                              ? "border-emerald-300 bg-emerald-50 text-emerald-800 dark:border-emerald-500/40 dark:bg-emerald-500/15 dark:text-emerald-200"
                              : "border-zinc-200 bg-zinc-100/80 text-zinc-600 dark:border-zinc-700/80 dark:bg-zinc-800/80 dark:text-zinc-400"
                          }`}
                        >
                          {freshOtp && (
                            <span className="inline-flex items-center gap-1 text-[10px] font-semibold text-emerald-700 dark:text-emerald-300">
                              <span className="relative flex h-1.5 w-1.5">
                                <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-emerald-400 opacity-75" />
                                <span className="relative inline-flex h-1.5 w-1.5 rounded-full bg-emerald-500" />
                              </span>
                              <span>新</span>
                            </span>
                          )}
                          <span
                            className={`font-mono text-[12px] tracking-wider tabular-nums ${
                              freshOtp
                                ? "font-semibold text-emerald-800 dark:text-emerald-200"
                                : "font-medium text-zinc-600 dark:text-zinc-400"
                            }`}
                          >
                            {formatOtpDisplay(msg.otpCode)}
                          </span>
                          <button
                            type="button"
                            onClick={(e) =>
                              void handleCardCopy(e, msg.id, msg.otpCode!)
                            }
                            className={`inline-flex items-center gap-1 rounded px-1.5 py-0.5 text-[11px] font-medium transition-colors ${
                              isCopied
                                ? "bg-emerald-600 text-white dark:bg-emerald-500 dark:text-zinc-950"
                                : freshOtp
                                  ? "bg-emerald-600/12 text-emerald-800 hover:bg-emerald-600 hover:text-white dark:bg-emerald-400/15 dark:text-emerald-200 dark:hover:bg-emerald-400 dark:hover:text-zinc-950"
                                  : "bg-zinc-200/75 text-zinc-600 hover:bg-zinc-300/80 hover:text-zinc-900 dark:bg-zinc-700/70 dark:text-zinc-300 dark:hover:bg-zinc-600 dark:hover:text-zinc-100"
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
                      )}
                    </div>
                  </div>
                );
              })}

              {/* Pagination Footer */}
              <div className="flex items-center justify-center px-4 py-3">
                {hasMore ? (
                  <button
                    type="button"
                    onClick={onLoadMore}
                    disabled={isLoadingMore}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200/90 bg-zinc-50/80 px-4 text-xs font-medium text-zinc-700 transition-colors hover:bg-zinc-100 disabled:opacity-55 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                  >
                    {isLoadingMore && (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    )}
                    <span>{isLoadingMore ? "正在加载更多..." : "加载更多"}</span>
                  </button>
                ) : (
                  <span className="text-[11px] text-zinc-400 dark:text-zinc-500">
                    已显示全部 {messages.length} 封邮件
                  </span>
                )}
              </div>
            </div>
          )}
        </div>
      </section>
    );
  }
);
