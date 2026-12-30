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
  ShieldCheck,
  Star,
  Sun,
  Trash2,
} from "lucide-react";
import {
  ATTACHMENT_KIND_META,
  FOLDER_LABELS,
  formatByteSize,
  formatFullDateTime,
  formatOtpDisplay,
  isOtpFresh,
  PROVIDER_META,
} from "../lib/format";
import type { AttachmentFileKind, MessageDetail } from "../types";

interface MessageReaderProps {
  detail: MessageDetail | null;
  isLoading: boolean;
  isLoadingImages: boolean;
  isDarkTheme: boolean;
  useDarkReader: boolean;
  error: string | null;
  onRetry: () => void;
  onLoadRemoteImages: () => void;
  onToggleDarkReader: () => void;
  onToggleRead: (messageId: string, nextIsRead: boolean) => void;
  onToggleStar: (messageId: string, nextStarred: boolean) => void;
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
      return <ImageIcon className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />;
    case "document":
      return <FileText className="h-3.5 w-3.5 text-blue-600 dark:text-blue-400" />;
    case "archive":
      return <FileArchive className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400" />;
    case "video":
      return <Film className="h-3.5 w-3.5 text-violet-600 dark:text-violet-400" />;
    case "audio":
      return <Music className="h-3.5 w-3.5 text-pink-600 dark:text-pink-400" />;
    default:
      return <File className="h-3.5 w-3.5 text-zinc-500 dark:text-zinc-400" />;
  }
}

