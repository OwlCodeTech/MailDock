import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertCircle,
  AtSign,
  BookLock,
  Check,
  Copy,
  ExternalLink,
  Eye,
  EyeOff,
  FileText,
  Globe,
  KeyRound,
  Loader2,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  Sparkles,
  Trash2,
  User,
  X,
} from "lucide-react";
import { generateDomainAlias } from "../lib/alias";
import { formatRelativeTime } from "../lib/format";
import {
  createVaultEntry,
  deleteVaultEntry,
  formatError,
  isTauriRuntime,
  listVaultEntries,
  updateVaultEntry,
} from "../lib/tauri";
import type {
  AccountSummary,
  AccountVaultEntry,
  VaultEntryKind,
} from "../types";

interface VaultPanelProps {
  accounts: AccountSummary[];
  aliasDomains: string[];
  selectedAccountId: string | null;
  onSelectAccountId: (accountId: string | null) => void;
  onAddAccount: () => void;
  onVaultChanged: () => Promise<void>;
  onCopyText: (label: string, value: string) => Promise<void>;
  onOpenExternalUrl: (url: string) => Promise<void>;
  onNotify: (toast: {
    kind: "success" | "info" | "error";
    title: string;
    description?: string;
  }) => void;
}

type KindFilter = "all" | VaultEntryKind;

interface EditorFormState {
  accountId: string;
  entryKind: VaultEntryKind;
  title: string;
  username: string;
  password: string;
  url: string;
  note: string;
}

const KIND_FILTER_TABS: { id: KindFilter; label: string }[] = [
  { id: "all", label: "全部" },
  { id: "credential", label: "账号密码" },
  { id: "note", label: "记事本" },
];

const PASSWORD_UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
const PASSWORD_LOWER = "abcdefghijklmnopqrstuvwxyz";
const PASSWORD_DIGITS = "0123456789";
const PASSWORD_SYMBOLS = "!@#$%^&*-_=+";
const PASSWORD_ALL =
  PASSWORD_UPPER + PASSWORD_LOWER + PASSWORD_DIGITS + PASSWORD_SYMBOLS;

function randomInt(max: number): number {
  if (max <= 1) return 0;
  const maxUint32 = 0x1_0000_0000;
  const limit = maxUint32 - (maxUint32 % max);
  const buf = new Uint32Array(1);
  let value = 0;
  do {
    crypto.getRandomValues(buf);
    value = buf[0];
  } while (value >= limit);
  return value % max;
}

function generateStrongPassword(length = 16): string {
  const targetLength = Math.max(4, length);
  const chars: string[] = new Array(targetLength);
  chars[0] = PASSWORD_UPPER[randomInt(PASSWORD_UPPER.length)];
  chars[1] = PASSWORD_LOWER[randomInt(PASSWORD_LOWER.length)];
  chars[2] = PASSWORD_DIGITS[randomInt(PASSWORD_DIGITS.length)];
  chars[3] = PASSWORD_SYMBOLS[randomInt(PASSWORD_SYMBOLS.length)];
  for (let i = 4; i < targetLength; i += 1) {
    chars[i] = PASSWORD_ALL[randomInt(PASSWORD_ALL.length)];
  }
  for (let i = targetLength - 1; i > 0; i -= 1) {
    const j = randomInt(i + 1);
    const tmp = chars[i];
    chars[i] = chars[j];
    chars[j] = tmp;
  }
  return chars.join("");
}

