import { useEffect, useRef, useState } from "react";
import {
  AlertTriangle,
  Check,
  CheckCircle2,
  Code2,
  Copy,
  Download,
  ExternalLink,
  File,
  FileArchive,
  FileText,
  Film,
  FolderOpen,
  Forward,
  Image as ImageIcon,
  KeyRound,
  Link2,
  Loader2,
  Lock,
  Mail,
  MailOpen,
  Moon,
  Music,
  Paperclip,
  RefreshCw,
  Reply,
  ReplyAll,
  RotateCcw,
  Star,
  Sun,
  Trash2,
  X,
} from "lucide-react";
import { extractRecipientAlias } from "../lib/alias";
import {
  ATTACHMENT_KIND_META,
  formatByteSize,
  formatFullDateTime,
  formatOtpDisplay,
  isOtpFresh,
} from "../lib/format";
import { copyToClipboard } from "../lib/tauri";
import type {
  AttachmentFileKind,
  MessageDetail,
  MessageSummary,
} from "../types";

interface MessageReaderProps {
  detail: MessageDetail | null;
  aliasDomains: string[];
  isLoading: boolean;
  isLoadingImages: boolean;
  isDarkTheme: boolean;
  useDarkReader: boolean;
  error: string | null;
  onRetry: () => void;
  onLoadRemoteImages: () => void;
  onAlwaysLoadRemoteImages: () => void;
  onToggleDarkReader: () => void;
  onToggleRead: (messageId: string, nextIsRead: boolean) => void;
  onToggleStar: (messageId: string, nextStarred: boolean) => void;
  onReply: (detail: MessageDetail) => void;
  onReplyAll: (detail: MessageDetail) => void;
  onForward: (detail: MessageDetail) => void;
  onDelete: (detail: MessageDetail) => void;
  onRestoreMessage?: (message: MessageSummary) => void;
  onClose: () => void;
  onCopyOtp: (code: string) => Promise<void>;
  onOpenExternalUrl: (url: string) => Promise<void>;
  onDownloadAttachment: (attachmentId: string) => Promise<void>;
  onOpenLocalAttachment: (attachmentId: string) => Promise<void>;
  onRevealLocalAttachment: (attachmentId: string) => Promise<void>;
  onDeleteLocalAttachment: (attachmentId: string) => Promise<void>;
}

function AttachmentKindIcon({ kind }: { kind: AttachmentFileKind }) {
  switch (kind) {
    case "image":
      return (
        <ImageIcon className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
      );
    case "document":
      return (
        <FileText className="h-3.5 w-3.5 text-[var(--accent-soft-fg)]" />
      );
    case "archive":
      return (
        <FileArchive className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400" />
      );
    case "video":
      return (
        <Film className="h-3.5 w-3.5 text-violet-600 dark:text-violet-400" />
      );
    case "audio":
      return (
        <Music className="h-3.5 w-3.5 text-pink-600 dark:text-pink-400" />
      );
    default:
      return <File className="h-3.5 w-3.5 text-[var(--text-muted)]" />;
  }
}