export function MessageReader({
  detail,
  isLoading,
  isLoadingImages,
  isDarkTheme,
  useDarkReader,
  error,
  onRetry,
  onLoadRemoteImages,
  onToggleDarkReader,
  onToggleRead,
  onToggleStar,
  onCopyOtp,
  onOpenExternalUrl,
  onDownloadAttachment,
  onOpenLocalAttachment,
  onRevealLocalAttachment,
  onDeleteLocalAttachment,
}: MessageReaderProps) {
  const [viewMode, setViewMode] = useState<"html" | "text">("html");
  const [copiedOtp, setCopiedOtp] = useState(false);
  const [openingUrl, setOpeningUrl] = useState<string | null>(null);
  const [busyAttachments, setBusyAttachments] = useState<
    Record<string, "downloading" | "opening" | "revealing" | "deleting">
  >({});
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const copyTimerRef = useRef<number | null>(null);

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
    }
  }, [detail?.summary.id, detail?.sanitizedHtml]);

  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
    };
  }, []);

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
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-white dark:bg-zinc-950">
        <Loader2 className="h-5 w-5 animate-spin text-zinc-400" />
        <p className="mt-2.5 text-xs text-zinc-500 dark:text-zinc-400">
          正在加载邮件正文...
        </p>
      </main>
    );
  }

  if (error && !detail) {
    return (
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-white px-8 text-center dark:bg-zinc-950">
        <div className="flex h-11 w-11 items-center justify-center rounded-xl border border-red-200/80 bg-red-50 text-red-600 dark:border-red-500/20 dark:bg-red-500/10 dark:text-red-400">
          <AlertTriangle className="h-5 w-5" />
        </div>
        <h3 className="mt-3 text-sm font-semibold text-zinc-900 dark:text-zinc-100">
          无法加载邮件详情
        </h3>
        <p className="mt-1 max-w-md text-xs text-zinc-500 dark:text-zinc-400">
          {error}
        </p>
        <button
          type="button"
          onClick={onRetry}
          className="mt-4 inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-3 text-xs font-medium text-zinc-700 transition-colors hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          <span>重试</span>
        </button>
      </main>
    );
  }

  if (!detail) {
    return (
      <main className="flex h-full min-w-0 flex-1 flex-col items-center justify-center bg-white px-8 text-center select-none dark:bg-zinc-950">
        <div className="flex h-12 w-12 items-center justify-center rounded-2xl border border-zinc-200/80 bg-zinc-50 text-zinc-700 shadow-2xs dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200">
          <svg
            viewBox="0 0 24 24"
            fill="none"
            className="h-6 w-6"
            aria-hidden="true"
          >
            <rect
              x="3"
              y="5"
              width="18"
              height="14"
              rx="3"
              stroke="currentColor"
              strokeWidth="1.75"
            />
            <path
              d="M4.5 7.5L12 13L19.5 7.5"
              stroke="currentColor"
              strokeWidth="1.75"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
            <circle cx="17.5" cy="15.5" r="1.4" fill="currentColor" />
          </svg>
        </div>

        <h2 className="mt-4 text-[15px] font-semibold tracking-tight text-zinc-900 dark:text-zinc-100">
          选择一封邮件开始阅读
        </h2>
        <p className="mt-1.5 flex items-center gap-1.5 text-xs text-zinc-500 dark:text-zinc-400">
          <ShieldCheck className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
          <span>纯本地直连 · DPAPI 加密存储 · 沙箱隔离渲染</span>
        </p>

        <div className="mt-6 flex flex-wrap items-center justify-center gap-3 text-[11px] text-zinc-400 dark:text-zinc-500">
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              Ctrl + Shift + C
            </kbd>
            <span>复制最新验证码</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              Ctrl + R
            </kbd>
            <span>立即刷新</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              Ctrl + K
            </kbd>
            <span>快速搜索</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              ↑ / ↓
            </kbd>
            <span>切换邮件</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              S
            </kbd>
            <span>星标收藏</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-0.5 font-mono text-[10px] text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              Ctrl + B
            </kbd>
            <span>折叠侧栏</span>
          </span>
        </div>
      </main>
    );
  }

  const { summary } = detail;
  const hasHtml = Boolean(detail.sanitizedHtml && detail.sanitizedHtml.trim());
  const providerMeta = PROVIDER_META[summary.provider];
  const senderDisplay = summary.fromName.trim()
    ? `${summary.fromName} <${summary.fromEmail}>`
    : summary.fromEmail;
  const freshOtp = summary.otpCode ? isOtpFresh(summary.dateTs, nowMs) : false;
  const isDarkSurface = isDarkTheme && useDarkReader;

  return (
    <main className="flex h-full min-w-0 flex-1 flex-col bg-white dark:bg-zinc-950">
      {/* Top Toolbar */}
      <div className="flex h-13 shrink-0 items-center justify-between gap-3 border-b border-zinc-200/70 px-5 dark:border-zinc-800/70">
        <div className="flex min-w-0 items-center gap-2">
          <span className="inline-flex items-center gap-1.5 rounded-md border border-zinc-200/80 bg-zinc-50 px-2 py-0.5 text-xs font-medium text-zinc-700 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
            <span
              className="h-2 w-2 rounded-full"
              style={{ backgroundColor: summary.accountColor }}
            />
            <span className="max-w-[140px] truncate">{summary.accountLabel}</span>
          </span>
          <span className="rounded bg-zinc-100 px-1.5 py-0.5 text-[10px] font-medium text-zinc-500 dark:bg-zinc-900 dark:text-zinc-400">
            {providerMeta.shortName}
          </span>
          {summary.folder !== "inbox" && (
            <span className="rounded bg-zinc-100 px-1.5 py-0.5 text-[10px] font-medium text-zinc-500 dark:bg-zinc-900 dark:text-zinc-400">
              {FOLDER_LABELS[summary.folder]}
            </span>
          )}
        </div>

        <div className="flex shrink-0 items-center gap-2">
          {hasHtml && (
            <div className="inline-flex rounded-lg border border-zinc-200/80 bg-zinc-50 p-0.5 dark:border-zinc-800 dark:bg-zinc-900">
              <button
                type="button"
                onClick={() => setViewMode("html")}
                className={`inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium transition-colors ${
                  viewMode === "html"
                    ? "bg-white text-zinc-900 shadow-2xs dark:bg-zinc-800 dark:text-zinc-100"
                    : "text-zinc-500 hover:text-zinc-800 dark:text-zinc-400 dark:hover:text-zinc-200"
                }`}
              >
                <Code2 className="h-3 w-3" />
                <span>HTML 视图</span>
              </button>
              <button
                type="button"
                onClick={() => setViewMode("text")}
                className={`inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium transition-colors ${
                  viewMode === "text"
                    ? "bg-white text-zinc-900 shadow-2xs dark:bg-zinc-800 dark:text-zinc-100"
                    : "text-zinc-500 hover:text-zinc-800 dark:text-zinc-400 dark:hover:text-zinc-200"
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
              className={`inline-flex h-7 items-center gap-1.5 rounded-md border px-2.5 text-[11.5px] font-medium transition-colors ${
                useDarkReader
                  ? "border-zinc-700 bg-zinc-800 text-zinc-100 hover:bg-zinc-700"
                  : "border-zinc-300 bg-white text-zinc-800 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-100 dark:text-zinc-900 dark:hover:bg-zinc-200"
              }`}
            >
              {useDarkReader ? (
                <>
                  <Moon className="h-3 w-3 text-blue-400" />
                  <span>深色阅读</span>
                </>
              ) : (
                <>
                  <Sun className="h-3 w-3 text-amber-500" />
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
            className={`inline-flex h-7 items-center gap-1.5 rounded-md border px-2.5 text-xs font-medium transition-colors ${
              summary.isStarred
                ? "border-amber-300/90 bg-amber-50 text-amber-700 hover:bg-amber-100/80 dark:border-amber-500/35 dark:bg-amber-500/15 dark:text-amber-300 dark:hover:bg-amber-500/25"
                : "border-zinc-200/80 bg-white text-zinc-600 hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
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
            title={summary.isReadLocal ? "标记为未读" : "标记为已读"}
            className="inline-flex h-7 items-center gap-1.5 rounded-md border border-zinc-200/80 bg-white px-2.5 text-xs font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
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
        </div>
      </div>

      {/* Scrollable Header + Pinned OTP + Magic Links + Content */}
      <div className="flex min-h-0 flex-1 flex-col overflow-hidden px-6 pt-5 pb-5">
        {/* Pinned Verification Code Hero Banner with Freshness Decay */}
        {summary.otpCode && (
          <div
            className={`mb-4 flex shrink-0 flex-wrap items-center justify-between gap-3 rounded-xl border px-4 py-3 transition-colors ${
              freshOtp
                ? "border-emerald-200/90 bg-emerald-50/75 dark:border-emerald-500/25 dark:bg-emerald-500/10"
                : "border-zinc-200/90 bg-zinc-50/90 dark:border-zinc-800 dark:bg-zinc-900/70"
            }`}
          >
            <div className="flex items-center gap-3">
              <div
                className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${
                  freshOtp
                    ? "bg-emerald-600/12 text-emerald-700 dark:bg-emerald-400/15 dark:text-emerald-300"
                    : "bg-zinc-200/80 text-zinc-500 dark:bg-zinc-800 dark:text-zinc-400"
                }`}
              >
                <KeyRound className="h-4 w-4" />
              </div>
              <div>
                <div
                  className={`flex items-center gap-1.5 text-[11px] font-medium ${
                    freshOtp
                      ? "text-emerald-700/90 dark:text-emerald-300/90"
                      : "text-zinc-500 dark:text-zinc-400"
                  }`}
                >
                  {freshOtp && (
                    <span className="relative flex h-2 w-2">
                      <span className="absolute inline-flex h-full w-full animate-ping rounded-full bg-emerald-400 opacity-75" />
                      <span className="relative inline-flex h-2 w-2 rounded-full bg-emerald-500" />
                    </span>
                  )}
                  <span>
                    {freshOtp
                      ? "刚刚收到 · 智能识别验证码"
                      : "历史验证码（可能已过期）"}
                  </span>
                </div>
                <div
                  className={`mt-0.5 font-mono text-2xl leading-none font-semibold tracking-[0.14em] tabular-nums select-all ${
                    freshOtp
                      ? "text-emerald-950 dark:text-emerald-100"
                      : "text-zinc-700 dark:text-zinc-300"
                  }`}
                >
                  {formatOtpDisplay(summary.otpCode)}
                </div>
              </div>
            </div>

            <button
              type="button"
              onClick={() => void handleCopyHeroOtp(summary.otpCode!)}
              className={`inline-flex h-9 items-center gap-1.5 rounded-lg px-4 text-xs font-medium shadow-2xs transition-colors ${
                copiedOtp
                  ? "bg-emerald-700 text-white dark:bg-emerald-400 dark:text-zinc-950"
                  : freshOtp
                    ? "bg-emerald-600 text-white hover:bg-emerald-700 dark:bg-emerald-500 dark:text-zinc-950 dark:hover:bg-emerald-400"
                    : "border border-zinc-300 bg-white text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-200 dark:hover:bg-zinc-700"
              }`}
            >
              {copiedOtp ? (
                <>
                  <Check className="h-3.5 w-3.5" />
                  <span>已复制 ✓</span>
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  <span>一键复制验证码</span>
                </>
              )}
            </button>
          </div>
        )}

        {/* Email Metadata Header */}
        <div className="shrink-0 border-b border-zinc-200/75 pb-4 dark:border-zinc-800/75">
          <h1 className="text-[18px] leading-snug font-semibold tracking-tight text-zinc-950 select-text dark:text-zinc-50">
            {summary.subject.trim() || "(无主题)"}
          </h1>

          <div className="mt-2.5 flex flex-wrap items-start justify-between gap-x-4 gap-y-1.5 text-xs">
            <div className="min-w-0 space-y-1">
              <div className="flex items-baseline gap-2">
                <span className="w-11 shrink-0 text-zinc-400 dark:text-zinc-500">
                  发件人
                </span>
                <span className="break-all font-medium text-zinc-800 select-text dark:text-zinc-200">
                  {senderDisplay}
                </span>
              </div>
              {detail.toRaw.trim() && (
                <div className="flex items-baseline gap-2">
                  <span className="w-11 shrink-0 text-zinc-400 dark:text-zinc-500">
                    收件人
                  </span>
                  <span className="break-all text-zinc-600 select-text dark:text-zinc-400">
                    {detail.toRaw}
                  </span>
                </div>
              )}
            </div>

            <div className="shrink-0 font-mono text-[11px] tabular-nums text-zinc-400 dark:text-zinc-500">
              {formatFullDateTime(summary.dateTs)}
            </div>
          </div>
        </div>

        {/* Attachments Card */}
        {detail.attachments.length > 0 && (
          <div className="mt-3.5 shrink-0 rounded-xl border border-zinc-200/85 bg-zinc-50/70 px-3.5 py-2.5 dark:border-zinc-800/85 dark:bg-zinc-900/55">
            <div className="mb-2 flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-zinc-800 dark:text-zinc-200">
                <Paperclip className="h-3.5 w-3.5 shrink-0 text-zinc-500 dark:text-zinc-400" />
                <span>附件（{detail.attachments.length}）</span>
              </div>
              <span className="text-[10.5px] text-zinc-400 dark:text-zinc-500">
                按需只读下载，不修改邮箱服务器
              </span>
            </div>

            <div className="max-h-40 space-y-1.5 overflow-y-auto pr-0.5">
              {detail.attachments.map((att) => {
                const kindMeta = ATTACHMENT_KIND_META[att.fileKind];
                const isDownloaded = Boolean(att.localPath);
                const busy = busyAttachments[att.id];

                return (
                  <div
                    key={att.id}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-zinc-200/75 bg-white/90 px-2.5 py-1.5 dark:border-zinc-800 dark:bg-zinc-950/65"
                  >
                    <div className="flex min-w-0 flex-1 flex-wrap items-center gap-1.5">
                      <AttachmentKindIcon kind={att.fileKind} />
                      <span
                        title={att.filename}
                        className="max-w-[260px] truncate text-xs font-medium text-zinc-800 dark:text-zinc-200"
                      >
                        {att.filename}
                      </span>
                      <span
                        className={`inline-flex shrink-0 items-center rounded border px-1.5 py-0.25 text-[10px] font-medium ${kindMeta.badgeClass}`}
                      >
                        {kindMeta.label}
                      </span>
                      <span className="shrink-0 font-mono text-[10.5px] tabular-nums text-zinc-500 dark:text-zinc-400">
                        {formatByteSize(att.sizeBytes)}
                      </span>
                      {isDownloaded && (
                        <span className="inline-flex shrink-0 items-center gap-0.5 rounded border border-emerald-200/80 bg-emerald-50 px-1.5 py-0.25 text-[10px] font-medium text-emerald-700 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-300">
                          <CheckCircle2 className="h-2.5 w-2.5" />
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
                          className="inline-flex h-6.5 items-center gap-1 rounded-md bg-zinc-900 px-2 text-[11px] font-medium text-white shadow-2xs transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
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
                            className="inline-flex h-6.5 items-center gap-1 rounded-md bg-blue-600 px-2 text-[11px] font-medium text-white shadow-2xs transition-colors hover:bg-blue-700 disabled:opacity-50 dark:bg-blue-500 dark:hover:bg-blue-400"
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
                            className="inline-flex h-6.5 items-center gap-1 rounded-md border border-zinc-200/90 bg-white px-2 text-[11px] font-medium text-zinc-700 transition-colors hover:bg-zinc-100 disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                          >
                            {busy === "revealing" ? (
                              <Loader2 className="h-3 w-3 animate-spin" />
                            ) : (
                              <FolderOpen className="h-3 w-3" />
                            )}
                            <span>在文件夹中显示</span>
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
                            className="inline-flex h-6.5 items-center gap-1 rounded-md border border-zinc-200/90 bg-white px-2 text-[11px] font-medium text-zinc-600 transition-colors hover:border-red-200 hover:bg-red-50 hover:text-red-700 disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-red-500/30 dark:hover:bg-red-500/10 dark:hover:text-red-300"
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

        {/* Magic Link Safe Confirmation Banner */}
        {detail.actionLinks.length > 0 && (
          <div className="mt-3.5 shrink-0 rounded-xl border border-blue-200/85 bg-blue-50/70 px-3.5 py-2.5 dark:border-blue-500/25 dark:bg-blue-500/10">
            <div className="mb-2 flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-blue-900 dark:text-blue-200">
                <Link2 className="h-3.5 w-3.5 shrink-0 text-blue-600 dark:text-blue-400" />
                <span>检测到安全验证 / 登录链接</span>
              </div>
              <span className="text-[10.5px] text-blue-700/75 dark:text-blue-300/75">
                打开前请核对目标域名
              </span>
            </div>

            <div className="space-y-1.5">
              {detail.actionLinks.map((link, idx) => {
                const isOpening = openingUrl === link.url;
                return (
                  <div
                    key={`${link.url}-${idx}`}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-blue-200/70 bg-white/85 px-2.5 py-1.5 dark:border-blue-500/20 dark:bg-zinc-950/60"
                  >
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                      <span className="truncate text-xs font-medium text-zinc-800 dark:text-zinc-200">
                        {link.label}
                      </span>
                      <span className="inline-flex items-center gap-1 rounded-md border border-blue-200/80 bg-blue-50 px-1.5 py-0.5 font-mono text-[10.5px] font-medium text-blue-700 dark:border-blue-500/30 dark:bg-blue-500/15 dark:text-blue-300">
                        <Lock className="h-2.5 w-2.5 shrink-0" />
                        <span>https://{link.domain}</span>
                      </span>
                    </div>

                    <button
                      type="button"
                      onClick={() => void handleOpenLink(link.url)}
                      disabled={isOpening}
                      className="inline-flex h-7 shrink-0 items-center gap-1.5 rounded-md bg-blue-600 px-2.5 text-[11px] font-medium text-white shadow-2xs transition-colors hover:bg-blue-700 disabled:opacity-50 dark:bg-blue-500 dark:hover:bg-blue-400"
                    >
                      {isOpening ? (
                        <Loader2 className="h-3 w-3 animate-spin" />
                      ) : (
                        <ExternalLink className="h-3 w-3" />
                      )}
                      <span>在浏览器中打开</span>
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
            <div className="mt-3.5 flex shrink-0 flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-200/90 bg-amber-50/80 px-3.5 py-2 text-xs text-amber-900 dark:border-amber-500/25 dark:bg-amber-500/10 dark:text-amber-200">
              <div className="flex items-center gap-2">
                <Lock className="h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400" />
                <span>
                  已默认拦截远程图片，以防发件人通过追踪像素获取你的打开记录与 IP。
                </span>
              </div>
              <button
                type="button"
                onClick={onLoadRemoteImages}
                disabled={isLoadingImages}
                className="inline-flex h-7 shrink-0 items-center gap-1.5 rounded-md border border-amber-300/90 bg-white px-2.5 text-[11px] font-medium text-amber-900 transition-colors hover:bg-amber-100/70 disabled:opacity-50 dark:border-amber-500/35 dark:bg-amber-500/15 dark:text-amber-100 dark:hover:bg-amber-500/25"
              >
                {isLoadingImages ? (
                  <Loader2 className="h-3 w-3 animate-spin" />
                ) : (
                  <ImageIcon className="h-3 w-3" />
                )}
                <span>加载此邮件远程图片</span>
              </button>
            </div>
          )}

        {/* Email Body Area */}
        <div className="mt-4 flex min-h-0 flex-1 flex-col overflow-hidden">
          {viewMode === "html" && hasHtml ? (
            <div
              className={`flex min-h-0 flex-1 flex-col overflow-hidden rounded-xl border border-zinc-200/80 dark:border-zinc-800/80 ${
                isDarkSurface ? "bg-[#0f1115]" : "bg-white"
              }`}
            >
              <iframe
                sandbox=""
                title="邮件正文"
                srcDoc={detail.sanitizedHtml ?? ""}
                className={`w-full flex-1 rounded-lg border-0 ${
                  isDarkSurface ? "bg-[#0f1115]" : "bg-white"
                }`}
              />
            </div>
          ) : (
            <div className="min-h-0 flex-1 overflow-y-auto rounded-xl border border-zinc-200/70 bg-zinc-50/50 p-5 dark:border-zinc-800/70 dark:bg-zinc-900/40">
              {detail.textBody && detail.textBody.trim() ? (
                <pre className="font-sans text-[13.5px] leading-relaxed whitespace-pre-wrap break-words text-zinc-800 select-text dark:text-zinc-200">
                  {detail.textBody}
                </pre>
              ) : (
                <p className="text-xs text-zinc-400 dark:text-zinc-500">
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
