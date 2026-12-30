import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertCircle,
  CheckCircle2,
  Download,
  ExternalLink,
  File,
  FileArchive,
  FileText,
  Film,
  FolderOpen,
  HardDrive,
  Image as ImageIcon,
  Loader2,
  Mail,
  Music,
  Paperclip,
  RefreshCw,
  Search,
  Trash2,
  X,
} from "lucide-react";
import {
  ATTACHMENT_KIND_META,
  ATTACHMENT_KIND_TABS,
  formatByteSize,
  formatRelativeTime,
} from "../lib/format";
import {
  clearLocalAttachmentCache,
  deleteLocalAttachmentFile,
  downloadAttachment,
  formatError,
  getAttachmentCacheStats,
  isTauriRuntime,
  listAttachments,
  openLocalAttachment,
  revealLocalAttachment,
} from "../lib/tauri";
import type {
  AccountSummary,
  AttachmentCacheStats,
  AttachmentFileKind,
  AttachmentSummary,
} from "../types";

interface FilesPanelProps {
  accounts: AccountSummary[];
  selectedAccountId: string | null;
  onSelectAccountId: (accountId: string | null) => void;
  onOpenSourceMessage: (messageId: string) => void;
  onAttachmentMutated?: (
    event:
      | { kind: "updated"; attachment: AttachmentSummary }
      | { kind: "deleted"; attachmentId: string }
      | { kind: "cleared"; accountId: string | null }
  ) => void;
  onNotify: (toast: {
    kind: "success" | "info" | "error";
    title: string;
    description?: string;
  }) => void;
}

const PAGE_SIZE = 50;

const EMPTY_STATS: AttachmentCacheStats = {
  totalCount: 0,
  downloadedCount: 0,
  downloadedBytes: 0,
};

function AttachmentKindIcon({ kind }: { kind: AttachmentFileKind }) {
  switch (kind) {
    case "image":
      return <ImageIcon className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />;
    case "document":
      return <FileText className="h-4 w-4 text-blue-600 dark:text-blue-400" />;
    case "archive":
      return <FileArchive className="h-4 w-4 text-amber-600 dark:text-amber-400" />;
    case "video":
      return <Film className="h-4 w-4 text-violet-600 dark:text-violet-400" />;
    case "audio":
      return <Music className="h-4 w-4 text-pink-600 dark:text-pink-400" />;
    default:
      return <File className="h-4 w-4 text-zinc-500 dark:text-zinc-400" />;
  }
}

