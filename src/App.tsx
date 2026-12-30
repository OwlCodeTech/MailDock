import { useCallback, useEffect, useRef, useState } from "react";
import { AccountModal } from "./components/AccountModal";
import { FilesPanel } from "./components/FilesPanel";
import { MessageList } from "./components/MessageList";
import { MessageReader } from "./components/MessageReader";
import { SettingsModal } from "./components/SettingsModal";
import { Sidebar } from "./components/Sidebar";
import { ToastContainer } from "./components/Toast";
import { VaultPanel } from "./components/VaultPanel";
import {
  DEFAULT_FOLDER_COUNTS,
  FOLDER_LABELS,
  formatByteSize,
} from "./lib/format";
import {
  applyThemeAndAccent,
  normalizeAccentColor,
  readCachedThemePreference,
} from "./lib/theme";
import {
  copyToClipboard,
  deleteLocalAttachmentFile,
  downloadAttachment,
  formatError,
  getFolderCounts,
  getMessageDetail,
  getSettings,
  isTauriRuntime,
  listAccounts,
  listMessages,
  markAllRead,
  markMessageRead,
  markMessageStarred,
  onMailUpdated,
  onNewOtp,
  onSyncStatus,
  openExternalUrl,
  openLocalAttachment,
  revealLocalAttachment,
  syncAccountNow,
  syncAllNow,
  syncFolderNow,
  syncProviderGroupNow,
  updateSettings,
} from "./lib/tauri";
import {
  DEFAULT_SETTINGS,
  type AccountSummary,
  type AppSettingsView,
  type AttachmentSummary,
  type FolderCounts,
  type FolderKind,
  type MailCategory,
  type MessageDetail,
  type MessageFilter,
  type MessageSummary,
  type ProviderKind,
  type QuickViewMode,
  type SettingsSection,
  type SyncStatusEvent,
  type ThemeMode,
  type ToastItem,
  type ViewScope,
  type WorkspaceMode,
} from "./types";

const THEME_CYCLE: ThemeMode[] = ["system", "light", "dark"];
const MESSAGE_PAGE_SIZE = 50;

const SIDEBAR_WIDTH_KEY = "maildock:sidebar-width";
const SIDEBAR_COLLAPSED_KEY = "maildock:sidebar-collapsed";
const LIST_WIDTH_KEY = "maildock:list-width";
const SIDEBAR_MIN = 216;
const SIDEBAR_MAX = 340;
const SIDEBAR_DEFAULT = 256;
const LIST_MIN = 300;
const LIST_MAX = 520;
const LIST_DEFAULT = 376;

function clamp(val: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, val));
}

function readStoredWidth(
  key: string,
  fallback: number,
  min: number,
  max: number
): number {
  try {
    const raw = window.localStorage.getItem(key);
    if (!raw) return fallback;
    const parsed = Number.parseInt(raw, 10);
    if (Number.isFinite(parsed)) {
      return clamp(parsed, min, max);
    }
  } catch {
    // Ignore storage read errors
  }
  return fallback;
}

function readStoredBool(key: string, fallback: boolean): boolean {
  try {
    const raw = window.localStorage.getItem(key);
    if (raw === "true") return true;
    if (raw === "false") return false;
  } catch {
    // Ignore storage read errors
  }
  return fallback;
}

function getScopeQueryParams(scope: ViewScope): {
  accountId: string | null;
  providers: ProviderKind[] | null;
} {
  if (scope.kind === "account") {
    return { accountId: scope.accountId, providers: null };
  }
  if (scope.kind === "provider") {
    return { accountId: null, providers: scope.providers };
  }
  return { accountId: null, providers: null };
}