export function MessageReader({
  detail,
  aliasDomains,
  isLoading,
  isLoadingImages,
  isDarkTheme,
  useDarkReader,
  error,
  onRetry,
  onLoadRemoteImages,
  onAlwaysLoadRemoteImages,
  onToggleDarkReader,
  onToggleRead,
  onToggleStar,
  onReply,
  onReplyAll,
  onForward,
  onDelete,
  onRestoreMessage,
  onClose,
  onCopyOtp,
  onOpenExternalUrl,
  onDownloadAttachment,
  onOpenLocalAttachment,
  onRevealLocalAttachment,
  onDeleteLocalAttachment,
}: MessageReaderProps) {
  const [viewMode, setViewMode] = useState<"html" | "text">("html");
  const [copiedOtp, setCopiedOtp] = useState(false);
  const [copiedAlias, setCopiedAlias] = useState(false);
  const [openingUrl, setOpeningUrl] = useState<string | null>(null);
  const [busyAttachments, setBusyAttachments] = useState<
    Record<string, "downloading" | "opening" | "revealing" | "deleting">
  >({});
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const copyTimerRef = useRef<number | null>(null);
  const aliasCopyTimerRef = useRef<number | null>(null);

  useEffect(() => {
    const interval = window.setInterval(() => {
      setNowMs(Date.now());
    }, 30_000);
    return () => window.clearInterval(interval);
  }, []);

  useEffect(() => {
    if (detail) {
      setViewMode(detail.sanitizedHtml ? "html" : "text");
      setCopiedOtp(false);
      setCopiedAlias(false);
    }
  }, [detail?.summary.id, detail?.sanitizedHtml]);

  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
      if (aliasCopyTimerRef.current !== null) {
        window.clearTimeout(aliasCopyTimerRef.current);
      }
    };
  }, []);

  const handleCopyRecipientAlias = async (alias: string) => {
    try {
      await copyToClipboard(alias);
      setCopiedAlias(true);
      if (aliasCopyTimerRef.current !== null) {
        window.clearTimeout(aliasCopyTimerRef.current);
      }
      aliasCopyTimerRef.current = window.setTimeout(() => {
        setCopiedAlias(false);
      }, 1800);
    } catch {
      // Clipboard unavailable; ignore silently
    }
  };

  const handleCopyHeroOtp = async (code: string) => {
    try {
      await onCopyOtp(code);
      setCopiedOtp(true);
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
      copyTimerRef.current = window.setTimeout(() => {
        setCopiedOtp(false);
      }, 2000);
    } catch {
      // Error toast handled in parent
    }
  };

  const handleOpenLink = async (url: string) => {
    setOpeningUrl(url);
    try {
      await onOpenExternalUrl(url);
    } finally {
      setOpeningUrl((current) => (current === url ? null : current));
    }
  };

  const runAttachmentAction = async (
    attachmentId: string,
    kind: "downloading" | "opening" | "revealing" | "deleting",
    action: () => Promise<void>
  ) => {
    setBusyAttachments((prev) => ({ ...prev, [attachmentId]: kind }));
    try {
      await action();
    } finally {
      setBusyAttachments((prev) => {
        const next = { ...prev };
        delete next[attachmentId];
        return next;
      });
    }
  };

  if (isLoading && !detail) {
    return (
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-[var(--surface-reader)]">
        <Loader2 className="h-5 w-5 animate-spin text-[var(--text-faint)]" />
        <p className="mt-2.5 text-xs text-[var(--text-muted)]">
          正在加载邮件正文...
        </p>
      </main>
    );
  }

  if (error && !detail) {
    return (
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-[var(--surface-reader)] px-8 text-center">
        <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-red-500/10 text-red-600 dark:text-red-400">
          <AlertTriangle className="h-5 w-5" />
        </div>
        <h3 className="mt-3 text-sm font-semibold text-[var(--text-primary)]">
          无法加载邮件详情
        </h3>
        <p className="mt-1 max-w-md text-xs text-[var(--text-muted)]">
          {error}
        </p>
        <button
          type="button"
          onClick={onRetry}
          className="btn-surface mt-4 inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          <span>重试</span>
        </button>
      </main>
    );
  }

  if (!detail) {
    return (
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-[var(--surface-reader)] px-8 text-center select-none">
        <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-[var(--surface-subtle)] text-[var(--text-muted)]">
          <svg
            viewBox="0 0 24 24"
            fill="none"
            className="h-5 w-5"
            aria-hidden="true"
          >
            <rect
              x="3"
              y="5"
              width="18"
              height="14"
              rx="3"
              stroke="currentColor"
              strokeWidth="1.65"
            />
            <path
              d="M4.5 7.5L12 13L19.5 7.5"
              stroke="currentColor"
              strokeWidth="1.65"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
            <circle cx="17.5" cy="15.5" r="1.35" fill="currentColor" />
          </svg>
        </div>

        <h2 className="mt-3.5 text-[14.5px] font-medium tracking-tight text-[var(--text-secondary)]">
          选择一封邮件开始阅读
        </h2>

        <div className="mt-7 grid max-w-md grid-cols-2 gap-x-6 gap-y-2.5 text-[11px] text-[var(--text-muted)] sm:grid-cols-3">
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              Ctrl+N
            </kbd>
            <span>写邮件</span>
          </span>
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              Ctrl+R
            </kbd>
            <span>回复</span>
          </span>
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              Ctrl+K
            </kbd>
            <span>搜索</span>
          </span>
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              Ctrl+Shift+C
            </kbd>
            <span>复制验证码</span>
          </span>
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              S / U / Del
            </kbd>
            <span>星标 / 未读 / 删</span>
          </span>
          <span className="inline-flex items-center justify-center gap-1.5">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              ↑ / ↓
            </kbd>
            <span>切换邮件</span>
          </span>
        </div>
      </main>
    );
  }

  const { summary } = detail;
  const hasHtml = Boolean(detail.sanitizedHtml && detail.sanitizedHtml.trim());
  const senderDisplay = summary.fromName.trim()
    ? `${summary.fromName} <${summary.fromEmail}>`
    : summary.fromEmail;
  const freshOtp = summary.otpCode ? isOtpFresh(summary.dateTs, nowMs) : false;
  const isDarkSurface = isDarkTheme && useDarkReader;
  const recipientAlias = extractRecipientAlias(
    detail.toRaw || summary.toRaw,
    summary.accountEmail,
    aliasDomains
  );
  const showRawToRow =
    Boolean(detail.toRaw.trim()) &&
    (!recipientAlias || detail.toRaw.trim().toLowerCase() !== recipientAlias);

  return (
    <main className="flex h-full min-w-0 flex-1 flex-col bg-[var(--surface-reader)]">
      {/* Top Toolbar */}
      <div className="flex h-12 shrink-0 items-center justify-between gap-2 border-b border-[var(--border-hairline)] px-4">
        <div className="flex min-w-0 items-center gap-1">
          <button
            type="button"
            onClick={() => onReply(detail)}
            title="回复 (Ctrl+R)"
            className="focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <Reply className="h-3.5 w-3.5" />
            <span>回复</span>
          </button>

          <button
            type="button"
            onClick={() => onReplyAll(detail)}
            title="回复全部 (Ctrl+Shift+R)"
            className="focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <ReplyAll className="h-3.5 w-3.5" />
            <span>回复全部</span>
          </button>

          <button
            type="button"
            onClick={() => onForward(detail)}
            title="转发 (Shift+F)"
            className="focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <Forward className="h-3.5 w-3.5" />
            <span>转发</span>
          </button>

          <span className="mx-1 h-4 w-px shrink-0 bg-[var(--border-hairline)]" />

          {summary.folder === "trash" && onRestoreMessage && (
            <button
              type="button"
              onClick={() => onRestoreMessage(summary)}
              title="放回原处"
              aria-label="放回原处"
              className="focus-accent inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            >
              <RotateCcw className="h-3.5 w-3.5" />
              <span>放回原处</span>
            </button>
          )}

          <button
            type="button"
            onClick={() => onDelete(detail)}
            title={
              summary.folder === "trash" ? "彻底删除 (Del)" : "移至回收站 (Del)"
            }
            aria-label={summary.folder === "trash" ? "彻底删除" : "移至回收站"}
            className="focus-accent inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-rose-500/10 hover:text-rose-600 dark:hover:text-rose-400"
          >
            <Trash2 className="h-3.5 w-3.5" />
            <span>{summary.folder === "trash" ? "彻底删除" : "删除"}</span>
          </button>
        </div>

        <div className="flex shrink-0 items-center gap-1">
          {hasHtml && (
            <div className="inline-flex rounded-lg bg-[var(--surface-subtle)] p-0.5">
              <button
                type="button"
                onClick={() => setViewMode("html")}
                className={`inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium transition-colors duration-120 ${
                  viewMode === "html"
                    ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                    : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                }`}
              >
                <Code2 className="h-3 w-3" />
                <span>HTML</span>
              </button>
              <button
                type="button"
                onClick={() => setViewMode("text")}
                className={`inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium transition-colors duration-120 ${
                  viewMode === "text"
                    ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                    : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                }`}
              >
                <FileText className="h-3 w-3" />
                <span>纯文本</span>
              </button>
            </div>
          )}

          {hasHtml && viewMode === "html" && isDarkTheme && (
            <button
              type="button"
              onClick={onToggleDarkReader}
              title={
                useDarkReader
                  ? "当前深色阅读模式，点击切换为原始白底"
                  : "当前原始白底，点击切换为深色阅读模式"
              }
              className="focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-[11.5px] font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            >
              {useDarkReader ? (
                <>
                  <Moon className="h-3.5 w-3.5 text-[var(--accent-soft-fg)]" />
                  <span>深色阅读</span>
                </>
              ) : (
                <>
                  <Sun className="h-3.5 w-3.5 text-amber-500" />
                  <span>原始白底</span>
                </>
              )}
            </button>
          )}

          <button
            type="button"
            onClick={() => onToggleStar(summary.id, !summary.isStarred)}
            title="本地星标收藏（快捷键 S），免受自动清理"
            aria-pressed={summary.isStarred}
            className={`focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-xs font-medium transition-colors duration-150 ${
              summary.isStarred
                ? "bg-amber-500/12 text-amber-700 hover:bg-amber-500/20 dark:text-amber-300"
                : "text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            }`}
          >
            <Star
              className={`h-3.5 w-3.5 ${
                summary.isStarred
                  ? "fill-amber-400 text-amber-500 dark:fill-amber-400 dark:text-amber-400"
                  : ""
              }`}
            />
            <span>{summary.isStarred ? "已星标" : "星标"}</span>
          </button>

          <button
            type="button"
            onClick={() => onToggleRead(summary.id, !summary.isReadLocal)}
            title={
              summary.isReadLocal ? "标记为未读 (U)" : "标记为已读 (U)"
            }
            className="focus-accent inline-flex h-7 items-center gap-1.5 rounded-md px-2 text-xs font-medium text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            {summary.isReadLocal ? (
              <>
                <Mail className="h-3.5 w-3.5" />
                <span>标为未读</span>
              </>
            ) : (
              <>
                <MailOpen className="h-3.5 w-3.5" />
                <span>标为已读</span>
              </>
            )}
          </button>

          <span className="mx-0.5 h-4 w-px shrink-0 bg-[var(--border-hairline)]" />

          <button
            type="button"
            onClick={onClose}
            title="关闭阅读页 (Esc)"
            aria-label="关闭阅读页"
            className="focus-accent inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      </div>

      {/* Editorial Content Column */}
      <div className="flex min-h-0 flex-1 flex-col overflow-hidden px-6 pt-5 pb-5">
        {/* Pinned Verification Code Hero Strip (Calm, zero animate-ping) */}
        {summary.otpCode && (
          <div
            className={`mb-4 flex shrink-0 flex-wrap items-center justify-between gap-3 rounded-xl border px-4 py-3 transition-colors duration-150 ${
              freshOtp
                ? "border-[var(--accent-border)] bg-[var(--accent-soft)]"
                : "border-[var(--border-hairline)] bg-[var(--surface-subtle)]"
            }`}
          >
            <div className="flex items-center gap-3">
              <div
                className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${
                  freshOtp
                    ? "bg-[var(--accent)]/15 text-[var(--accent-soft-fg)]"
                    : "bg-[var(--surface-subtle-hover)] text-[var(--text-muted)]"
                }`}
              >
                <KeyRound className="h-4 w-4" />
              </div>
              <div>
                <div
                  className={`text-[11px] font-medium ${
                    freshOtp
                      ? "text-[var(--accent-soft-fg)]"
                      : "text-[var(--text-muted)]"
                  }`}
                >
                  {freshOtp ? "刚刚收到 · 验证码" : "历史验证码（可能已过期）"}
                </div>
                <div
                  className={`mt-1 font-mono text-2xl leading-none font-semibold tracking-[0.14em] tabular-nums select-all ${
                    freshOtp
                      ? "text-[var(--text-primary)]"
                      : "text-[var(--text-secondary)]"
                  }`}
                >
                  {formatOtpDisplay(summary.otpCode)}
                </div>
              </div>
            </div>

            <button
              type="button"
              onClick={() => void handleCopyHeroOtp(summary.otpCode!)}
              className={`inline-flex h-8.5 items-center gap-1.5 rounded-lg px-3.5 text-xs font-medium transition-colors duration-150 ${
                copiedOtp || freshOtp
                  ? "btn-accent"
                  : "btn-surface"
              }`}
            >
              {copiedOtp ? (
                <>
                  <Check className="h-3.5 w-3.5" />
                  <span>已复制</span>
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  <span>复制验证码</span>
                </>
              )}
            </button>
          </div>
        )}

        {/* Email Metadata Header */}
        <div className="shrink-0 border-b border-[var(--border-hairline)] pb-4">
          <h1 className="text-[19px] leading-snug font-semibold tracking-tight text-[var(--text-primary)] select-text">
            {summary.subject.trim() || "(无主题)"}
          </h1>

          <div className="mt-2.5 flex flex-wrap items-start justify-between gap-x-4 gap-y-1.5 text-xs">
            <div className="min-w-0 space-y-1">
              <div className="flex items-baseline gap-2.5">
                <span className="w-12 shrink-0 text-[var(--text-faint)]">
                  发件人
                </span>
                <span className="break-all font-medium text-[var(--text-primary)] select-text">
                  {senderDisplay}
                </span>
              </div>
              {recipientAlias && (
                <div className="flex items-center gap-2.5">
                  <span className="w-12 shrink-0 text-[var(--text-faint)]">
                    收件别名
                  </span>
                  <span className="inline-flex min-w-0 max-w-full items-center gap-1.5 rounded-md border border-[var(--border-hairline)] bg-[var(--surface-subtle)] py-0.5 pr-1 pl-2 text-[11.5px]">
                    <span className="break-all font-mono text-[var(--text-primary)] select-all">
                      {recipientAlias}
                    </span>
                    <button
                      type="button"
                      onClick={() =>
                        void handleCopyRecipientAlias(recipientAlias)
                      }
                      title="复制收件别名"
                      className="inline-flex h-5 shrink-0 items-center gap-1 rounded px-1.5 text-[10.5px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                    >
                      {copiedAlias ? (
                        <>
                          <Check className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
                          <span>已复制</span>
                        </>
                      ) : (
                        <>
                          <Copy className="h-3 w-3" />
                          <span>复制</span>
                        </>
                      )}
                    </button>
                  </span>
                </div>
              )}
              {showRawToRow && (
                <div className="flex items-baseline gap-2.5">
                  <span className="w-12 shrink-0 text-[var(--text-faint)]">
                    收件人
                  </span>
                  <span className="break-all text-[var(--text-secondary)] select-text">
                    {detail.toRaw}
                  </span>
                </div>
              )}
            </div>

            <div className="shrink-0 font-mono text-[11px] tabular-nums text-[var(--text-muted)]">
              {formatFullDateTime(summary.dateTs)}
            </div>
          </div>
        </div>

        {/* Attachments Strip (Flat hairline-divided list, no box-in-box clutter) */}
        {detail.attachments.length > 0 && (
          <div className="mt-3.5 shrink-0 overflow-hidden rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/75">
            <div className="flex items-center gap-1.5 border-b border-[var(--border-hairline)] px-3.5 py-2 text-xs font-medium text-[var(--text-secondary)]">
              <Paperclip className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)]" />
              <span>附件 ({detail.attachments.length})</span>
            </div>

            <div className="max-h-40 divide-y divide-[var(--border-hairline)] overflow-y-auto">
              {detail.attachments.map((att) => {
                const kindMeta = ATTACHMENT_KIND_META[att.fileKind];
                const isDownloaded = Boolean(att.localPath);
                const busy = busyAttachments[att.id];

                return (
                  <div
                    key={att.id}
                    className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2 transition-colors duration-120 hover:bg-[var(--surface-hover)]"
                  >
                    <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2">
                      <AttachmentKindIcon kind={att.fileKind} />
                      <span
                        title={att.filename}
                        className="max-w-[260px] truncate text-xs font-medium text-[var(--text-primary)]"
                      >
                        {att.filename}
                      </span>
                      <span className="text-[10.5px] text-[var(--text-muted)]">
                        {kindMeta.label}
                      </span>
                      <span className="shrink-0 font-mono text-[10.5px] tabular-nums text-[var(--text-faint)]">
                        {formatByteSize(att.sizeBytes)}
                      </span>
                      {isDownloaded && (
                        <span className="inline-flex shrink-0 items-center gap-0.5 text-[10.5px] font-medium text-emerald-700 dark:text-emerald-400">
                          <CheckCircle2 className="h-3 w-3" />
                          <span>已下载</span>
                        </span>
                      )}
                    </div>

                    <div className="flex shrink-0 items-center gap-1">
                      {!isDownloaded ? (
                        <button
                          type="button"
                          onClick={() =>
                            void runAttachmentAction(
                              att.id,
                              "downloading",
                              () => onDownloadAttachment(att.id)
                            )
                          }
                          disabled={Boolean(busy)}
                          className="btn-accent inline-flex h-6.5 items-center gap-1 rounded-md px-2.5 text-[11px] font-medium disabled:opacity-50"
                        >
                          {busy === "downloading" ? (
                            <Loader2 className="h-3 w-3 animate-spin" />
                          ) : (
                            <Download className="h-3 w-3" />
                          )}
                          <span>
                            {busy === "downloading" ? "下载中..." : "下载"}
                          </span>
                        </button>
                      ) : (
                        <>
                          <button
                            type="button"
                            onClick={() =>
                              void runAttachmentAction(att.id, "opening", () =>
                                onOpenLocalAttachment(att.id)
                              )
                            }
                            disabled={Boolean(busy)}
                            className="btn-accent inline-flex h-6.5 items-center gap-1 rounded-md px-2.5 text-[11px] font-medium disabled:opacity-50"
                          >
                            {busy === "opening" ? (
                              <Loader2 className="h-3 w-3 animate-spin" />
                            ) : (
                              <ExternalLink className="h-3 w-3" />
                            )}
                            <span>打开</span>
                          </button>
                          <button
                            type="button"
                            onClick={() =>
                              void runAttachmentAction(
                                att.id,
                                "revealing",
                                () => onRevealLocalAttachment(att.id)
                              )
                            }
                            disabled={Boolean(busy)}
                            title="在文件夹中显示"
                            className="inline-flex h-6.5 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
                          >
                            {busy === "revealing" ? (
                              <Loader2 className="h-3 w-3 animate-spin" />
                            ) : (
                              <FolderOpen className="h-3 w-3" />
                            )}
                            <span>显示位置</span>
                          </button>
                          <button
                            type="button"
                            onClick={() =>
                              void runAttachmentAction(
                                att.id,
                                "deleting",
                                () => onDeleteLocalAttachment(att.id)
                              )
                            }
                            disabled={Boolean(busy)}
                            title="仅删除本地缓存文件"
                            className="inline-flex h-6.5 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-[var(--text-muted)] transition-colors hover:bg-red-500/10 hover:text-red-600 disabled:opacity-50 dark:hover:text-red-400"
                          >
                            {busy === "deleting" ? (
                              <Loader2 className="h-3 w-3 animate-spin" />
                            ) : (
                              <Trash2 className="h-3 w-3" />
                            )}
                            <span>删本地</span>
                          </button>
                        </>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        )}

        {/* Magic Link Safe Confirmation Strip */}
        {detail.actionLinks.length > 0 && (
          <div className="mt-3.5 shrink-0 overflow-hidden rounded-xl border border-[var(--accent-border)] bg-[var(--accent-soft)]">
            <div className="flex items-center justify-between gap-2 border-b border-[var(--accent-border)] px-3.5 py-2">
              <div className="flex items-center gap-1.5 text-xs font-medium text-[var(--accent-soft-fg)]">
                <Link2 className="h-3.5 w-3.5 shrink-0" />
                <span>验证 / 登录链接</span>
              </div>
              <span className="text-[10.5px] text-[var(--text-muted)]">
                打开前请核对目标域名
              </span>
            </div>

            <div className="divide-y divide-[var(--accent-border)]">
              {detail.actionLinks.map((link, idx) => {
                const isOpening = openingUrl === link.url;
                return (
                  <div
                    key={`${link.url}-${idx}`}
                    className="flex flex-wrap items-center justify-between gap-2 px-3.5 py-2"
                  >
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                      <span className="truncate text-xs font-medium text-[var(--text-primary)]">
                        {link.label}
                      </span>
                      <span className="inline-flex items-center gap-1 font-mono text-[10.5px] text-[var(--accent-soft-fg)]">
                        <Lock className="h-2.5 w-2.5 shrink-0 opacity-80" />
                        <span>https://{link.domain}</span>
                      </span>
                    </div>

                    <button
                      type="button"
                      onClick={() => void handleOpenLink(link.url)}
                      disabled={isOpening}
                      className="btn-accent inline-flex h-7 shrink-0 items-center gap-1.5 rounded-md px-2.5 text-[11px] font-medium disabled:opacity-50"
                    >
                      {isOpening ? (
                        <Loader2 className="h-3 w-3 animate-spin" />
                      ) : (
                        <ExternalLink className="h-3 w-3" />
                      )}
                      <span>打开链接</span>
                    </button>
                  </div>
                );
              })}
            </div>
          </div>
        )}

        {/* Remote Tracking Image Privacy Banner */}
        {detail.hasRemoteImages &&
          !detail.remoteImagesLoaded &&
          viewMode === "html" &&
          hasHtml && (
            <div className="mt-3.5 flex shrink-0 flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-500/25 bg-amber-500/[0.08] px-3.5 py-2 text-xs text-amber-900 dark:text-amber-200">
              <div className="flex items-center gap-2">
                <Lock className="h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
                <span>已默认拦截远程图片，防止发件人追踪阅读记录。</span>
              </div>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={onLoadRemoteImages}
                  disabled={isLoadingImages}
                  className="inline-flex h-7 shrink-0 items-center gap-1.5 rounded-md border border-amber-500/30 bg-[var(--surface-elevated)] px-2.5 text-[11px] font-medium text-amber-900 transition-colors hover:bg-amber-500/15 disabled:opacity-50 dark:text-amber-100"
                >
                  {isLoadingImages ? (
                    <Loader2 className="h-3 w-3 animate-spin" />
                  ) : (
                    <ImageIcon className="h-3 w-3" />
                  )}
                  <span>加载远程图片</span>
                </button>
                <button
                  type="button"
                  onClick={onAlwaysLoadRemoteImages}
                  disabled={isLoadingImages}
                  className="inline-flex h-7 shrink-0 items-center rounded-md px-2 text-[11px] font-medium text-amber-800 transition-colors hover:bg-amber-500/15 disabled:opacity-50 dark:text-amber-200"
                >
                  以后自动加载
                </button>
              </div>
            </div>
          )}

        {/* Email Body Area */}
        <div className="mt-4 flex min-h-0 flex-1 flex-col overflow-hidden">
          {viewMode === "html" && hasHtml ? (
            <div
              className={`flex min-h-0 flex-1 flex-col overflow-hidden rounded-xl border border-[var(--border-hairline)] ${
                isDarkSurface ? "bg-[#14161a]" : "bg-white"
              }`}
            >
              <iframe
                sandbox=""
                title="邮件正文"
                srcDoc={detail.sanitizedHtml ?? ""}
                className={`w-full flex-1 border-0 ${
                  isDarkSurface ? "bg-[#14161a]" : "bg-white"
                }`}
              />
            </div>
          ) : (
            <div className="min-h-0 flex-1 overflow-y-auto rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-elevated)] p-5">
              {detail.textBody && detail.textBody.trim() ? (
                <pre className="font-sans text-[13.5px] leading-relaxed whitespace-pre-wrap break-words text-[var(--text-primary)] select-text">
                  {detail.textBody}
                </pre>
              ) : (
                <p className="text-xs text-[var(--text-faint)]">
                  此邮件没有可显示的纯文本内容。
                </p>
              )}
            </div>
          )}
        </div>
      </div>
    </main>
  );
}