export function FilesPanel({
  accounts,
  selectedAccountId,
  onSelectAccountId,
  onOpenSourceMessage,
  onAttachmentMutated,
  onNotify,
}: FilesPanelProps) {
  const [attachments, setAttachments] = useState<AttachmentSummary[]>([]);
  const [stats, setStats] = useState<AttachmentCacheStats>(EMPTY_STATS);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [hasMore, setHasMore] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [fileKind, setFileKind] = useState<AttachmentFileKind | null>(null);
  const [downloadedOnly, setDownloadedOnly] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [debouncedSearch, setDebouncedSearch] = useState("");

  const [busyMap, setBusyMap] = useState<
    Record<string, "downloading" | "opening" | "revealing" | "deleting">
  >({});
  const [confirmClearCache, setConfirmClearCache] = useState(false);
  const [clearingCache, setClearingCache] = useState(false);

  const listReqIdRef = useRef(0);
  const statsReqIdRef = useRef(0);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSearch(searchQuery);
    }, 180);
    return () => window.clearTimeout(timer);
  }, [searchQuery]);

  // Reset selected account if it was deleted
  useEffect(() => {
    if (
      selectedAccountId &&
      !accounts.some((acc) => acc.id === selectedAccountId)
    ) {
      onSelectAccountId(null);
    }
  }, [accounts, selectedAccountId, onSelectAccountId]);

  const loadStats = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++statsReqIdRef.current;
    try {
      const next = await getAttachmentCacheStats(selectedAccountId);
      if (reqId === statsReqIdRef.current) {
        setStats(next);
      }
    } catch {
      // Non-fatal
    }
  }, [selectedAccountId]);

  const loadAttachments = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++listReqIdRef.current;
    setLoading(true);
    setLoadingMore(false);
    setError(null);
    try {
      const trimmed = debouncedSearch.trim() || null;
      const result = await listAttachments({
        accountId: selectedAccountId,
        fileKind,
        downloadedOnly: downloadedOnly ? true : null,
        search: trimmed,
        limit: PAGE_SIZE,
        offset: 0,
      });
      if (reqId === listReqIdRef.current) {
        setAttachments(result);
        setHasMore(result.length >= PAGE_SIZE);
      }
    } catch (err) {
      if (reqId === listReqIdRef.current) {
        setError(formatError(err));
      }
    } finally {
      if (reqId === listReqIdRef.current) {
        setLoading(false);
      }
    }
  }, [selectedAccountId, fileKind, downloadedOnly, debouncedSearch]);

  const loadMore = useCallback(async () => {
    if (!isTauriRuntime() || loading || loadingMore || !hasMore) return;
    const reqId = listReqIdRef.current;
    setLoadingMore(true);
    try {
      const trimmed = debouncedSearch.trim() || null;
      const result = await listAttachments({
        accountId: selectedAccountId,
        fileKind,
        downloadedOnly: downloadedOnly ? true : null,
        search: trimmed,
        limit: PAGE_SIZE,
        offset: attachments.length,
      });
      if (reqId === listReqIdRef.current) {
        setAttachments((prev) => {
          const seen = new Set(prev.map((item) => item.id));
          const appended = result.filter((item) => !seen.has(item.id));
          return [...prev, ...appended];
        });
        setHasMore(result.length >= PAGE_SIZE);
      }
    } catch (err) {
      if (reqId === listReqIdRef.current) {
        onNotify({
          kind: "error",
          title: "加载更多附件失败",
          description: formatError(err),
        });
      }
    } finally {
      if (reqId === listReqIdRef.current) {
        setLoadingMore(false);
      }
    }
  }, [
    loading,
    loadingMore,
    hasMore,
    debouncedSearch,
    selectedAccountId,
    fileKind,
    downloadedOnly,
    attachments.length,
    onNotify,
  ]);

  useEffect(() => {
    void loadStats();
  }, [loadStats]);

  useEffect(() => {
    void loadAttachments();
  }, [loadAttachments]);

  const selectedAccount = useMemo(
    () => accounts.find((a) => a.id === selectedAccountId) ?? null,
    [accounts, selectedAccountId]
  );

  const setRowBusy = (
    id: string,
    state: "downloading" | "opening" | "revealing" | "deleting" | null
  ) => {
    setBusyMap((prev) => {
      if (state === null) {
        const next = { ...prev };
        delete next[id];
        return next;
      }
      return { ...prev, [id]: state };
    });
  };

  const handleDownload = async (att: AttachmentSummary) => {
    setRowBusy(att.id, "downloading");
    try {
      const updated = await downloadAttachment(att.id);
      setAttachments((prev) =>
        prev.map((item) => (item.id === updated.id ? updated : item))
      );
      onAttachmentMutated?.({ kind: "updated", attachment: updated });
      void loadStats();
      onNotify({
        kind: "success",
        title: "附件下载完成",
        description: `${updated.filename} (${formatByteSize(updated.sizeBytes)})`,
      });
    } catch (err) {
      onNotify({
        kind: "error",
        title: "下载附件失败",
        description: formatError(err),
      });
    } finally {
      setRowBusy(att.id, null);
    }
  };

  const handleOpen = async (att: AttachmentSummary) => {
    setRowBusy(att.id, "opening");
    try {
      await openLocalAttachment(att.id);
    } catch (err) {
      onNotify({
        kind: "error",
        title: "打开本地附件失败",
        description: formatError(err),
      });
    } finally {
      setRowBusy(att.id, null);
    }
  };

  const handleReveal = async (att: AttachmentSummary) => {
    setRowBusy(att.id, "revealing");
    try {
      await revealLocalAttachment(att.id);
    } catch (err) {
      onNotify({
        kind: "error",
        title: "无法在文件夹中显示附件",
        description: formatError(err),
      });
    } finally {
      setRowBusy(att.id, null);
    }
  };

  const handleDeleteLocal = async (att: AttachmentSummary) => {
    setRowBusy(att.id, "deleting");
    try {
      const freed = await deleteLocalAttachmentFile(att.id);
      setAttachments((prev) =>
        downloadedOnly
          ? prev.filter((item) => item.id !== att.id)
          : prev.map((item) =>
              item.id === att.id
                ? { ...item, localPath: null, downloadedAt: null }
                : item
            )
      );
      onAttachmentMutated?.({ kind: "deleted", attachmentId: att.id });
      void loadStats();
      onNotify({
        kind: "info",
        title: "已删除本地附件文件",
        description:
          freed > 0
            ? `已释放 ${formatByteSize(freed)}（邮件索引保留，可随时重新下载）`
            : "本地缓存记录已清理",
      });
    } catch (err) {
      onNotify({
        kind: "error",
        title: "删除本地附件失败",
        description: formatError(err),
      });
    } finally {
      setRowBusy(att.id, null);
    }
  };

  const handleClearCache = async () => {
    setClearingCache(true);
    try {
      const freed = await clearLocalAttachmentCache(selectedAccountId);
      setConfirmClearCache(false);
      onAttachmentMutated?.({
        kind: "cleared",
        accountId: selectedAccountId,
      });
      await Promise.all([loadStats(), loadAttachments()]);
      onNotify({
        kind: "success",
        title: "本地附件缓存已清理",
        description:
          freed > 0
            ? `共释放 ${formatByteSize(freed)} 本地磁盘空间`
            : "当前范围内无已下载文件",
      });
    } catch (err) {
      onNotify({
        kind: "error",
        title: "清理缓存失败",
        description: formatError(err),
      });
    } finally {
      setClearingCache(false);
    }
  };

  const handleScroll = (e: React.UIEvent<HTMLDivElement>) => {
    if (!hasMore || loading || loadingMore) return;
    const el = e.currentTarget;
    if (el.scrollHeight - el.scrollTop - el.clientHeight < 140) {
      void loadMore();
    }
  };

  const hasActiveFilter =
    selectedAccountId !== null ||
    fileKind !== null ||
    downloadedOnly ||
    searchQuery.trim().length > 0;

  return (
    <main className="flex h-full min-w-0 flex-1 flex-col bg-white dark:bg-zinc-950">
      {/* Header */}
      <div className="flex h-13 shrink-0 items-center justify-between gap-3 border-b border-zinc-200/70 px-5 dark:border-zinc-800/70">
        <div className="flex min-w-0 items-center gap-2.5">
          <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-zinc-900/6 text-zinc-800 dark:bg-zinc-100/10 dark:text-zinc-100">
            <Paperclip className="h-4 w-4" />
          </div>
          <h1 className="truncate text-[14.5px] font-semibold tracking-tight text-zinc-900 dark:text-zinc-100">
            文件 / 附件
          </h1>
          {selectedAccount && (
            <span className="inline-flex max-w-[160px] items-center gap-1.5 rounded-md border border-zinc-200/80 bg-zinc-50 px-2 py-0.5 text-xs font-medium text-zinc-700 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300">
              <span
                className="h-2 w-2 shrink-0 rounded-full"
                style={{ backgroundColor: selectedAccount.color }}
              />
              <span className="truncate">{selectedAccount.label}</span>
            </span>
          )}
        </div>

        <button
          type="button"
          onClick={() => {
            void loadStats();
            void loadAttachments();
          }}
          disabled={loading}
          title="刷新附件列表"
          className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200/80 bg-white px-2.5 text-xs font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:opacity-50 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
        >
          <RefreshCw
            className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`}
          />
          <span>刷新</span>
        </button>
      </div>

      {/* Cache Stats Summary Bar */}
      <div className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-b border-zinc-200/70 bg-zinc-50/70 px-5 py-2.5 dark:border-zinc-800/70 dark:bg-zinc-900/40">
        <div className="flex flex-wrap items-center gap-4 text-xs">
          <div className="flex items-center gap-1.5 text-zinc-600 dark:text-zinc-400">
            <Paperclip className="h-3.5 w-3.5 text-zinc-400" />
            <span>已索引</span>
            <span className="font-mono font-semibold tabular-nums text-zinc-900 dark:text-zinc-100">
              {stats.totalCount}
            </span>
          </div>
          <div className="flex items-center gap-1.5 text-zinc-600 dark:text-zinc-400">
            <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
            <span>已下载</span>
            <span className="font-mono font-semibold tabular-nums text-zinc-900 dark:text-zinc-100">
              {stats.downloadedCount}
            </span>
          </div>
          <div className="flex items-center gap-1.5 text-zinc-600 dark:text-zinc-400">
            <HardDrive className="h-3.5 w-3.5 text-zinc-400" />
            <span>本地缓存</span>
            <span className="font-mono font-semibold tabular-nums text-zinc-900 dark:text-zinc-100">
              {formatByteSize(stats.downloadedBytes)}
            </span>
          </div>
        </div>

        <div className="flex items-center gap-1.5">
          {confirmClearCache ? (
            <>
              <span className="text-[11px] text-zinc-500 dark:text-zinc-400">
                清理{selectedAccount ? `「${selectedAccount.label}」` : "全部"}
                本地文件？
              </span>
              <button
                type="button"
                onClick={() => void handleClearCache()}
                disabled={clearingCache}
                className="inline-flex h-7 items-center gap-1 rounded-md bg-red-600 px-2.5 text-[11px] font-medium text-white transition-colors hover:bg-red-700 disabled:opacity-50"
              >
                {clearingCache && (
                  <Loader2 className="h-3 w-3 animate-spin" />
                )}
                <span>确认清理</span>
              </button>
              <button
                type="button"
                onClick={() => setConfirmClearCache(false)}
                disabled={clearingCache}
                className="inline-flex h-7 items-center rounded-md border border-zinc-200 bg-white px-2.5 text-[11px] font-medium text-zinc-600 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800"
              >
                取消
              </button>
            </>
          ) : (
            <button
              type="button"
              onClick={() => setConfirmClearCache(true)}
              disabled={stats.downloadedCount === 0 || clearingCache}
              className="inline-flex h-7 items-center gap-1.5 rounded-md border border-zinc-200/90 bg-white px-2.5 text-[11.5px] font-medium text-zinc-700 transition-colors hover:border-red-200 hover:bg-red-50 hover:text-red-700 disabled:cursor-not-allowed disabled:opacity-45 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-red-500/30 dark:hover:bg-red-500/10 dark:hover:text-red-300"
            >
              <Trash2 className="h-3 w-3" />
              <span>清理本地缓存</span>
            </button>
          )}
        </div>
      </div>

      {/* Filter Bar */}
      <div className="shrink-0 space-y-2.5 border-b border-zinc-200/70 px-5 py-3 dark:border-zinc-800/70">
        <div className="flex flex-wrap items-center gap-2.5">
          {/* Account selector */}
          <select
            aria-label="按邮箱筛选附件"
            value={selectedAccountId ?? ""}
            onChange={(e) => {
              setConfirmClearCache(false);
              onSelectAccountId(e.target.value || null);
            }}
            className="h-8 max-w-[230px] rounded-lg border border-zinc-200/90 bg-white px-2.5 text-xs font-medium text-zinc-800 focus:border-zinc-400 focus:outline-none dark:border-zinc-800 dark:bg-zinc-950 dark:text-zinc-100 dark:focus:border-zinc-600"
          >
            <option value="">全部邮箱 ({accounts.length})</option>
            {accounts.map((acc) => (
              <option key={acc.id} value={acc.id}>
                {acc.label} ({acc.email})
              </option>
            ))}
          </select>

          {/* Downloaded Only toggle */}
          <button
            type="button"
            onClick={() => setDownloadedOnly((prev) => !prev)}
            aria-pressed={downloadedOnly}
            className={`inline-flex h-8 items-center gap-1.5 rounded-lg border px-2.5 text-xs font-medium transition-colors ${
              downloadedOnly
                ? "border-emerald-300 bg-emerald-50 text-emerald-800 dark:border-emerald-500/35 dark:bg-emerald-500/15 dark:text-emerald-200"
                : "border-zinc-200/90 bg-white text-zinc-600 hover:bg-zinc-50 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-950 dark:text-zinc-400 dark:hover:bg-zinc-900 dark:hover:text-zinc-100"
            }`}
          >
            <CheckCircle2 className="h-3.5 w-3.5" />
            <span>仅已下载</span>
          </button>

          {/* Search box */}
          <div className="relative min-w-[200px] flex-1">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 h-3.5 w-3.5 -translate-y-1/2 text-zinc-400 dark:text-zinc-500" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="搜索文件名、邮件主题或邮箱..."
              className="h-8 w-full rounded-lg border border-zinc-200/90 bg-zinc-50/80 pr-8 pl-8 text-xs text-zinc-900 placeholder-zinc-400 focus:border-zinc-400 focus:bg-white focus:outline-none dark:border-zinc-800 dark:bg-zinc-950/70 dark:text-zinc-100 dark:placeholder-zinc-500 dark:focus:border-zinc-600 dark:focus:bg-zinc-950"
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => setSearchQuery("")}
                title="清空搜索"
                className="absolute top-1/2 right-2 inline-flex h-5 w-5 -translate-y-1/2 items-center justify-center rounded text-zinc-400 hover:bg-zinc-200/70 hover:text-zinc-700 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
              >
                <X className="h-3 w-3" />
              </button>
            )}
          </div>
        </div>

        {/* File Kind Pills */}
        <div
          role="tablist"
          aria-label="按文件类型筛选"
          className="flex flex-wrap items-center gap-1.5"
        >
          {ATTACHMENT_KIND_TABS.map((tab) => {
            const active = fileKind === tab.id;
            return (
              <button
                key={tab.id ?? "all"}
                type="button"
                role="tab"
                aria-selected={active}
                onClick={() => setFileKind(tab.id)}
                className={`rounded-full px-2.5 py-0.5 text-[11.5px] font-medium transition-colors ${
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
      </div>

      {/* Attachment List */}
      <div
        onScroll={handleScroll}
        className="min-h-0 flex-1 overflow-y-auto px-5 py-3"
      >
        {error ? (
          <div className="flex flex-col items-center justify-center py-14 text-center">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl border border-red-200/80 bg-red-50 text-red-600 dark:border-red-500/25 dark:bg-red-500/10 dark:text-red-400">
              <AlertCircle className="h-5 w-5" />
            </div>
            <p className="mt-3 text-sm font-medium text-zinc-900 dark:text-zinc-100">
              加载附件列表失败
            </p>
            <p className="mt-1 max-w-md text-xs text-zinc-500 dark:text-zinc-400">
              {error}
            </p>
            <button
              type="button"
              onClick={() => void loadAttachments()}
              className="mt-4 inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-3 text-xs font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>重试</span>
            </button>
          </div>
        ) : loading && attachments.length === 0 ? (
          <div className="space-y-2">
            {[0, 1, 2, 3, 4].map((idx) => (
              <div
                key={idx}
                className="flex items-center justify-between gap-4 rounded-xl border border-zinc-200/75 p-3.5 dark:border-zinc-800/75"
              >
                <div className="flex-1 space-y-2">
                  <div className="h-3.5 w-56 animate-pulse rounded bg-zinc-200/80 dark:bg-zinc-800" />
                  <div className="h-3 w-80 animate-pulse rounded bg-zinc-100 dark:bg-zinc-800/60" />
                </div>
                <div className="h-7 w-20 animate-pulse rounded-md bg-zinc-200/70 dark:bg-zinc-800" />
              </div>
            ))}
          </div>
        ) : attachments.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center px-6 py-10 text-center">
            <div className="flex h-11 w-11 items-center justify-center rounded-xl border border-zinc-200/80 bg-zinc-50 text-zinc-500 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400">
              <Paperclip className="h-5 w-5" />
            </div>
            <p className="mt-3 text-sm font-medium text-zinc-800 dark:text-zinc-200">
              {hasActiveFilter ? "没有匹配的附件" : "暂无已索引的邮件附件"}
            </p>
            <p className="mt-1 max-w-sm text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
              {hasActiveFilter
                ? "尝试更换关键词或清除文件类型 / 邮箱筛选。"
                : "同步邮件时会自动索引附件元信息；需要查看时再按需只读下载，节省流量与磁盘空间。"}
            </p>
            {hasActiveFilter && (
              <button
                type="button"
                onClick={() => {
                  setFileKind(null);
                  setDownloadedOnly(false);
                  setSearchQuery("");
                  setDebouncedSearch("");
                  onSelectAccountId(null);
                }}
                className="mt-4 inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-3 text-xs font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
              >
                <X className="h-3.5 w-3.5" />
                <span>清除筛选</span>
              </button>
            )}
          </div>
        ) : (
          <div className="space-y-2">
            {attachments.map((att) => {
              const kindMeta = ATTACHMENT_KIND_META[att.fileKind];
              const isDownloaded = Boolean(att.localPath);
              const busyState = busyMap[att.id];

              return (
                <div
                  key={att.id}
                  className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-zinc-200/80 bg-white px-3.5 py-3 transition-colors hover:border-zinc-300 hover:bg-zinc-50/60 dark:border-zinc-800/80 dark:bg-zinc-900/45 dark:hover:border-zinc-700 dark:hover:bg-zinc-900/75"
                >
                  {/* Left: Icon + Name + Meta */}
                  <div className="flex min-w-0 flex-1 items-start gap-3">
                    <div className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-zinc-200/80 bg-zinc-50 dark:border-zinc-800 dark:bg-zinc-950">
                      <AttachmentKindIcon kind={att.fileKind} />
                    </div>

                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span
                          title={att.filename}
                          className="max-w-full truncate text-[13px] font-medium text-zinc-900 dark:text-zinc-100"
                        >
                          {att.filename}
                        </span>
                        <span
                          className={`inline-flex shrink-0 items-center rounded border px-1.5 py-0.25 text-[10px] font-medium ${kindMeta.badgeClass}`}
                        >
                          {kindMeta.label}
                        </span>
                        <span className="shrink-0 font-mono text-[11px] tabular-nums text-zinc-500 dark:text-zinc-400">
                          {formatByteSize(att.sizeBytes)}
                        </span>
                        {isDownloaded && (
                          <span className="inline-flex shrink-0 items-center gap-1 rounded border border-emerald-200/80 bg-emerald-50 px-1.5 py-0.25 text-[10px] font-medium text-emerald-700 dark:border-emerald-500/25 dark:bg-emerald-500/10 dark:text-emerald-300">
                            <CheckCircle2 className="h-2.5 w-2.5" />
                            <span>已下载</span>
                          </span>
                        )}
                      </div>

                      <div className="mt-1 flex flex-wrap items-center gap-x-2.5 gap-y-1 text-[11px] text-zinc-500 dark:text-zinc-400">
                        <span className="inline-flex max-w-[140px] items-center gap-1.5">
                          <span
                            className="h-1.5 w-1.5 shrink-0 rounded-full"
                            style={{ backgroundColor: att.accountColor }}
                          />
                          <span className="truncate">{att.accountLabel}</span>
                        </span>
                        {att.messageSubject && (
                          <span
                            title={att.messageSubject}
                            className="max-w-[320px] truncate text-zinc-500 dark:text-zinc-400"
                          >
                            来自：{att.messageSubject}
                          </span>
                        )}
                        <span className="font-mono text-[10.5px] tabular-nums text-zinc-400 dark:text-zinc-500">
                          {formatRelativeTime(att.createdAt)}
                        </span>
                      </div>
                    </div>
                  </div>

                  {/* Right: Per-row Actions */}
                  <div className="flex shrink-0 flex-wrap items-center gap-1.5">
                    {!isDownloaded ? (
                      <button
                        type="button"
                        onClick={() => void handleDownload(att)}
                        disabled={Boolean(busyState)}
                        className="inline-flex h-7 items-center gap-1 rounded-md bg-zinc-900 px-2.5 text-[11.5px] font-medium text-white shadow-2xs transition-colors hover:bg-zinc-800 disabled:opacity-50 dark:bg-zinc-100 dark:text-zinc-950 dark:hover:bg-zinc-200"
                      >
                        {busyState === "downloading" ? (
                          <Loader2 className="h-3 w-3 animate-spin" />
                        ) : (
                          <Download className="h-3 w-3" />
                        )}
                        <span>
                          {busyState === "downloading" ? "下载中..." : "下载"}
                        </span>
                      </button>
                    ) : (
                      <>
                        <button
                          type="button"
                          onClick={() => void handleOpen(att)}
                          disabled={Boolean(busyState)}
                          className="inline-flex h-7 items-center gap-1 rounded-md bg-blue-600 px-2.5 text-[11.5px] font-medium text-white shadow-2xs transition-colors hover:bg-blue-700 disabled:opacity-50 dark:bg-blue-500 dark:hover:bg-blue-400"
                        >
                          {busyState === "opening" ? (
                            <Loader2 className="h-3 w-3 animate-spin" />
                          ) : (
                            <ExternalLink className="h-3 w-3" />
                          )}
                          <span>打开</span>
                        </button>
                        <button
                          type="button"
                          onClick={() => void handleReveal(att)}
                          disabled={Boolean(busyState)}
                          title="在文件管理器中显示"
                          className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-200/90 bg-white px-2 text-[11.5px] font-medium text-zinc-700 transition-colors hover:bg-zinc-100 disabled:opacity-50 dark:border-zinc-700/80 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                        >
                          {busyState === "revealing" ? (
                            <Loader2 className="h-3 w-3 animate-spin" />
                          ) : (
                            <FolderOpen className="h-3 w-3" />
                          )}
                          <span>显示位置</span>
                        </button>
                        <button
                          type="button"
                          onClick={() => void handleDeleteLocal(att)}
                          disabled={Boolean(busyState)}
                          title="仅删除本地缓存文件，保留邮件与索引"
                          className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-200/90 bg-white px-2 text-[11.5px] font-medium text-zinc-600 transition-colors hover:border-red-200 hover:bg-red-50 hover:text-red-700 disabled:opacity-50 dark:border-zinc-700/80 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-red-500/30 dark:hover:bg-red-500/10 dark:hover:text-red-300"
                        >
                          {busyState === "deleting" ? (
                            <Loader2 className="h-3 w-3 animate-spin" />
                          ) : (
                            <Trash2 className="h-3 w-3" />
                          )}
                          <span>删本地</span>
                        </button>
                      </>
                    )}

                    {att.messageId && (
                      <button
                        type="button"
                        onClick={() => onOpenSourceMessage(att.messageId!)}
                        title="跳转到原邮件"
                        className="inline-flex h-7 items-center gap-1 rounded-md border border-zinc-200/90 bg-white px-2 text-[11.5px] font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:border-zinc-700/80 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
                      >
                        <Mail className="h-3 w-3" />
                        <span>查看原邮件</span>
                      </button>
                    )}
                  </div>
                </div>
              );
            })}

            {/* Pagination Footer */}
            <div className="flex items-center justify-center pt-2 pb-4">
              {hasMore ? (
                <button
                  type="button"
                  onClick={() => void loadMore()}
                  disabled={loadingMore}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-zinc-200/90 bg-white px-4 text-xs font-medium text-zinc-700 shadow-2xs transition-colors hover:bg-zinc-50 disabled:opacity-50 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:bg-zinc-800"
                >
                  {loadingMore && (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  )}
                  <span>{loadingMore ? "正在加载更多..." : "加载更多"}</span>
                </button>
              ) : (
                <span className="text-[11px] text-zinc-400 dark:text-zinc-500">
                  已显示全部 {attachments.length} 个附件
                </span>
              )}
            </div>
          </div>
        )}
      </div>
    </main>
  );
}