export default function App() {
  const [accounts, setAccounts] = useState<AccountSummary[]>([]);
  const [settings, setSettings] = useState<AppSettingsView>(() => {
    const cached = readCachedThemePreference();
    return {
      ...DEFAULT_SETTINGS,
      theme: cached.theme,
      accentColor: cached.accentColor,
    };
  });
  const [workspaceMode, setWorkspaceMode] = useState<WorkspaceMode>("mail");
  const [vaultAccountFilter, setVaultAccountFilter] = useState<string | null>(
    null
  );
  const [filesAccountFilter, setFilesAccountFilter] = useState<string | null>(
    null
  );
  const [viewScope, setViewScope] = useState<ViewScope>({ kind: "all" });
  const [quickView, setQuickView] = useState<QuickViewMode>("folder");
  const [activeFolder, setActiveFolder] = useState<FolderKind>("inbox");
  const [activeCategory, setActiveCategory] = useState<MailCategory | null>(
    null
  );
  const [folderCounts, setFolderCounts] = useState<FolderCounts>(
    DEFAULT_FOLDER_COUNTS
  );

  // Resizable & Collapsible Pane Widths
  const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(() =>
    readStoredBool(SIDEBAR_COLLAPSED_KEY, false)
  );
  const [sidebarWidth, setSidebarWidth] = useState<number>(() =>
    readStoredWidth(SIDEBAR_WIDTH_KEY, SIDEBAR_DEFAULT, SIDEBAR_MIN, SIDEBAR_MAX)
  );
  const [listWidth, setListWidth] = useState<number>(() =>
    readStoredWidth(LIST_WIDTH_KEY, LIST_DEFAULT, LIST_MIN, LIST_MAX)
  );
  const [draggingPane, setDraggingPane] = useState<"sidebar" | "list" | null>(
    null
  );
  const dragStartRef = useRef<{
    pane: "sidebar" | "list";
    startX: number;
    startWidth: number;
  } | null>(null);
  const sidebarWidthRef = useRef(sidebarWidth);
  const listWidthRef = useRef(listWidth);

  useEffect(() => {
    sidebarWidthRef.current = sidebarWidth;
  }, [sidebarWidth]);

  useEffect(() => {
    listWidthRef.current = listWidth;
  }, [listWidth]);

  useEffect(() => {
    try {
      window.localStorage.setItem(
        SIDEBAR_COLLAPSED_KEY,
        String(sidebarCollapsed)
      );
    } catch {
      // Ignore storage write errors
    }
  }, [sidebarCollapsed]);

  // Theme & Dark Reader
  const [isDarkTheme, setIsDarkTheme] = useState<boolean>(() => {
    if (typeof window === "undefined") return false;
    return window.matchMedia("(prefers-color-scheme: dark)").matches;
  });
  const [useDarkReader, setUseDarkReader] = useState<boolean>(true);
  const effectiveDarkMode = isDarkTheme && useDarkReader;

  const [messages, setMessages] = useState<MessageSummary[]>([]);
  const [messagesLoading, setMessagesLoading] = useState(false);
  const [hasMoreMessages, setHasMoreMessages] = useState(false);
  const [loadingMoreMessages, setLoadingMoreMessages] = useState(false);

  const [searchQuery, setSearchQuery] = useState("");
  const [debouncedSearch, setDebouncedSearch] = useState("");

  const [selectedMessageId, setSelectedMessageId] = useState<string | null>(
    null
  );
  const [messageDetail, setMessageDetail] = useState<MessageDetail | null>(
    null
  );
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailLoadingImages, setDetailLoadingImages] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const [syncStatusMap, setSyncStatusMap] = useState<
    Record<string, SyncStatusEvent>
  >({});
  const [isSyncingAll, setIsSyncingAll] = useState(false);
  const [syncingFolder, setSyncingFolder] = useState<FolderKind | null>(null);

  // Modals
  const [accountModalOpen, setAccountModalOpen] = useState(false);
  const [editingAccount, setEditingAccount] = useState<AccountSummary | null>(
    null
  );
  const [initialPreset, setInitialPreset] = useState<ProviderKind | undefined>(
    undefined
  );
  const [settingsModalOpen, setSettingsModalOpen] = useState(false);
  const [settingsSection, setSettingsSection] =
    useState<SettingsSection>("proxy");

  // Toasts
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastTimersRef = useRef<Map<string, number>>(new Map());

  const searchInputRef = useRef<HTMLInputElement>(null);
  const messagesReqIdRef = useRef(0);
  const countsReqIdRef = useRef(0);
  const detailReqIdRef = useRef(0);

  const dismissToast = useCallback((id: string) => {
    const timer = toastTimersRef.current.get(id);
    if (timer !== undefined) {
      window.clearTimeout(timer);
      toastTimersRef.current.delete(id);
    }
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const pushToast = useCallback(
    (
      toast:
        | Omit<Extract<ToastItem, { kind: "success" | "info" | "error" }>, "id">
        | Omit<Extract<ToastItem, { kind: "otp" }>, "id">,
      durationMs?: number
    ) => {
      const id = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
      const fullToast = { ...toast, id } as ToastItem;
      setToasts((prev) => [...prev.slice(-3), fullToast]);

      const timeout = durationMs ?? (toast.kind === "otp" ? 9000 : 3200);
      const timer = window.setTimeout(() => {
        dismissToast(id);
      }, timeout);
      toastTimersRef.current.set(id, timer);
    },
    [dismissToast]
  );

  useEffect(() => {
    const timers = toastTimersRef.current;
    return () => {
      timers.forEach((timer) => window.clearTimeout(timer));
      timers.clear();
    };
  }, []);

  // Pane drag-resize handlers
  useEffect(() => {
    if (!draggingPane) return;

    const handleMouseMove = (e: MouseEvent) => {
      const state = dragStartRef.current;
      if (!state) return;
      const delta = e.clientX - state.startX;
      if (state.pane === "sidebar") {
        setSidebarWidth(clamp(state.startWidth + delta, SIDEBAR_MIN, SIDEBAR_MAX));
      } else {
        setListWidth(clamp(state.startWidth + delta, LIST_MIN, LIST_MAX));
      }
    };

    const handleMouseUp = () => {
      const state = dragStartRef.current;
      if (state) {
        try {
          if (state.pane === "sidebar") {
            window.localStorage.setItem(
              SIDEBAR_WIDTH_KEY,
              String(sidebarWidthRef.current)
            );
          } else {
            window.localStorage.setItem(
              LIST_WIDTH_KEY,
              String(listWidthRef.current)
            );
          }
        } catch {
          // Ignore storage write errors
        }
      }
      dragStartRef.current = null;
      setDraggingPane(null);
    };

    window.addEventListener("mousemove", handleMouseMove);
    window.addEventListener("mouseup", handleMouseUp);
    return () => {
      window.removeEventListener("mousemove", handleMouseMove);
      window.removeEventListener("mouseup", handleMouseUp);
    };
  }, [draggingPane]);

  const startResize = (pane: "sidebar" | "list", e: React.MouseEvent) => {
    e.preventDefault();
    dragStartRef.current = {
      pane,
      startX: e.clientX,
      startWidth: pane === "sidebar" ? sidebarWidth : listWidth,
    };
    setDraggingPane(pane);
  };

  // Theme & Accent application (Tailwind v4 class-based dark mode + CSS accent tokens)
  useEffect(() => {
    const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");

    const syncTheme = () => {
      const { isDark } = applyThemeAndAccent(
        settings.theme,
        settings.accentColor,
        true
      );
      setIsDarkTheme(isDark);
    };

    syncTheme();
    mediaQuery.addEventListener("change", syncTheme);
    return () => mediaQuery.removeEventListener("change", syncTheme);
  }, [settings.theme, settings.accentColor]);

  // Debounce search input
  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedSearch(searchQuery);
    }, 180);
    return () => window.clearTimeout(timer);
  }, [searchQuery]);

  // Fetch accounts
  const refreshAccounts = useCallback(async () => {
    if (!isTauriRuntime()) return;
    try {
      const list = await listAccounts();
      setAccounts(list);
    } catch (err) {
      pushToast({
        kind: "error",
        title: "加载邮箱列表失败",
        description: formatError(err),
      });
    }
  }, [pushToast]);

  // Fetch folder counts for active scope
  const refreshFolderCounts = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++countsReqIdRef.current;
    const { accountId, providers } = getScopeQueryParams(viewScope);
    try {
      const counts = await getFolderCounts(accountId, providers);
      if (reqId === countsReqIdRef.current) {
        setFolderCounts(counts);
      }
    } catch {
      // Non-fatal; keep previous counts
    }
  }, [viewScope]);

  const buildMessageFilter = useCallback(
    (offset: number, limit: number): MessageFilter => {
      const { accountId, providers } = getScopeQueryParams(viewScope);
      const trimmedSearch = debouncedSearch.trim()
        ? debouncedSearch.trim()
        : null;
      if (quickView === "unread") {
        return {
          accountId,
          providers,
          folder: null,
          unreadOnly: true,
          starredOnly: null,
          category: activeCategory,
          search: trimmedSearch,
          otpOnly: null,
          limit,
          offset,
        };
      }
      if (quickView === "starred") {
        return {
          accountId,
          providers,
          folder: null,
          unreadOnly: null,
          starredOnly: true,
          category: activeCategory,
          search: trimmedSearch,
          otpOnly: null,
          limit,
          offset,
        };
      }
      return {
        accountId,
        providers,
        folder: activeFolder,
        unreadOnly: null,
        starredOnly: null,
        category: activeCategory,
        search: trimmedSearch,
        otpOnly: null,
        limit,
        offset,
      };
    },
    [viewScope, quickView, activeFolder, activeCategory, debouncedSearch]
  );

  // Fetch messages for current scope, quick view / folder & filters
  const refreshMessages = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++messagesReqIdRef.current;
    setMessagesLoading(true);
    setLoadingMoreMessages(false);
    try {
      const result = await listMessages(
        buildMessageFilter(0, MESSAGE_PAGE_SIZE)
      );
      if (reqId === messagesReqIdRef.current) {
        setMessages(result);
        setHasMoreMessages(result.length >= MESSAGE_PAGE_SIZE);
      }
    } catch (err) {
      if (reqId === messagesReqIdRef.current) {
        pushToast({
          kind: "error",
          title: "加载邮件列表失败",
          description: formatError(err),
        });
      }
    } finally {
      if (reqId === messagesReqIdRef.current) {
        setMessagesLoading(false);
      }
    }
  }, [buildMessageFilter, pushToast]);

  // Paginated load more for current message filter
  const loadMoreMessages = useCallback(async () => {
    if (
      !isTauriRuntime() ||
      messagesLoading ||
      loadingMoreMessages ||
      !hasMoreMessages
    ) {
      return;
    }
    const reqId = messagesReqIdRef.current;
    setLoadingMoreMessages(true);
    try {
      const result = await listMessages(
        buildMessageFilter(messages.length, MESSAGE_PAGE_SIZE)
      );
      if (reqId === messagesReqIdRef.current) {
        setMessages((prev) => {
          const seen = new Set(prev.map((m) => m.id));
          const appended = result.filter((m) => !seen.has(m.id));
          return [...prev, ...appended];
        });
        setHasMoreMessages(result.length >= MESSAGE_PAGE_SIZE);
      }
    } catch (err) {
      if (reqId === messagesReqIdRef.current) {
        pushToast({
          kind: "error",
          title: "加载更多邮件失败",
          description: formatError(err),
        });
      }
    } finally {
      if (reqId === messagesReqIdRef.current) {
        setLoadingMoreMessages(false);
      }
    }
  }, [
    messagesLoading,
    loadingMoreMessages,
    hasMoreMessages,
    buildMessageFilter,
    messages.length,
    pushToast,
  ]);

  // Initial load of settings & accounts
  useEffect(() => {
    if (!isTauriRuntime()) return;
    void (async () => {
      const [settingsRes, accountsRes] = await Promise.allSettled([
        getSettings(),
        listAccounts(),
      ]);
      if (settingsRes.status === "fulfilled") {
        setSettings(settingsRes.value);
      }
      if (accountsRes.status === "fulfilled") {
        setAccounts(accountsRes.value);
      } else {
        pushToast({
          kind: "error",
          title: "初始化数据失败",
          description: formatError(accountsRes.reason),
        });
      }
    })();
  }, [pushToast]);

  // Reload folder counts whenever scope changes
  useEffect(() => {
    void refreshFolderCounts();
  }, [refreshFolderCounts]);

  // Reload messages whenever scope/folder/filters change
  useEffect(() => {
    void refreshMessages();
  }, [refreshMessages]);

  // Load message detail
  const loadMessageDetailById = useCallback(
    async (
      messageId: string,
      loadRemoteImages: boolean,
      darkModeOverride?: boolean
    ) => {
      if (!isTauriRuntime()) return;
      const reqId = ++detailReqIdRef.current;
      const darkMode = darkModeOverride ?? effectiveDarkMode;
      if (loadRemoteImages) {
        setDetailLoadingImages(true);
      } else {
        setDetailLoading(true);
        setDetailError(null);
      }
      try {
        const detail = await getMessageDetail(
          messageId,
          loadRemoteImages,
          darkMode
        );
        if (reqId === detailReqIdRef.current) {
          setMessageDetail(detail);
          setDetailError(null);
        }
      } catch (err) {
        if (reqId === detailReqIdRef.current) {
          const errText = formatError(err);
          if (loadRemoteImages) {
            pushToast({
              kind: "error",
              title: "加载远程图片失败",
              description: errText,
            });
          } else {
            setMessageDetail(null);
            setDetailError(errText);
          }
        }
      } finally {
        if (reqId === detailReqIdRef.current) {
          setDetailLoading(false);
          setDetailLoadingImages(false);
        }
      }
    },
    [effectiveDarkMode, pushToast]
  );

  // Re-fetch currently open message when dark mode surface changes
  const prevEffectiveDarkRef = useRef(effectiveDarkMode);
  useEffect(() => {
    if (prevEffectiveDarkRef.current === effectiveDarkMode) return;
    prevEffectiveDarkRef.current = effectiveDarkMode;
    if (selectedMessageId && isTauriRuntime()) {
      void loadMessageDetailById(
        selectedMessageId,
        messageDetail?.remoteImagesLoaded ?? false,
        effectiveDarkMode
      );
    }
  }, [
    effectiveDarkMode,
    selectedMessageId,
    messageDetail?.remoteImagesLoaded,
    loadMessageDetailById,
  ]);

  const handleToggleDarkReader = useCallback(() => {
    setUseDarkReader((prev) => !prev);
  }, []);

  // Select a message from list
  const handleSelectMessage = useCallback(
    (msg: MessageSummary) => {
      setSelectedMessageId(msg.id);
      void loadMessageDetailById(msg.id, false);

      if (!msg.isReadLocal && isTauriRuntime()) {
        // Optimistic UI update
        setMessages((prev) =>
          prev.map((m) => (m.id === msg.id ? { ...m, isReadLocal: true } : m))
        );
        if (msg.folder === "inbox") {
          setAccounts((prev) =>
            prev.map((acc) =>
              acc.id === msg.accountId
                ? { ...acc, unreadCount: Math.max(0, acc.unreadCount - 1) }
                : acc
            )
          );
          setFolderCounts((prev) => ({
            ...prev,
            inboxUnread: Math.max(0, prev.inboxUnread - 1),
            allUnread: Math.max(0, prev.allUnread - 1),
          }));
        } else if (msg.folder === "junk") {
          setFolderCounts((prev) => ({
            ...prev,
            junkUnread: Math.max(0, prev.junkUnread - 1),
            allUnread: Math.max(0, prev.allUnread - 1),
          }));
        } else if (msg.folder === "trash") {
          setFolderCounts((prev) => ({
            ...prev,
            trashUnread: Math.max(0, prev.trashUnread - 1),
            allUnread: Math.max(0, prev.allUnread - 1),
          }));
        } else {
          setFolderCounts((prev) => ({
            ...prev,
            allUnread: Math.max(0, prev.allUnread - 1),
          }));
        }
        void markMessageRead(msg.id, true)
          .then(() => refreshFolderCounts())
          .catch(() => {
            void refreshAccounts();
            void refreshFolderCounts();
            void refreshMessages();
          });
      }
    },
    [loadMessageDetailById, refreshAccounts, refreshFolderCounts, refreshMessages]
  );

  const handleToggleRead = useCallback(
    async (messageId: string, nextIsRead: boolean) => {
      if (!isTauriRuntime()) return;
      try {
        await markMessageRead(messageId, nextIsRead);
        setMessages((prev) =>
          prev.map((m) =>
            m.id === messageId ? { ...m, isReadLocal: nextIsRead } : m
          )
        );
        setMessageDetail((prev) =>
          prev && prev.summary.id === messageId
            ? {
                ...prev,
                summary: { ...prev.summary, isReadLocal: nextIsRead },
              }
            : prev
        );
        await Promise.all([refreshAccounts(), refreshFolderCounts()]);
      } catch (err) {
        pushToast({
          kind: "error",
          title: "更新已读状态失败",
          description: formatError(err),
        });
      }
    },
    [refreshAccounts, refreshFolderCounts, pushToast]
  );

  const handleToggleStar = useCallback(
    async (messageId: string, nextStarred: boolean) => {
      if (!isTauriRuntime()) return;

      const existingInList = messages.find((m) => m.id === messageId) ?? null;
      const existingInDetail =
        messageDetail?.summary.id === messageId ? messageDetail.summary : null;
      const prevStarred =
        existingInList?.isStarred ?? existingInDetail?.isStarred ?? !nextStarred;
      if (prevStarred === nextStarred) return;

      const delta = nextStarred ? 1 : -1;

      if (quickView === "starred" && !nextStarred) {
        setMessages((prev) => prev.filter((m) => m.id !== messageId));
      } else {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === messageId ? { ...m, isStarred: nextStarred } : m
          )
        );
      }

      setMessageDetail((prev) =>
        prev && prev.summary.id === messageId
          ? {
              ...prev,
              summary: { ...prev.summary, isStarred: nextStarred },
            }
          : prev
      );

      setFolderCounts((prev) => ({
        ...prev,
        starred: Math.max(0, prev.starred + delta),
      }));

      try {
        await markMessageStarred(messageId, nextStarred);
        void refreshFolderCounts();
        if (quickView === "starred" && nextStarred) {
          void refreshMessages();
        }
      } catch (err) {
        if (quickView === "starred" && !nextStarred && existingInList) {
          setMessages((prev) => {
            if (prev.some((m) => m.id === messageId)) return prev;
            return [...prev, existingInList].sort(
              (a, b) => b.dateTs - a.dateTs
            );
          });
        } else {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === messageId ? { ...m, isStarred: prevStarred } : m
            )
          );
        }

        setMessageDetail((prev) =>
          prev && prev.summary.id === messageId
            ? {
                ...prev,
                summary: { ...prev.summary, isStarred: prevStarred },
              }
            : prev
        );

        setFolderCounts((prev) => ({
          ...prev,
          starred: Math.max(0, prev.starred - delta),
        }));

        pushToast({
          kind: "error",
          title: nextStarred ? "添加星标失败" : "取消星标失败",
          description: formatError(err),
        });
      }
    },
    [
      messages,
      messageDetail,
      quickView,
      refreshFolderCounts,
      refreshMessages,
      pushToast,
    ]
  );

  const handleMarkAllRead = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const { accountId, providers } = getScopeQueryParams(viewScope);
    try {
      if (quickView === "starred") {
        const unreadStarred = messages.filter((m) => !m.isReadLocal);
        await Promise.all(
          unreadStarred.map((m) => markMessageRead(m.id, true))
        );
      } else {
        await markAllRead(
          accountId,
          providers,
          quickView === "folder" ? activeFolder : null
        );
      }
      setMessages((prev) => prev.map((m) => ({ ...m, isReadLocal: true })));
      setMessageDetail((prev) =>
        prev
          ? { ...prev, summary: { ...prev.summary, isReadLocal: true } }
          : prev
      );
      await Promise.all([refreshAccounts(), refreshFolderCounts()]);
      pushToast({ kind: "success", title: "已全部标记为已读" });
    } catch (err) {
      pushToast({
        kind: "error",
        title: "批量标记已读失败",
        description: formatError(err),
      });
    }
  }, [
    viewScope,
    quickView,
    activeFolder,
    messages,
    refreshAccounts,
    refreshFolderCounts,
    pushToast,
  ]);

  const handleSyncFolder = useCallback(
    async (folder: FolderKind, silent = false) => {
      if (!isTauriRuntime() || accounts.length === 0) return;
      const { accountId, providers } = getScopeQueryParams(viewScope);
      setSyncingFolder(folder);
      try {
        const results = await syncFolderNow(folder, accountId, providers);
        setSyncStatusMap((prev) => {
          const next = { ...prev };
          for (const ev of results) {
            next[ev.accountId] = ev;
          }
          return next;
        });
        await Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(),
        ]);
        if (!silent) {
          const totalNew = results.reduce((sum, r) => sum + r.newCount, 0);
          const failedCount = results.filter((r) => r.state === "error").length;
          if (failedCount > 0) {
            pushToast({
              kind: "error",
              title: `${FOLDER_LABELS[folder]}同步部分失败`,
              description: `${failedCount} 个邮箱出现错误，请查看列表顶部诊断栏`,
            });
          } else if (totalNew > 0) {
            pushToast({
              kind: "success",
              title: `${FOLDER_LABELS[folder]}同步完成，拉取 ${totalNew} 封新邮件`,
            });
          } else {
            pushToast({
              kind: "info",
              title: `${FOLDER_LABELS[folder]}已是最新`,
            });
          }
        }
      } catch (err) {
        if (!silent) {
          pushToast({
            kind: "error",
            title: `同步${FOLDER_LABELS[folder]}失败`,
            description: formatError(err),
          });
        }
      } finally {
        setSyncingFolder((current) => (current === folder ? null : current));
      }
    },
    [
      accounts.length,
      viewScope,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
      pushToast,
    ]
  );

  const handleSelectQuickView = useCallback((nextView: QuickViewMode) => {
    setWorkspaceMode("mail");
    setQuickView(nextView);
    if (nextView === "folder") {
      setActiveFolder("inbox");
    }
  }, []);

  const handleSelectFolder = useCallback(
    (nextFolder: FolderKind) => {
      setWorkspaceMode("mail");
      setQuickView("folder");
      setActiveFolder(nextFolder);
      if (nextFolder === "inbox" || accounts.length === 0 || !isTauriRuntime()) {
        return;
      }
      const cachedCount =
        nextFolder === "junk"
          ? folderCounts.junk
          : nextFolder === "sent"
            ? folderCounts.sent
            : nextFolder === "drafts"
              ? folderCounts.drafts
              : folderCounts.trash;
      if (cachedCount === 0) {
        void handleSyncFolder(nextFolder, true);
      }
    },
    [accounts.length, folderCounts, handleSyncFolder]
  );

  const handleSyncAccount = useCallback(
    async (accountId: string) => {
      if (!isTauriRuntime()) return;
      setSyncStatusMap((prev) => ({
        ...prev,
        [accountId]: {
          accountId,
          state: "syncing",
          error: null,
          syncedAt: prev[accountId]?.syncedAt ?? null,
          newCount: 0,
        },
      }));
      try {
        const result = await syncAccountNow(accountId);
        setSyncStatusMap((prev) => ({ ...prev, [accountId]: result }));
        await Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(),
        ]);
        if (result.state === "error" && result.error) {
          pushToast({
            kind: "error",
            title: "邮箱同步失败",
            description: result.error,
          });
        } else if (result.newCount > 0) {
          pushToast({
            kind: "success",
            title: `同步完成，收到 ${result.newCount} 封新邮件`,
          });
        }
      } catch (err) {
        const errMsg = formatError(err);
        setSyncStatusMap((prev) => ({
          ...prev,
          [accountId]: {
            accountId,
            state: "error",
            error: errMsg,
            syncedAt: prev[accountId]?.syncedAt ?? null,
            newCount: 0,
          },
        }));
        pushToast({
          kind: "error",
          title: "同步请求失败",
          description: errMsg,
        });
      }
    },
    [refreshAccounts, refreshFolderCounts, refreshMessages, pushToast]
  );

  const handleSyncProviderGroup = useCallback(
    async (providers: ProviderKind[]) => {
      if (!isTauriRuntime()) return;
      const targetIds = accounts
        .filter((a) => a.enabled && providers.includes(a.provider))
        .map((a) => a.id);
      if (targetIds.length === 0) return;

      setSyncStatusMap((prev) => {
        const next = { ...prev };
        for (const id of targetIds) {
          next[id] = {
            accountId: id,
            state: "syncing",
            error: null,
            syncedAt: prev[id]?.syncedAt ?? null,
            newCount: 0,
          };
        }
        return next;
      });

      try {
        const results = await syncProviderGroupNow(
          providers,
          quickView === "folder" ? activeFolder : "inbox"
        );
        setSyncStatusMap((prev) => {
          const next = { ...prev };
          for (const ev of results) {
            next[ev.accountId] = ev;
          }
          return next;
        });
        await Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(),
        ]);
        const totalNew = results.reduce((sum, r) => sum + r.newCount, 0);
        const failedCount = results.filter((r) => r.state === "error").length;
        if (failedCount > 0) {
          pushToast({
            kind: "error",
            title: `${failedCount} 个分组邮箱同步失败`,
            description: "请查看列表顶部错误诊断栏",
          });
        } else if (totalNew > 0) {
          pushToast({
            kind: "success",
            title: `分组同步完成，收到 ${totalNew} 封新邮件`,
          });
        } else {
          pushToast({ kind: "info", title: "该分组邮箱已是最新" });
        }
      } catch (err) {
        pushToast({
          kind: "error",
          title: "分组同步失败",
          description: formatError(err),
        });
        await refreshAccounts();
      }
    },
    [
      accounts,
      quickView,
      activeFolder,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
      pushToast,
    ]
  );

  const handleRefreshAll = useCallback(async () => {
    if (!isTauriRuntime() || accounts.length === 0 || isSyncingAll) return;
    setIsSyncingAll(true);
    try {
      const results =
        quickView === "folder" && activeFolder !== "inbox"
          ? await syncFolderNow(activeFolder, null, null)
          : await syncAllNow();
      setSyncStatusMap((prev) => {
        const next = { ...prev };
        for (const ev of results) {
          next[ev.accountId] = ev;
        }
        return next;
      });
      await Promise.all([
        refreshAccounts(),
        refreshFolderCounts(),
        refreshMessages(),
      ]);
      const totalNew = results.reduce((sum, r) => sum + r.newCount, 0);
      const failedCount = results.filter((r) => r.state === "error").length;
      if (failedCount > 0) {
        pushToast({
          kind: "error",
          title: `${failedCount} 个邮箱同步失败`,
          description: "请查看邮件列表顶部的诊断提示",
        });
      } else if (totalNew > 0) {
        pushToast({
          kind: "success",
          title: `同步完成，共收到 ${totalNew} 封新邮件`,
        });
      } else {
        pushToast({ kind: "info", title: "所有邮箱已是最新" });
      }
    } catch (err) {
      pushToast({
        kind: "error",
        title: "刷新失败",
        description: formatError(err),
      });
    } finally {
      setIsSyncingAll(false);
    }
  }, [
    accounts.length,
    isSyncingAll,
    quickView,
    activeFolder,
    refreshAccounts,
    refreshFolderCounts,
    refreshMessages,
    pushToast,
  ]);

  const handleCopyOtp = useCallback(
    async (code: string) => {
      try {
        await copyToClipboard(code);
        pushToast({
          kind: "success",
          title: "验证码已复制",
          description: code,
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: "复制失败",
          description: formatError(err),
        });
        throw err;
      }
    },
    [pushToast]
  );

  const handleCopyLatestOtp = useCallback(async () => {
    try {
      let latestOtpMsg: MessageSummary | null = null;
      for (const msg of messages) {
        if (msg.otpCode) {
          if (!latestOtpMsg || msg.dateTs > latestOtpMsg.dateTs) {
            latestOtpMsg = msg;
          }
        }
      }

      if (!latestOtpMsg && isTauriRuntime()) {
        const fallback = await listMessages({
          otpOnly: true,
          folder: "inbox",
          limit: 1,
        });
        latestOtpMsg = fallback[0] ?? null;
      }

      if (!latestOtpMsg || !latestOtpMsg.otpCode) {
        pushToast({
          kind: "info",
          title: "当前没有可复制的验证码",
        });
        return;
      }

      await copyToClipboard(latestOtpMsg.otpCode);
      const sender = latestOtpMsg.fromName.trim() || latestOtpMsg.fromEmail;
      pushToast({
        kind: "success",
        title: `已复制最新验证码 ${latestOtpMsg.otpCode} · 来自 ${sender}`,
      });
    } catch (err) {
      pushToast({
        kind: "error",
        title: "复制最新验证码失败",
        description: formatError(err),
      });
    }
  }, [messages, pushToast]);

  const handleOpenExternalUrl = useCallback(
    async (url: string) => {
      try {
        if (isTauriRuntime()) {
          await openExternalUrl(url);
        } else {
          window.open(url, "_blank", "noopener,noreferrer");
        }
      } catch (err) {
        pushToast({
          kind: "error",
          title: "打开外部链接失败",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleCycleTheme = useCallback(async () => {
    const idx = THEME_CYCLE.indexOf(settings.theme);
    const nextTheme = THEME_CYCLE[(idx + 1) % THEME_CYCLE.length];
    setSettings((prev) => ({ ...prev, theme: nextTheme }));
    if (!isTauriRuntime()) return;
    try {
      const updated = await updateSettings({ theme: nextTheme });
      setSettings(updated);
    } catch (err) {
      pushToast({
        kind: "error",
        title: "保存主题设置失败",
        description: formatError(err),
      });
    }
  }, [settings.theme, pushToast]);

  const handlePreviewAccent = useCallback(
    (nextAccent: string) => {
      applyThemeAndAccent(settings.theme, nextAccent, false);
    },
    [settings.theme]
  );

  const handleChangeAccent = useCallback(
    async (nextAccent: string) => {
      const normalized = normalizeAccentColor(nextAccent);
      setSettings((prev) => ({ ...prev, accentColor: normalized }));
      if (!isTauriRuntime()) return;
      try {
        const updated = await updateSettings({ accentColor: normalized });
        setSettings(updated);
      } catch (err) {
        pushToast({
          kind: "error",
          title: "保存主题色失败",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleOpenMessageFromToast = useCallback(
    (messageId: string) => {
      setWorkspaceMode("mail");
      setSelectedMessageId(messageId);
      void loadMessageDetailById(messageId, false);
      void markMessageRead(messageId, true)
        .then(() =>
          Promise.all([
            refreshAccounts(),
            refreshFolderCounts(),
            refreshMessages(),
          ])
        )
        .catch(() => {});
    },
    [loadMessageDetailById, refreshAccounts, refreshFolderCounts, refreshMessages]
  );

  const handleCopyLabeledText = useCallback(
    async (label: string, value: string) => {
      try {
        await copyToClipboard(value);
        pushToast({
          kind: "success",
          title: `已复制${label}`,
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: `复制${label}失败`,
          description: formatError(err),
        });
        throw err;
      }
    },
    [pushToast]
  );

  const handleOpenVault = useCallback(
    (accountId?: string | null) => {
      if (accountId !== undefined) {
        setVaultAccountFilter(accountId);
      } else if (workspaceMode !== "vault") {
        setVaultAccountFilter(
          viewScope.kind === "account" ? viewScope.accountId : null
        );
      }
      setWorkspaceMode("vault");
    },
    [workspaceMode, viewScope]
  );

  const handleOpenFiles = useCallback(
    (accountId?: string | null) => {
      if (accountId !== undefined) {
        setFilesAccountFilter(accountId);
      } else if (workspaceMode !== "files") {
        setFilesAccountFilter(
          viewScope.kind === "account" ? viewScope.accountId : null
        );
      }
      setWorkspaceMode("files");
    },
    [workspaceMode, viewScope]
  );

  const handleDownloadAttachmentInReader = useCallback(
    async (attachmentId: string) => {
      if (!isTauriRuntime()) return;
      try {
        const updated = await downloadAttachment(attachmentId);
        setMessageDetail((prev) =>
          prev
            ? {
                ...prev,
                attachments: prev.attachments.map((item) =>
                  item.id === updated.id ? updated : item
                ),
              }
            : prev
        );
        pushToast({
          kind: "success",
          title: "附件下载完成",
          description: `${updated.filename} (${formatByteSize(updated.sizeBytes)})`,
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: "下载附件失败",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleOpenLocalAttachmentInReader = useCallback(
    async (attachmentId: string) => {
      if (!isTauriRuntime()) return;
      try {
        await openLocalAttachment(attachmentId);
      } catch (err) {
        pushToast({
          kind: "error",
          title: "打开本地附件失败",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleRevealLocalAttachmentInReader = useCallback(
    async (attachmentId: string) => {
      if (!isTauriRuntime()) return;
      try {
        await revealLocalAttachment(attachmentId);
      } catch (err) {
        pushToast({
          kind: "error",
          title: "无法在文件夹中显示附件",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleDeleteLocalAttachmentInReader = useCallback(
    async (attachmentId: string) => {
      if (!isTauriRuntime()) return;
      try {
        const freed = await deleteLocalAttachmentFile(attachmentId);
        setMessageDetail((prev) =>
          prev
            ? {
                ...prev,
                attachments: prev.attachments.map((item) =>
                  item.id === attachmentId
                    ? { ...item, localPath: null, downloadedAt: null }
                    : item
                ),
              }
            : prev
        );
        pushToast({
          kind: "info",
          title: "已删除本地附件文件",
          description:
            freed > 0
              ? `已释放 ${formatByteSize(freed)}（邮件索引保留）`
              : "本地缓存记录已清理",
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: "删除本地附件失败",
          description: formatError(err),
        });
      }
    },
    [pushToast]
  );

  const handleAttachmentMutatedFromHub = useCallback(
    (
      event:
        | { kind: "updated"; attachment: AttachmentSummary }
        | { kind: "deleted"; attachmentId: string }
        | { kind: "cleared"; accountId: string | null }
    ) => {
      setMessageDetail((prev) => {
        if (!prev) return prev;
        if (event.kind === "updated") {
          return {
            ...prev,
            attachments: prev.attachments.map((item) =>
              item.id === event.attachment.id ? event.attachment : item
            ),
          };
        }
        if (event.kind === "deleted") {
          return {
            ...prev,
            attachments: prev.attachments.map((item) =>
              item.id === event.attachmentId
                ? { ...item, localPath: null, downloadedAt: null }
                : item
            ),
          };
        }
        if (
          event.accountId === null ||
          prev.summary.accountId === event.accountId
        ) {
          return {
            ...prev,
            attachments: prev.attachments.map((item) => ({
              ...item,
              localPath: null,
              downloadedAt: null,
            })),
          };
        }
        return prev;
      });
    },
    []
  );

  // Refs for live event subscriptions so listeners never go stale
  const refreshAccountsRef = useRef(refreshAccounts);
  const refreshFolderCountsRef = useRef(refreshFolderCounts);
  const refreshMessagesRef = useRef(refreshMessages);
  const pushToastRef = useRef(pushToast);

  useEffect(() => {
    refreshAccountsRef.current = refreshAccounts;
    refreshFolderCountsRef.current = refreshFolderCounts;
    refreshMessagesRef.current = refreshMessages;
    pushToastRef.current = pushToast;
  }, [refreshAccounts, refreshFolderCounts, refreshMessages, pushToast]);

  // Subscribe to Tauri real-time backend events
  useEffect(() => {
    if (!isTauriRuntime()) return;
    let active = true;
    const unlisteners: (() => void)[] = [];

    void (async () => {
      const [u1, u2, u3] = await Promise.all([
        onSyncStatus((event) => {
          if (!active) return;
          setSyncStatusMap((prev) => ({ ...prev, [event.accountId]: event }));
          if (event.state === "idle" || event.state === "error") {
            void refreshAccountsRef.current();
            void refreshFolderCountsRef.current();
            if (event.state === "idle" && event.newCount > 0) {
              void refreshMessagesRef.current();
            }
          }
        }),
        onMailUpdated(() => {
          if (!active) return;
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current();
        }),
        onNewOtp((otpEvent) => {
          if (!active) return;
          pushToastRef.current({ kind: "otp", otp: otpEvent }, 9000);
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current();
        }),
      ]);

      if (!active) {
        u1();
        u2();
        u3();
      } else {
        unlisteners.push(u1, u2, u3);
      }
    })();

    return () => {
      active = false;
      for (const unlisten of unlisteners) {
        unlisten();
      }
    };
  }, []);

  // Global desktop keyboard shortcuts
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      const mod = e.ctrlKey || e.metaKey;

      if (mod && e.shiftKey && e.key.toLowerCase() === "c") {
        if (!accountModalOpen && !settingsModalOpen) {
          e.preventDefault();
          void handleCopyLatestOtp();
        }
        return;
      }

      if (mod && e.key.toLowerCase() === "k") {
        if (workspaceMode === "mail") {
          e.preventDefault();
          searchInputRef.current?.focus();
          searchInputRef.current?.select();
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && e.key.toLowerCase() === "b") {
        if (!accountModalOpen && !settingsModalOpen) {
          e.preventDefault();
          setSidebarCollapsed((prev) => !prev);
        }
        return;
      }

      if (mod && e.key.toLowerCase() === "r") {
        if (!accountModalOpen && !settingsModalOpen) {
          e.preventDefault();
          void handleRefreshAll();
        }
        return;
      }

      if (
        !mod &&
        !e.altKey &&
        e.key.toLowerCase() === "s" &&
        workspaceMode === "mail" &&
        !accountModalOpen &&
        !settingsModalOpen &&
        selectedMessageId
      ) {
        const activeEl = document.activeElement as HTMLElement | null;
        const activeTag = activeEl?.tagName;
        if (
          activeTag === "INPUT" ||
          activeTag === "TEXTAREA" ||
          activeTag === "SELECT" ||
          activeEl?.isContentEditable
        ) {
          return;
        }
        const currentMsg =
          messages.find((m) => m.id === selectedMessageId) ??
          (messageDetail?.summary.id === selectedMessageId
            ? messageDetail.summary
            : null);
        if (currentMsg) {
          e.preventDefault();
          void handleToggleStar(currentMsg.id, !currentMsg.isStarred);
        }
        return;
      }

      // Arrow key navigation through message list
      if (
        (e.key === "ArrowDown" || e.key === "ArrowUp") &&
        workspaceMode === "mail" &&
        !accountModalOpen &&
        !settingsModalOpen &&
        messages.length > 0
      ) {
        const activeTag = document.activeElement?.tagName;
        if (
          activeTag === "INPUT" ||
          activeTag === "TEXTAREA" ||
          activeTag === "SELECT"
        ) {
          return;
        }
        e.preventDefault();
        const currentIndex = messages.findIndex(
          (m) => m.id === selectedMessageId
        );
        const nextIndex =
          e.key === "ArrowDown"
            ? currentIndex < messages.length - 1
              ? currentIndex + 1
              : 0
            : currentIndex > 0
              ? currentIndex - 1
              : messages.length - 1;
        const nextMsg = messages[nextIndex];
        if (nextMsg) {
          handleSelectMessage(nextMsg);
        }
      }
    };

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [
    workspaceMode,
    accountModalOpen,
    settingsModalOpen,
    messages,
    selectedMessageId,
    messageDetail,
    handleCopyLatestOtp,
    handleRefreshAll,
    handleSelectMessage,
    handleToggleStar,
  ]);

  const anySyncing =
    isSyncingAll ||
    syncingFolder !== null ||
    Object.values(syncStatusMap).some((s) => s.state === "syncing");

  const handleOpenAddAccount = (preset?: ProviderKind) => {
    setEditingAccount(null);
    setInitialPreset(preset);
    setAccountModalOpen(true);
  };

  const handleOpenEditAccount = (account: AccountSummary) => {
    setEditingAccount(account);
    setInitialPreset(undefined);
    setAccountModalOpen(true);
  };

  const handleOpenSettings = (section: SettingsSection = "proxy") => {
    setSettingsSection(section);
    setSettingsModalOpen(true);
  };

  const handleDataImported = useCallback(async () => {
    if (!isTauriRuntime()) return;
    try {
      const [latestSettings] = await Promise.all([
        getSettings(),
        refreshAccounts(),
        refreshFolderCounts(),
        refreshMessages(),
      ]);
      setSettings(latestSettings);
    } catch {
      await Promise.all([
        refreshAccounts(),
        refreshFolderCounts(),
        refreshMessages(),
      ]);
    }
  }, [refreshAccounts, refreshFolderCounts, refreshMessages]);

  return (
    <div
      className={`flex h-screen w-screen overflow-hidden bg-[var(--surface-rail)] text-[var(--text-primary)] ${
        draggingPane ? "cursor-col-resize select-none" : ""
      }`}
    >
      {/* Pointer capture overlay during resize so iframe never swallows mouse events */}
      {draggingPane && (
        <div className="fixed inset-0 z-50 cursor-col-resize select-none" />
      )}

      {/* Left Rail: Quick Views, Collapsible More Folders & Provider Tree */}
      <Sidebar
        width={sidebarWidth}
        collapsed={sidebarCollapsed}
        isDarkTheme={isDarkTheme}
        accounts={accounts}
        settings={settings}
        workspaceMode={workspaceMode}
        viewScope={viewScope}
        quickView={quickView}
        activeFolder={activeFolder}
        folderCounts={folderCounts}
        syncStatusMap={syncStatusMap}
        isSyncingAll={isSyncingAll}
        syncingFolder={syncingFolder}
        onToggleCollapse={() => setSidebarCollapsed((prev) => !prev)}
        onSelectScope={(scope) => {
          setWorkspaceMode("mail");
          setViewScope(scope);
        }}
        onSelectQuickView={handleSelectQuickView}
        onSelectFolder={handleSelectFolder}
        onOpenVault={handleOpenVault}
        onOpenFiles={handleOpenFiles}
        onRefreshAll={() => void handleRefreshAll()}
        onSyncProviderGroup={(providers) =>
          void handleSyncProviderGroup(providers)
        }
        onSyncAccount={(id) => void handleSyncAccount(id)}
        onAddAccount={(preset) => handleOpenAddAccount(preset)}
        onEditAccount={handleOpenEditAccount}
        onOpenSettings={handleOpenSettings}
        onCycleTheme={() => void handleCycleTheme()}
        onPreviewAccent={handlePreviewAccent}
        onChangeAccent={(accent) => void handleChangeAccent(accent)}
      />

      {/* Resize Handle: Sidebar <-> Workspace (hidden when sidebar is collapsed) */}
      {!sidebarCollapsed && (
        <div
          role="separator"
          aria-orientation="vertical"
          aria-label="调整侧边栏宽度"
          onMouseDown={(e) => startResize("sidebar", e)}
          className="group relative z-20 w-0 shrink-0 cursor-col-resize"
        >
          <div className="absolute inset-y-0 -left-[3px] w-[7px]">
            <div
              className={`mx-auto h-full w-px transition-colors duration-150 ${
                draggingPane === "sidebar"
                  ? "bg-[var(--accent)] opacity-75"
                  : "bg-transparent group-hover:bg-[var(--accent)] group-hover:opacity-45"
              }`}
            />
          </div>
        </div>
      )}

      {workspaceMode === "vault" ? (
        <VaultPanel
          accounts={accounts}
          aliasDomains={settings.aliasDomains}
          selectedAccountId={vaultAccountFilter}
          onSelectAccountId={setVaultAccountFilter}
          onAddAccount={() => handleOpenAddAccount()}
          onVaultChanged={refreshAccounts}
          onCopyText={handleCopyLabeledText}
          onOpenExternalUrl={handleOpenExternalUrl}
          onNotify={(toast) => pushToast(toast)}
        />
      ) : workspaceMode === "files" ? (
        <FilesPanel
          accounts={accounts}
          selectedAccountId={filesAccountFilter}
          onSelectAccountId={setFilesAccountFilter}
          onOpenSourceMessage={handleOpenMessageFromToast}
          onAttachmentMutated={handleAttachmentMutatedFromHub}
          onNotify={(toast) => pushToast(toast)}
        />
      ) : (
        <>
          {/* Middle Pane: Unified / Filtered Timeline */}
          <MessageList
            ref={searchInputRef}
            width={listWidth}
            accounts={accounts}
            messages={messages}
            aliasDomains={settings.aliasDomains}
            viewScope={viewScope}
            quickView={quickView}
            activeFolder={activeFolder}
            activeCategory={activeCategory}
            selectedMessageId={selectedMessageId}
            searchQuery={searchQuery}
            syncStatusMap={syncStatusMap}
            isLoading={messagesLoading}
            isLoadingMore={loadingMoreMessages}
            hasMore={hasMoreMessages}
            isSyncing={anySyncing}
            onSearchChange={setSearchQuery}
            onSelectCategory={setActiveCategory}
            onSelectMessage={handleSelectMessage}
            onLoadMore={() => void loadMoreMessages()}
            onToggleStar={(id, nextStarred) =>
              void handleToggleStar(id, nextStarred)
            }
            onMarkAllRead={() => void handleMarkAllRead()}
            onCopyOtp={handleCopyOtp}
            onAddAccountWithPreset={handleOpenAddAccount}
            onRefresh={() => {
              if (quickView === "folder" && activeFolder !== "inbox") {
                void handleSyncFolder(activeFolder);
              } else if (viewScope.kind === "account") {
                void handleSyncAccount(viewScope.accountId);
              } else if (viewScope.kind === "provider") {
                void handleSyncProviderGroup(viewScope.providers);
              } else {
                void handleRefreshAll();
              }
            }}
            onRetryAccount={(accountId) => void handleSyncAccount(accountId)}
            onEditAccount={handleOpenEditAccount}
            onClearFilters={() => {
              setSearchQuery("");
              setDebouncedSearch("");
              setActiveCategory(null);
            }}
          />

          {/* Resize Handle: MessageList <-> MessageReader */}
          <div
            role="separator"
            aria-orientation="vertical"
            aria-label="调整邮件列表宽度"
            onMouseDown={(e) => startResize("list", e)}
            className="group relative z-20 w-0 shrink-0 cursor-col-resize"
          >
            <div className="absolute inset-y-0 -left-[3px] w-[7px]">
              <div
                className={`mx-auto h-full w-px transition-colors duration-150 ${
                  draggingPane === "list"
                    ? "bg-[var(--accent)] opacity-75"
                    : "bg-transparent group-hover:bg-[var(--accent)] group-hover:opacity-45"
                }`}
              />
            </div>
          </div>

          {/* Right Pane: Sandboxed Email Reader + OTP Hero + Magic Links + Attachments + Dark Reader */}
          <MessageReader
            detail={messageDetail}
            aliasDomains={settings.aliasDomains}
            isLoading={detailLoading}
            isLoadingImages={detailLoadingImages}
            isDarkTheme={isDarkTheme}
            useDarkReader={useDarkReader}
            error={detailError}
            onRetry={() => {
              if (selectedMessageId) {
                void loadMessageDetailById(selectedMessageId, false);
              }
            }}
            onLoadRemoteImages={() => {
              if (selectedMessageId) {
                void loadMessageDetailById(selectedMessageId, true);
              }
            }}
            onToggleDarkReader={handleToggleDarkReader}
            onToggleRead={(id, nextIsRead) =>
              void handleToggleRead(id, nextIsRead)
            }
            onToggleStar={(id, nextStarred) =>
              void handleToggleStar(id, nextStarred)
            }
            onCopyOtp={handleCopyOtp}
            onOpenExternalUrl={handleOpenExternalUrl}
            onDownloadAttachment={handleDownloadAttachmentInReader}
            onOpenLocalAttachment={handleOpenLocalAttachmentInReader}
            onRevealLocalAttachment={handleRevealLocalAttachmentInReader}
            onDeleteLocalAttachment={handleDeleteLocalAttachmentInReader}
          />
        </>
      )}

      {/* Add / Edit Account Modal */}
      <AccountModal
        isOpen={accountModalOpen}
        editingAccount={editingAccount}
        initialPreset={initialPreset}
        settings={settings}
        onClose={() => setAccountModalOpen(false)}
        onSaved={(savedAccount, isNew) => {
          setAccountModalOpen(false);
          pushToast({
            kind: "success",
            title: isNew
              ? `已添加邮箱「${savedAccount.label}」`
              : `已更新邮箱「${savedAccount.label}」`,
          });
          void refreshAccounts();
          void refreshFolderCounts();
          if (isNew && savedAccount.enabled) {
            void handleSyncAccount(savedAccount.id);
          } else {
            void refreshMessages();
          }
        }}
        onDeleted={(deletedId) => {
          setAccountModalOpen(false);
          if (
            viewScope.kind === "account" &&
            viewScope.accountId === deletedId
          ) {
            setViewScope({ kind: "all" });
          } else if (viewScope.kind === "provider") {
            const remainingInGroup = accounts.filter(
              (a) =>
                a.id !== deletedId && viewScope.providers.includes(a.provider)
            );
            if (remainingInGroup.length === 0) {
              setViewScope({ kind: "all" });
            }
          }
          if (messageDetail?.summary.accountId === deletedId) {
            setSelectedMessageId(null);
            setMessageDetail(null);
          }
          pushToast({ kind: "info", title: "邮箱账号已删除" });
          void Promise.all([
            refreshAccounts(),
            refreshFolderCounts(),
            refreshMessages(),
          ]);
        }}
      />

      {/* Preferences & Proxy Settings Modal */}
      <SettingsModal
        isOpen={settingsModalOpen}
        initialSection={settingsSection}
        isDarkTheme={isDarkTheme}
        settings={settings}
        accounts={accounts}
        onClose={() => {
          const { isDark } = applyThemeAndAccent(
            settings.theme,
            settings.accentColor,
            false
          );
          setIsDarkTheme(isDark);
          setSettingsModalOpen(false);
        }}
        onSaved={(updated) => {
          setSettings(updated);
          setSettingsModalOpen(false);
          pushToast({ kind: "success", title: "设置已保存" });
        }}
        onSettingsUpdated={(updated) => {
          setSettings(updated);
        }}
        onPreviewThemeMode={(nextMode) => {
          const { isDark } = applyThemeAndAccent(
            nextMode,
            settings.accentColor,
            false
          );
          setIsDarkTheme(isDark);
        }}
        onPreviewAccent={handlePreviewAccent}
        onChangeAccent={(accent) => void handleChangeAccent(accent)}
        onDataImported={handleDataImported}
      />

      {/* Floating Toasts & Live OTP Alerts */}
      <ToastContainer
        toasts={toasts}
        onDismiss={dismissToast}
        onCopyOtp={handleCopyOtp}
        onOpenMessage={handleOpenMessageFromToast}
      />
    </div>
  );
}