export function VaultPanel({
  accounts,
  aliasDomains,
  selectedAccountId,
  onSelectAccountId,
  onAddAccount,
  onVaultChanged,
  onCopyText,
  onOpenExternalUrl,
  onNotify,
}: VaultPanelProps) {
  const [entries, setEntries] = useState<AccountVaultEntry[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [kindFilter, setKindFilter] = useState<KindFilter>("all");
  const [searchQuery, setSearchQuery] = useState("");
  const [debouncedSearch, setDebouncedSearch] = useState("");

  const [revealedIds, setRevealedIds] = useState<Set<string>>(() => new Set());
  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);

  // Create / Edit modal state
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingEntry, setEditingEntry] = useState<AccountVaultEntry | null>(
    null
  );
  const [form, setForm] = useState<EditorFormState>({
    accountId: "",
    entryKind: "credential",
    title: "",
    username: "",
    password: "",
    url: "",
    note: "",
  });
  const [showFormPassword, setShowFormPassword] = useState(false);
  const [selectedAliasDomain, setSelectedAliasDomain] = useState<string>(
    () => aliasDomains[0] ?? ""
  );
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const reqIdRef = useRef(0);
  const copyTimerRef = useRef<number | null>(null);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSearch(searchQuery);
    }, 180);
    return () => window.clearTimeout(timer);
  }, [searchQuery]);

  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
    };
  }, []);

  // Keep selected alias domain aligned with configured aliasDomains
  useEffect(() => {
    if (aliasDomains.length === 0) {
      setSelectedAliasDomain("");
    } else if (!aliasDomains.includes(selectedAliasDomain)) {
      setSelectedAliasDomain(aliasDomains[0]);
    }
  }, [aliasDomains, selectedAliasDomain]);

  // Reset selected account if it was deleted
  useEffect(() => {
    if (
      selectedAccountId &&
      !accounts.some((acc) => acc.id === selectedAccountId)
    ) {
      onSelectAccountId(null);
    }
  }, [accounts, selectedAccountId, onSelectAccountId]);

  const loadEntries = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++reqIdRef.current;
    setLoading(true);
    setError(null);
    try {
      const trimmed = debouncedSearch.trim() || null;
      const result = await listVaultEntries(selectedAccountId, trimmed);
      if (reqId === reqIdRef.current) {
        setEntries(result);
      }
    } catch (err) {
      if (reqId === reqIdRef.current) {
        setError(formatError(err));
      }
    } finally {
      if (reqId === reqIdRef.current) {
        setLoading(false);
      }
    }
  }, [selectedAccountId, debouncedSearch]);

  useEffect(() => {
    void loadEntries();
  }, [loadEntries]);

  useEffect(() => {
    if (!editorOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !saving) {
        setEditorOpen(false);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [editorOpen, saving]);

  const filteredEntries = useMemo(() => {
    if (kindFilter === "all") return entries;
    return entries.filter((item) => item.entryKind === kindFilter);
  }, [entries, kindFilter]);

  const credentialCount = useMemo(
    () => entries.filter((e) => e.entryKind === "credential").length,
    [entries]
  );
  const noteCount = useMemo(
    () => entries.filter((e) => e.entryKind === "note").length,
    [entries]
  );

  const selectedAccount = useMemo(
    () => accounts.find((a) => a.id === selectedAccountId) ?? null,
    [accounts, selectedAccountId]
  );

  const toggleRevealPassword = (entryId: string) => {
    setRevealedIds((prev) => {
      const next = new Set(prev);
      if (next.has(entryId)) {
        next.delete(entryId);
      } else {
        next.add(entryId);
      }
      return next;
    });
  };

  const handleCopyField = async (
    key: string,
    label: string,
    value: string
  ) => {
    try {
      await onCopyText(label, value);
      setCopiedKey(key);
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
      copyTimerRef.current = window.setTimeout(() => {
        setCopiedKey((current) => (current === key ? null : current));
      }, 1800);
    } catch {
      // Toast handled by parent
    }
  };

  const openCreateModal = (defaultKind: VaultEntryKind = "credential") => {
    const defaultAccountId = selectedAccountId ?? accounts[0]?.id ?? "";
    setEditingEntry(null);
    setForm({
      accountId: defaultAccountId,
      entryKind: kindFilter === "note" ? "note" : defaultKind,
      title: "",
      username: "",
      password: "",
      url: "",
      note: "",
    });
    setShowFormPassword(false);
    setFormError(null);
    setEditorOpen(true);
  };

  const openEditModal = (entry: AccountVaultEntry) => {
    setEditingEntry(entry);
    setForm({
      accountId: entry.accountId,
      entryKind: entry.entryKind,
      title: entry.title,
      username: entry.username ?? "",
      password: entry.password ?? "",
      url: entry.url ?? "",
      note: entry.note,
    });
    setShowFormPassword(false);
    setFormError(null);
    setEditorOpen(true);
  };

  const handleSubmitForm = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError(null);

    const trimmedTitle = form.title.trim();
    if (!trimmedTitle) {
      setFormError("请输入条目标题。");
      return;
    }
    if (!editingEntry && !form.accountId) {
      setFormError("请选择所属邮箱账号。");
      return;
    }
    const trimmedUrl = form.url.trim();
    if (trimmedUrl && !/^https:\/\/\S+/i.test(trimmedUrl)) {
      setFormError("网址需以 https:// 开头，或留空。");
      return;
    }

    setSaving(true);
    try {
      if (editingEntry) {
        await updateVaultEntry({
          id: editingEntry.id,
          entryKind: form.entryKind,
          title: trimmedTitle,
          username: form.username.trim(),
          password: form.password,
          url: trimmedUrl,
          note: form.note,
        });
        onNotify({
          kind: "success",
          title: `已更新「${trimmedTitle}」`,
        });
      } else {
        await createVaultEntry({
          accountId: form.accountId,
          entryKind: form.entryKind,
          title: trimmedTitle,
          username: form.username.trim() || null,
          password: form.password || null,
          url: trimmedUrl || null,
          note: form.note,
        });
        onNotify({
          kind: "success",
          title: `已保存「${trimmedTitle}」`,
        });
      }
      setEditorOpen(false);
      await Promise.all([loadEntries(), onVaultChanged()]);
    } catch (err) {
      setFormError(formatError(err));
    } finally {
      setSaving(false);
    }
  };

  const handleDeleteEntry = async (entry: AccountVaultEntry) => {
    setDeletingId(entry.id);
    try {
      await deleteVaultEntry(entry.id);
      setConfirmDeleteId(null);
      setRevealedIds((prev) => {
        const next = new Set(prev);
        next.delete(entry.id);
        return next;
      });
      onNotify({
        kind: "info",
        title: `已删除「${entry.title}」`,
      });
      await Promise.all([loadEntries(), onVaultChanged()]);
    } catch (err) {
      onNotify({
        kind: "error",
        title: "删除条目失败",
        description: formatError(err),
      });
    } finally {
      setDeletingId(null);
    }
  };

  const hasActiveFilter =
    searchQuery.trim().length > 0 ||
    kindFilter !== "all" ||
    selectedAccountId !== null;

  return (
    <main className="flex h-full min-w-0 flex-1 flex-col bg-[var(--surface-reader)]">
      {/* Top Workspace Header */}
      <div className="flex h-12 shrink-0 items-center justify-between gap-3 border-b border-[var(--border-hairline)] px-6">
        <div className="flex min-w-0 items-center gap-2.5">
          <BookLock className="h-4 w-4 shrink-0 text-[var(--accent-soft-fg)]" />
          <h1 className="truncate text-[14px] font-semibold tracking-tight text-[var(--text-primary)]">
            账密 / 记事本
          </h1>
          {selectedAccount && (
            <>
              <span className="text-[var(--text-faint)]">·</span>
              <span className="inline-flex max-w-[160px] items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)]">
                <span
                  className="h-2 w-2 shrink-0 rounded-full"
                  style={{ backgroundColor: selectedAccount.color }}
                />
                <span className="truncate">{selectedAccount.label}</span>
              </span>
            </>
          )}
          <span className="shrink-0 font-mono text-[11px] tabular-nums text-[var(--text-faint)]">
            {filteredEntries.length}
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            onClick={() => void loadEntries()}
            disabled={loading}
            title="刷新列表"
            className="focus-accent inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-secondary)] transition-colors duration-150 hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-45"
          >
            <RefreshCw
              className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`}
            />
          </button>

          <button
            type="button"
            onClick={() => openCreateModal()}
            disabled={accounts.length === 0}
            className="btn-accent inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium disabled:cursor-not-allowed disabled:opacity-45"
          >
            <Plus className="h-3.5 w-3.5" />
            <span>新建条目</span>
          </button>
        </div>
      </div>

      {/* Filter & Search Bar */}
      <div className="shrink-0 border-b border-[var(--border-hairline)] bg-[var(--surface-list)] px-6 py-2.5">
        <div className="flex flex-wrap items-center gap-2.5">
          {/* Account Scope Dropdown */}
          <select
            aria-label="按邮箱筛选"
            value={selectedAccountId ?? ""}
            onChange={(e) => onSelectAccountId(e.target.value || null)}
            className="input-surface h-8 max-w-[240px] rounded-lg px-2.5 text-xs font-medium"
          >
            <option value="">全部邮箱 ({accounts.length})</option>
            {accounts.map((acc) => (
              <option key={acc.id} value={acc.id}>
                {acc.label} ({acc.email})
                {acc.vaultEntryCount > 0 ? ` · ${acc.vaultEntryCount}` : ""}
              </option>
            ))}
          </select>

          {/* Kind Filter Segmented Control */}
          <div
            role="tablist"
            aria-label="条目类型筛选"
            className="inline-flex items-center gap-0.5 rounded-lg bg-[var(--surface-subtle)] p-0.5"
          >
            {KIND_FILTER_TABS.map((tab) => {
              const active = kindFilter === tab.id;
              const count =
                tab.id === "all"
                  ? entries.length
                  : tab.id === "credential"
                    ? credentialCount
                    : noteCount;
              return (
                <button
                  key={tab.id}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setKindFilter(tab.id)}
                  className={`inline-flex items-center gap-1 rounded-md px-2.5 py-1 text-[11.5px] font-medium transition-colors duration-150 ${
                    active
                      ? "bg-[var(--accent)] text-[var(--accent-fg)]"
                      : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                  }`}
                >
                  <span>{tab.label}</span>
                  <span
                    className={`font-mono text-[10px] tabular-nums ${
                      active ? "opacity-80" : "text-[var(--text-faint)]"
                    }`}
                  >
                    {count}
                  </span>
                </button>
              );
            })}
          </div>

          {/* Search Input */}
          <div className="relative min-w-[200px] flex-1">
            <Search className="pointer-events-none absolute top-1/2 left-2.5 h-3.5 w-3.5 -translate-y-1/2 text-[var(--text-faint)]" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="搜索标题、用户名、网址或备注..."
              className="h-8 w-full rounded-lg border border-transparent bg-[var(--surface-subtle)] pr-8 pl-8 text-xs text-[var(--text-primary)] placeholder-[var(--text-faint)] transition-all duration-150 focus:border-[var(--accent)] focus:bg-[var(--surface-elevated)] focus:shadow-[0_0_0_2.5px_var(--accent-soft)] focus:outline-none"
            />
            {searchQuery && (
              <button
                type="button"
                onClick={() => setSearchQuery("")}
                title="清空搜索"
                className="absolute top-1/2 right-2 inline-flex h-5 w-5 -translate-y-1/2 items-center justify-center rounded text-[var(--text-muted)] hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
              >
                <X className="h-3 w-3" />
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Main Content Area */}
      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5">
        {accounts.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center px-6 py-10 text-center">
            <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-[var(--surface-subtle)] text-[var(--text-muted)]">
              <BookLock className="h-5 w-5" />
            </div>
            <h2 className="mt-4 text-sm font-semibold text-[var(--text-primary)]">
              请先添加邮箱账号
            </h2>
            <p className="mt-1.5 max-w-sm text-xs leading-relaxed text-[var(--text-muted)]">
              账密与记事本按邮箱账号归档，可随加密配置同步到其他设备。
            </p>
            <button
              type="button"
              onClick={onAddAccount}
              className="btn-accent mt-4 inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium"
            >
              <Plus className="h-3.5 w-3.5" />
              <span>添加第一个邮箱</span>
            </button>
          </div>
        ) : error ? (
          <div className="flex flex-col items-center justify-center py-14 text-center">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-red-500/10 text-red-600 dark:text-red-400">
              <AlertCircle className="h-5 w-5" />
            </div>
            <p className="mt-3 text-sm font-medium text-[var(--text-primary)]">
              加载条目失败
            </p>
            <p className="mt-1 max-w-md text-xs text-[var(--text-muted)]">
              {error}
            </p>
            <button
              type="button"
              onClick={() => void loadEntries()}
              className="btn-surface mt-4 inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>重试</span>
            </button>
          </div>
        ) : loading && entries.length === 0 ? (
          <div className="grid grid-cols-1 gap-3.5 xl:grid-cols-2">
            {[0, 1, 2, 3].map((idx) => (
              <div
                key={idx}
                className="space-y-3 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-elevated)] p-4"
              >
                <div className="h-4 w-40 animate-pulse rounded bg-[var(--surface-subtle)]" />
                <div className="h-3 w-2/3 animate-pulse rounded bg-[var(--surface-subtle)]" />
                <div className="h-8 w-full animate-pulse rounded bg-[var(--surface-subtle)] opacity-70" />
              </div>
            ))}
          </div>
        ) : filteredEntries.length === 0 ? (
          <div className="flex h-full flex-col items-center justify-center px-6 py-10 text-center">
            <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-[var(--surface-subtle)] text-[var(--text-muted)]">
              {kindFilter === "note" ? (
                <FileText className="h-5 w-5" />
              ) : (
                <KeyRound className="h-5 w-5" />
              )}
            </div>
            <p className="mt-3 text-sm font-medium text-[var(--text-primary)]">
              {hasActiveFilter ? "没有匹配的条目" : "暂无账密或记事条目"}
            </p>
            <p className="mt-1 max-w-sm text-xs leading-relaxed text-[var(--text-muted)]">
              {hasActiveFilter
                ? "尝试更换关键词，或清除当前邮箱与类型筛选。"
                : "为每个邮箱集中保存关联站点的登录密码、恢复码或私密备注。"}
            </p>
            <div className="mt-4 flex items-center gap-2">
              {hasActiveFilter && (
                <button
                  type="button"
                  onClick={() => {
                    setSearchQuery("");
                    setDebouncedSearch("");
                    setKindFilter("all");
                    onSelectAccountId(null);
                  }}
                  className="btn-surface inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium"
                >
                  <X className="h-3.5 w-3.5" />
                  <span>清除筛选</span>
                </button>
              )}
              <button
                type="button"
                onClick={() => openCreateModal()}
                className="btn-accent inline-flex h-8 items-center gap-1.5 rounded-lg px-3 text-xs font-medium"
              >
                <Plus className="h-3.5 w-3.5" />
                <span>新建条目</span>
              </button>
            </div>
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-3.5 xl:grid-cols-2">
            {filteredEntries.map((entry) => {
              const isRevealed = revealedIds.has(entry.id);
              const isConfirmingDelete = confirmDeleteId === entry.id;
              const isDeleting = deletingId === entry.id;
              const isCredential = entry.entryKind === "credential";
              const userCopyKey = `${entry.id}:user`;
              const passCopyKey = `${entry.id}:pass`;
              const hasFields =
                Boolean(entry.username) ||
                Boolean(entry.password) ||
                Boolean(entry.url) ||
                Boolean(entry.note.trim());

              return (
                <article
                  key={entry.id}
                  className="group flex flex-col overflow-hidden rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-elevated)] transition-colors duration-150 hover:border-[var(--border-subtle)]"
                >
                  {/* Card Header */}
                  <div className="flex items-start justify-between gap-2 px-4 pt-3.5 pb-3">
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-[11px] text-[var(--text-muted)]">
                        <span className="inline-flex items-center gap-1 font-medium text-[var(--accent-soft-fg)]">
                          {isCredential ? (
                            <KeyRound className="h-3 w-3 shrink-0" />
                          ) : (
                            <FileText className="h-3 w-3 shrink-0" />
                          )}
                          <span>{isCredential ? "账号密码" : "记事本"}</span>
                        </span>

                        <span className="text-[var(--text-faint)]">·</span>

                        <button
                          type="button"
                          onClick={() => onSelectAccountId(entry.accountId)}
                          title={`仅查看 ${entry.accountLabel} (${entry.accountEmail})`}
                          className="inline-flex max-w-[160px] items-center gap-1.5 transition-colors hover:text-[var(--text-primary)]"
                        >
                          <span
                            className="h-1.5 w-1.5 shrink-0 rounded-full"
                            style={{ backgroundColor: entry.accountColor }}
                          />
                          <span className="truncate">{entry.accountLabel}</span>
                        </button>

                        <span className="text-[var(--text-faint)]">·</span>

                        <span className="font-mono text-[10.5px] tabular-nums text-[var(--text-faint)]">
                          {formatRelativeTime(entry.updatedAt)}
                        </span>
                      </div>

                      <h2 className="mt-1.5 truncate text-[14px] font-semibold text-[var(--text-primary)] select-text">
                        {entry.title}
                      </h2>
                    </div>

                    {/* Edit / Delete Actions */}
                    <div className="flex shrink-0 items-center gap-0.5">
                      {isConfirmingDelete ? (
                        <div className="flex items-center gap-1">
                          <button
                            type="button"
                            onClick={() => void handleDeleteEntry(entry)}
                            disabled={isDeleting}
                            className="inline-flex h-7 items-center gap-1 rounded-md bg-red-600 px-2 text-[11px] font-medium text-white transition-colors hover:bg-red-700 disabled:opacity-50"
                          >
                            {isDeleting && (
                              <Loader2 className="h-3 w-3 animate-spin" />
                            )}
                            <span>确认删除</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => setConfirmDeleteId(null)}
                            disabled={isDeleting}
                            className="btn-surface inline-flex h-7 items-center rounded-md px-2 text-[11px] font-medium"
                          >
                            取消
                          </button>
                        </div>
                      ) : (
                        <>
                          <button
                            type="button"
                            onClick={() => openEditModal(entry)}
                            title="编辑条目"
                            className="inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
                          >
                            <Pencil className="h-3.5 w-3.5" />
                          </button>
                          <button
                            type="button"
                            onClick={() => setConfirmDeleteId(entry.id)}
                            title="删除条目"
                            className="inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-red-500/10 hover:text-red-600 dark:hover:text-red-400"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </>
                      )}
                    </div>
                  </div>

                  {/* Flat Hairline-Divided Credential Rows (Zero Box-in-Box Nesting) */}
                  {hasFields && (
                    <div className="divide-y divide-[var(--border-hairline)] border-t border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45">
                      {entry.username && (
                        <div className="flex items-center justify-between gap-2 px-4 py-2">
                          <div className="flex min-w-0 items-center gap-2.5 text-xs">
                            <User className="h-3.5 w-3.5 shrink-0 text-[var(--text-faint)]" />
                            <span className="truncate font-mono text-[var(--text-primary)] select-text">
                              {entry.username}
                            </span>
                          </div>
                          <button
                            type="button"
                            onClick={() =>
                              void handleCopyField(
                                userCopyKey,
                                "用户名",
                                entry.username!
                              )
                            }
                            className="inline-flex h-6 shrink-0 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                          >
                            {copiedKey === userCopyKey ? (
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
                        </div>
                      )}

                      {entry.password && (
                        <div className="flex items-center justify-between gap-2 px-4 py-2">
                          <div className="flex min-w-0 items-center gap-2.5 text-xs">
                            <KeyRound className="h-3.5 w-3.5 shrink-0 text-[var(--text-faint)]" />
                            <span className="truncate font-mono text-[var(--text-primary)] select-text">
                              {isRevealed ? entry.password : "••••••••••••"}
                            </span>
                          </div>
                          <div className="flex shrink-0 items-center gap-0.5">
                            <button
                              type="button"
                              onClick={() => toggleRevealPassword(entry.id)}
                              title={isRevealed ? "隐藏密码" : "显示密码"}
                              className="inline-flex h-6 w-6 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                            >
                              {isRevealed ? (
                                <EyeOff className="h-3.5 w-3.5" />
                              ) : (
                                <Eye className="h-3.5 w-3.5" />
                              )}
                            </button>
                            <button
                              type="button"
                              onClick={() =>
                                void handleCopyField(
                                  passCopyKey,
                                  "密码",
                                  entry.password!
                                )
                              }
                              className="inline-flex h-6 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                            >
                              {copiedKey === passCopyKey ? (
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
                          </div>
                        </div>
                      )}

                      {entry.url && (
                        <div className="flex items-center justify-between gap-2 px-4 py-2">
                          <div className="flex min-w-0 items-center gap-2.5 text-xs">
                            <Globe className="h-3.5 w-3.5 shrink-0 text-[var(--text-faint)]" />
                            <span
                              title={entry.url}
                              className="truncate font-mono text-[11.5px] text-[var(--accent-soft-fg)] select-text"
                            >
                              {entry.url}
                            </span>
                          </div>
                          <button
                            type="button"
                            onClick={() => void onOpenExternalUrl(entry.url!)}
                            className="inline-flex h-6 shrink-0 items-center gap-1 rounded-md px-2 text-[11px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-subtle-hover)] hover:text-[var(--text-primary)]"
                          >
                            <ExternalLink className="h-3 w-3" />
                            <span>打开</span>
                          </button>
                        </div>
                      )}

                      {entry.note.trim() && (
                        <div className="px-4 py-2.5 text-xs leading-relaxed text-[var(--text-secondary)]">
                          <p className="max-h-32 overflow-y-auto whitespace-pre-wrap break-words select-text">
                            {entry.note}
                          </p>
                        </div>
                      )}
                    </div>
                  )}
                </article>
              );
            })}
          </div>
        )}
      </div>

      {/* Create / Edit Entry Modal */}
      {editorOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
          onClick={() => {
            if (!saving) setEditorOpen(false);
          }}
        >
          <div
            className="flex max-h-[88vh] w-full max-w-lg flex-col overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between border-b border-[var(--border-hairline)] px-5 py-3.5">
              <div className="flex items-center gap-2">
                <BookLock className="h-4 w-4 text-[var(--accent-soft-fg)]" />
                <h2 className="text-sm font-semibold text-[var(--text-primary)]">
                  {editingEntry ? "编辑加密条目" : "新建加密条目"}
                </h2>
              </div>
              <button
                type="button"
                onClick={() => setEditorOpen(false)}
                disabled={saving}
                className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <form
              onSubmit={(e) => void handleSubmitForm(e)}
              className="min-h-0 flex-1 space-y-3.5 overflow-y-auto px-5 py-4"
            >
              {/* Owning Account */}
              <div>
                <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                  关联邮箱
                </label>
                {editingEntry ? (
                  <div className="flex h-9 items-center gap-2 rounded-lg border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-3 text-xs text-[var(--text-secondary)]">
                    <span
                      className="h-2 w-2 rounded-full"
                      style={{ backgroundColor: editingEntry.accountColor }}
                    />
                    <span className="font-medium text-[var(--text-primary)]">
                      {editingEntry.accountLabel}
                    </span>
                    <span className="truncate font-mono text-[11px] text-[var(--text-muted)]">
                      {editingEntry.accountEmail}
                    </span>
                  </div>
                ) : (
                  <select
                    value={form.accountId}
                    onChange={(e) =>
                      setForm((prev) => ({
                        ...prev,
                        accountId: e.target.value,
                      }))
                    }
                    className="input-surface h-9 w-full rounded-lg px-3 text-xs"
                  >
                    {accounts.map((acc) => (
                      <option key={acc.id} value={acc.id}>
                        {acc.label} ({acc.email})
                      </option>
                    ))}
                  </select>
                )}
              </div>

              {/* Entry Kind Toggle */}
              <div>
                <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                  条目类型
                </label>
                <div className="grid grid-cols-2 gap-1 rounded-xl bg-[var(--surface-subtle)] p-1">
                  <button
                    type="button"
                    onClick={() =>
                      setForm((prev) => ({ ...prev, entryKind: "credential" }))
                    }
                    className={`flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-medium transition-colors duration-150 ${
                      form.entryKind === "credential"
                        ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                        : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                    }`}
                  >
                    <KeyRound className="h-3.5 w-3.5" />
                    <span>账号密码</span>
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      setForm((prev) => ({ ...prev, entryKind: "note" }))
                    }
                    className={`flex items-center justify-center gap-1.5 rounded-lg py-1.5 text-xs font-medium transition-colors duration-150 ${
                      form.entryKind === "note"
                        ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-2xs"
                        : "text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                    }`}
                  >
                    <FileText className="h-3.5 w-3.5" />
                    <span>记事本 / 恢复码</span>
                  </button>
                </div>
              </div>

              {/* Title */}
              <div>
                <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                  标题 <span className="text-red-500">*</span>
                </label>
                <input
                  type="text"
                  required
                  autoFocus
                  value={form.title}
                  onChange={(e) =>
                    setForm((prev) => ({ ...prev, title: e.target.value }))
                  }
                  placeholder={
                    form.entryKind === "credential"
                      ? "例如：GitHub / OpenAI / Apple ID"
                      : "例如：2FA 恢复码 / 服务器信息"
                  }
                  className="input-surface h-9 w-full rounded-lg px-3 text-xs"
                />
              </div>

              {/* Credential Username & Password */}
              {form.entryKind === "credential" && (
                <div className="space-y-3.5">
                  <div>
                    <div className="mb-1 flex min-h-5 flex-wrap items-center justify-between gap-2">
                      <label className="text-xs font-medium text-[var(--text-secondary)]">
                        用户名 / 登录邮箱
                      </label>
                      {aliasDomains.length > 0 && (
                        <div className="flex items-center gap-1.5">
                          {aliasDomains.length > 1 && (
                            <select
                              aria-label="选择别名域名"
                              value={selectedAliasDomain || aliasDomains[0]}
                              onChange={(e) =>
                                setSelectedAliasDomain(e.target.value)
                              }
                              className="input-surface h-6 max-w-[165px] rounded-md px-1.5 font-mono text-[11px]"
                            >
                              {aliasDomains.map((domain) => (
                                <option key={domain} value={domain}>
                                  @{domain}
                                </option>
                              ))}
                            </select>
                          )}
                          <button
                            type="button"
                            onClick={() => {
                              const targetDomain =
                                selectedAliasDomain &&
                                aliasDomains.includes(selectedAliasDomain)
                                  ? selectedAliasDomain
                                  : aliasDomains[0];
                              if (!targetDomain) return;
                              const generated = generateDomainAlias(
                                targetDomain,
                                form.title
                              );
                              if (generated) {
                                setForm((prev) => ({
                                  ...prev,
                                  username: generated,
                                }));
                              }
                            }}
                            title={`基于「@${
                              selectedAliasDomain || aliasDomains[0]
                            }」生成专属别名邮箱`}
                            className="inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] font-medium text-[var(--accent-soft-fg)] transition-colors hover:bg-[var(--accent-soft)]"
                          >
                            <AtSign className="h-3 w-3" />
                            <span>生成别名</span>
                          </button>
                        </div>
                      )}
                    </div>
                    <div className="relative flex items-center">
                      <input
                        type="text"
                        value={form.username}
                        onChange={(e) =>
                          setForm((prev) => ({
                            ...prev,
                            username: e.target.value,
                          }))
                        }
                        placeholder="邮箱或用户名"
                        className={`input-surface h-9 w-full rounded-lg pl-3 font-mono text-xs ${
                          form.username.trim() ? "pr-9" : "pr-3"
                        }`}
                      />
                      {form.username.trim() && (
                        <button
                          type="button"
                          onClick={() =>
                            void handleCopyField(
                              "form:username",
                              "用户名",
                              form.username.trim()
                            )
                          }
                          title="复制用户名"
                          className="absolute right-2.5 text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                        >
                          {copiedKey === "form:username" ? (
                            <Check className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400" />
                          ) : (
                            <Copy className="h-3.5 w-3.5" />
                          )}
                        </button>
                      )}
                    </div>
                    {aliasDomains.length === 0 && (
                      <p className="mt-1 text-[11px] text-[var(--text-faint)]">
                        可在「设置 →
                        自定义域名与无限别名」添加域名后一键生成专属别名邮箱。
                      </p>
                    )}
                  </div>
                  <div>
                    <div className="mb-1 flex h-5 items-center justify-between gap-2">
                      <label className="text-xs font-medium text-[var(--text-secondary)]">
                        密码 / 密钥
                      </label>
                      <button
                        type="button"
                        onClick={() => {
                          setForm((prev) => ({
                            ...prev,
                            password: generateStrongPassword(16),
                          }));
                          setShowFormPassword(true);
                        }}
                        title="生成 16 位随机强密码"
                        className="inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] font-medium text-[var(--accent-soft-fg)] transition-colors hover:bg-[var(--accent-soft)]"
                      >
                        <Sparkles className="h-3 w-3" />
                        <span>生成强密码</span>
                      </button>
                    </div>
                    <div className="relative flex items-center">
                      <input
                        type={showFormPassword ? "text" : "password"}
                        value={form.password}
                        onChange={(e) =>
                          setForm((prev) => ({
                            ...prev,
                            password: e.target.value,
                          }))
                        }
                        placeholder="输入密码（可选）"
                        className="input-surface h-9 w-full rounded-lg pr-9 pl-3 font-mono text-xs"
                      />
                      <button
                        type="button"
                        onClick={() => setShowFormPassword((prev) => !prev)}
                        title={showFormPassword ? "隐藏密码" : "显示密码"}
                        className="absolute right-2.5 text-[var(--text-muted)] hover:text-[var(--text-primary)]"
                      >
                        {showFormPassword ? (
                          <EyeOff className="h-3.5 w-3.5" />
                        ) : (
                          <Eye className="h-3.5 w-3.5" />
                        )}
                      </button>
                    </div>
                  </div>
                </div>
              )}

              {/* HTTPS URL */}
              <div>
                <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                  网站链接（仅支持 https://，可选）
                </label>
                <input
                  type="url"
                  value={form.url}
                  onChange={(e) =>
                    setForm((prev) => ({ ...prev, url: e.target.value }))
                  }
                  placeholder="https://example.com/login"
                  className="input-surface h-9 w-full rounded-lg px-3 font-mono text-xs"
                />
              </div>

              {/* Note */}
              <div>
                <label className="mb-1 block text-xs font-medium text-[var(--text-secondary)]">
                  {form.entryKind === "note" ? "正文 / 备注内容" : "备注"}
                </label>
                <textarea
                  rows={form.entryKind === "note" ? 5 : 3}
                  value={form.note}
                  onChange={(e) =>
                    setForm((prev) => ({ ...prev, note: e.target.value }))
                  }
                  placeholder={
                    form.entryKind === "note"
                      ? "记录安全问题答案、备用恢复码、许可证密钥等..."
                      : "补充说明、安全提示或绑定手机号..."
                  }
                  className="input-surface w-full resize-y rounded-lg p-2.5 text-xs leading-relaxed"
                />
              </div>

              {formError && (
                <div className="flex items-start gap-2 rounded-xl border border-red-500/25 bg-red-500/[0.08] px-3 py-2 text-xs text-red-700 dark:text-red-300">
                  <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
                  <span>{formError}</span>
                </div>
              )}

              <div className="flex items-center justify-end gap-2 border-t border-[var(--border-hairline)] pt-3.5">
                <button
                  type="button"
                  onClick={() => setEditorOpen(false)}
                  disabled={saving}
                  className="inline-flex h-8.5 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
                >
                  取消
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="btn-accent inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium disabled:opacity-50"
                >
                  {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                  <span>{editingEntry ? "保存更改" : "加密保存"}</span>
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </main>
  );
}
