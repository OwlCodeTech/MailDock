import { forwardRef, useEffect, useRef, useState } from "react";
import {
  Check,
  CheckCheck,
  Copy,
  Inbox,
  KeyRound,
  Plus,
  RefreshCw,
  Search,
  Sparkles,
  X,
} from "lucide-react";
import { formatOtpDisplay, formatRelativeTime } from "../lib/format";
import type {
  AccountSummary,
  MessageSummary,
  ProviderKind,
  ViewScope,
} from "../types";

interface MessageListProps {
  accounts: AccountSummary[];
  messages: MessageSummary[];
  viewScope: ViewScope;
  selectedMessageId: string | null;
  searchQuery: string;
  otpOnlyChip: boolean;
  isLoading: boolean;
  isSyncing: boolean;
  onSearchChange: (value: string) => void;
  onToggleOtpOnlyChip: () => void;
  onSelectMessage: (message: MessageSummary) => void;
  onMarkAllRead: () => void;
  onCopyOtp: (code: string) => Promise<void>;
  onAddAccountWithPreset: (provider?: ProviderKind) => void;
  onRefresh: () => void;
  onClearFilters: () => void;
}

const QUICK_PROVIDERS: { id: ProviderKind; label: string; dot: string }[] = [
  { id: "gmail", label: "Gmail", dot: "#EF4444" },
  { id: "qq", label: "QQ 邮箱", dot: "#3B82F6" },
  { id: "163", label: "163 邮箱", dot: "#10B981" },
  { id: "outlook", label: "Outlook", dot: "#6366F1" },
  { id: "custom", label: "自定义 IMAP", dot: "#8B5CF6" },
];

export const MessageList = forwardRef<HTMLInputElement, MessageListProps>(
  function MessageList(
    {
      accounts,
      messages,
      viewScope,
      selectedMessageId,
      searchQuery,
      otpOnlyChip,
      isLoading,
      isSyncing,
      onSearchChange,
      onToggleOtpOnlyChip,
      onSelectMessage,
      onMarkAllRead,
      onCopyOtp,
      onAddAccountWithPreset,
      onRefresh,
      onClearFilters,
    },
    searchInputRef
  ) {
    const [copiedId, setCopiedId] = useState<string | null>(null);
    const copyTimerRef = useRef<number | null>(null);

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

    const scopeTitle =
      viewScope.kind === "otp"
        ? "验证码快览"
        : selectedAccount
          ? selectedAccount.label
          : "全部收件箱";

    const hasUnreadInList = messages.some((m) => !m.isReadLocal);
    const effectiveOtpOnly = viewScope.kind === "otp" || otpOnlyChip;
    const hasActiveFilter =
      searchQuery.trim().length > 0 ||
      (viewScope.kind !== "otp" && otpOnlyChip);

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

    return (
      <section className="flex h-full w-[364px] shrink-0 flex-col border-r border-zinc-200/80 bg-white dark:border-zinc-800/80 dark:bg-zinc-900/60">
        {/* Pane Header */}
        <div className="flex h-13 shrink-0 items-center justify-between border-b border-zinc-200/70 px-4 dark:border-zinc-800/70">
          <div className="flex min-w-0 items-center gap-2">
            {selectedAccount && (
              <span
                className="h-2.5 w-2.5 shrink-0 rounded-full"
                style={{ backgroundColor: selectedAccount.color }}
              />
            )}
            {viewScope.kind === "otp" && (
              <KeyRound className="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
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
            className="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-40 dark:text-zinc-400 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
          >
            <CheckCheck className="h-3.5 w-3.5" />
            <span>全部已读</span>
          </button>
        </div>

        {/* Search & Quick Filter Bar */}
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
            <button
              type="button"
              onClick={onToggleOtpOnlyChip}
              disabled={viewScope.kind === "otp"}
              className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[11px] font-medium transition-colors ${
                effectiveOtpOnly
                  ? "border-emerald-300/80 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300"
                  : "border-zinc-200/80 bg-zinc-50 text-zinc-600 hover:border-zinc-300 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400 dark:hover:border-zinc-700 dark:hover:text-zinc-200"
              } ${viewScope.kind === "otp" ? "cursor-default" : ""}`}
            >
              <Sparkles className="h-3 w-3" />
              <span>仅看验证码</span>
            </button>

            {selectedAccount?.email && (
              <span className="truncate font-mono text-[10px] text-zinc-400 dark:text-zinc-500">
                {selectedAccount.email}
              </span>
            )}
          </div>
        </div>

        {/* Scrollable Message List */}
        <div className="min-h-0 flex-1 overflow-y-auto">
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
              <div className="flex h-11 w-11 items-center justify-center rounded-xl border border-zinc-200/80 bg-zinc-50 text-zinc-400 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-500">
                {effectiveOtpOnly ? (
                  <KeyRound className="h-5 w-5" />
                ) : (
                  <Inbox className="h-5 w-5" />
                )}
              </div>
              <p className="mt-3 text-sm font-medium text-zinc-800 dark:text-zinc-200">
                {hasActiveFilter
                  ? "没有匹配的邮件"
                  : viewScope.kind === "otp"
                    ? "暂无验证码邮件"
                    : "收件箱暂时为空"}
              </p>
              <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400">
                {hasActiveFilter
                  ? "尝试更换关键词或清除筛选条件"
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
              </div>
            </div>
          ) : (
            <div className="divide-y divide-zinc-200/60 dark:divide-zinc-800/60">
              {messages.map((msg) => {
                const isSelected = msg.id === selectedMessageId;
                const isUnread = !msg.isReadLocal;
                const senderLabel = msg.fromName.trim() || msg.fromEmail;
                const isCopied = copiedId === msg.id;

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
                    {/* Active Left Indicator */}
                    {isSelected && (
                      <span className="absolute inset-y-1.5 left-0 w-[3px] rounded-r-full bg-blue-600 dark:bg-blue-400" />
                    )}

                    {/* Row 1: Unread dot + Sender + Timestamp */}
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

                      <span className="shrink-0 font-mono text-[11px] tabular-nums text-zinc-400 dark:text-zinc-500">
                        {formatRelativeTime(msg.dateTs)}
                      </span>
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

                    {/* Row 4: Account Badge + Smart OTP Pill */}
                    <div className="mt-2 flex items-center justify-between gap-2">
                      <span className="inline-flex max-w-[130px] items-center gap-1.5 rounded-md border border-zinc-200/75 bg-zinc-50/90 px-1.5 py-0.5 text-[10px] font-medium text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900/90 dark:text-zinc-400">
                        <span
                          className="h-1.5 w-1.5 shrink-0 rounded-full"
                          style={{ backgroundColor: msg.accountColor }}
                        />
                        <span className="truncate">{msg.accountLabel}</span>
                      </span>

                      {msg.otpCode && (
                        <div
                          onClick={(e) => e.stopPropagation()}
                          className="inline-flex items-center gap-1.5 rounded-md border border-emerald-300/80 bg-emerald-50/95 py-0.5 pr-1 pl-2 shadow-2xs dark:border-emerald-500/35 dark:bg-emerald-500/15"
                        >
                          <span className="font-mono text-[12px] font-semibold tracking-wider tabular-nums text-emerald-800 dark:text-emerald-200">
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
                                : "bg-emerald-600/12 text-emerald-800 hover:bg-emerald-600 hover:text-white dark:bg-emerald-400/15 dark:text-emerald-200 dark:hover:bg-emerald-400 dark:hover:text-zinc-950"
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
            </div>
          )}
        </div>
      </section>
    );
  }
);
