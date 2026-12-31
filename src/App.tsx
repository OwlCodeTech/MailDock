import { useCallback, useEffect, useRef, useState } from "react";
import { AlertTriangle, Loader2, Trash2, X } from "lucide-react";
import { AccountModal } from "./components/AccountModal";
import { ComposeModal, type ComposeMode } from "./components/ComposeModal";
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
  FOLDER_META,
  formatByteSize,
  getProviderGroupMeta,
} from "./lib/format";
import {
  toggleMutedSenderLists,
  toggleVipSenderLists,
} from "./lib/notifications";
import {
  applyThemeAndAccent,
  normalizeAccentColor,
  readCachedThemePreference,
} from "./lib/theme";
import {
  copyToClipboard,
  deleteLocalAttachmentFile,
  deleteMessage,
  downloadAttachment,
  emptyTrash,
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
  onMailFocusMessage,
  onMailUpdated,
  onNewMail,
  onNewOtp,
  onSettingsUpdated,
  onSyncStatus,
  openExternalUrl,
  openLocalAttachment,
  restoreMessage,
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
  const [composeOpen, setComposeOpen] = useState(false);
  const [composeMode, setComposeMode] = useState<ComposeMode>("new");
  const [composeSourceDetail, setComposeSourceDetail] =
    useState<MessageDetail | null>(null);
  const [composeInitialAccountId, setComposeInitialAccountId] = useState<
    string | null
  >(null);
  const [pendingPermanentDelete, setPendingPermanentDelete] =
    useState<MessageSummary | null>(null);
  const [permanentDeleting, setPermanentDeleting] = useState(false);
  const [pendingEmptyTrash, setPendingEmptyTrash] = useState(false);
  const [isEmptyingTrash, setIsEmptyingTrash] = useState(false);

  // Toasts
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastTimersRef = useRef<Map<string, number>>(new Map());

  const searchInputRef = useRef<HTMLInputElement>(null);
  const messagesReqIdRef = useRef(0);
  const countsReqIdRef = useRef(0);
  const detailReqIdRef = useRef(0);
  const pendingPrintMessageIdRef = useRef<string | null>(null);
  const lastAutoSyncAtRef = useRef<number>(Date.now());
  const accountsCountRef = useRef<number>(0);
  const anySyncingRef = useRef<boolean>(false);

  const dismissToast = useCallback((id: string) => {
    const timer = toastTimersRef.current.get(id);
    if (timer !== undefined) {
      window.clearTimeout(timer);
      toastTimersRef.current.delete(id);
    }
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const pushToast = useCallback(
    (toast: Omit<ToastItem, "id">, durationMs = 3200) => {
      const id = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
      const fullToast: ToastItem = { ...toast, id };
      setToasts((prev) => [...prev.slice(-3), fullToast]);

      const timer = window.setTimeout(() => {
        dismissToast(id);
      }, durationMs);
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
  const refreshMessages = useCallback(
    async (silent = false) => {
      if (!isTauriRuntime()) return;
      const reqId = ++messagesReqIdRef.current;
      if (!silent) {
        setMessagesLoading(true);
        setLoadingMoreMessages(false);
      }
      try {
        const result = await listMessages(
          buildMessageFilter(0, MESSAGE_PAGE_SIZE)
        );
        if (reqId === messagesReqIdRef.current) {
          setMessages(result);
          setHasMoreMessages(result.length >= MESSAGE_PAGE_SIZE);
        }
      } catch (err) {
        if (!silent && reqId === messagesReqIdRef.current) {
          pushToast({
            kind: "error",
            title: "加载邮件列表失败",
            description: formatError(err),
          });
        }
      } finally {
        if (!silent && reqId === messagesReqIdRef.current) {
          setMessagesLoading(false);
        }
      }
    },
    [buildMessageFilter, pushToast]
  );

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
      darkModeOverride?: boolean,
      isImageReload = false
    ): Promise<MessageDetail | null> => {
      if (!isTauriRuntime()) return null;
      const reqId = ++detailReqIdRef.current;
      const darkMode = darkModeOverride ?? effectiveDarkMode;
      if (isImageReload) {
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
        return detail;
      } catch (err) {
        if (reqId === detailReqIdRef.current) {
          const errText = formatError(err);
          if (isImageReload) {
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
        return null;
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
        messageDetail?.remoteImagesLoaded ?? settings.autoLoadRemoteImages,
        effectiveDarkMode,
        true
      );
    }
  }, [
    effectiveDarkMode,
    selectedMessageId,
    messageDetail?.remoteImagesLoaded,
    settings.autoLoadRemoteImages,
    loadMessageDetailById,
  ]);

  // Trigger deferred print after requested message detail finishes rendering
  useEffect(() => {
    const targetId = pendingPrintMessageIdRef.current;
    if (!targetId || detailLoading || messageDetail?.summary.id !== targetId) {
      return;
    }
    pendingPrintMessageIdRef.current = null;
    const timer = window.setTimeout(() => {
      window.print();
    }, 120);
    return () => window.clearTimeout(timer);
  }, [messageDetail, detailLoading]);

  const handleToggleDarkReader = useCallback(() => {
    setUseDarkReader((prev) => !prev);
  }, []);

  const handleAlwaysLoadRemoteImages = useCallback(async () => {
    setSettings((prev) => ({ ...prev, autoLoadRemoteImages: true }));
    if (isTauriRuntime()) {
      try {
        const updated = await updateSettings({ autoLoadRemoteImages: true });
        setSettings(updated);
      } catch (err) {
        pushToast({
          kind: "error",
          title: "保存远程图片设置失败",
          description: formatError(err),
        });
        return;
      }
    }
    pushToast({ kind: "success", title: "已开启自动加载远程图片" });
    if (selectedMessageId) {
      void loadMessageDetailById(selectedMessageId, true, undefined, true);
    }
  }, [selectedMessageId, loadMessageDetailById, pushToast]);

  const handleCloseReader = useCallback(() => {
    setSelectedMessageId(null);
    setMessageDetail(null);
    setDetailError(null);
  }, []);

  // Select a message from list
  const handleSelectMessage = useCallback(
    (msg: MessageSummary) => {
      setSelectedMessageId(msg.id);
      void loadMessageDetailById(msg.id, settings.autoLoadRemoteImages);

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
            void refreshMessages(true);
          });
      }
    },
    [
      settings.autoLoadRemoteImages,
      loadMessageDetailById,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
    ]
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
      lastAutoSyncAtRef.current = Date.now();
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
      lastAutoSyncAtRef.current = Date.now();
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
    lastAutoSyncAtRef.current = Date.now();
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
      void loadMessageDetailById(messageId, settings.autoLoadRemoteImages);
      void markMessageRead(messageId, true)
        .then(() =>
          Promise.all([
            refreshAccounts(),
            refreshFolderCounts(),
            refreshMessages(true),
          ])
        )
        .catch(() => {});
    },
    [
      settings.autoLoadRemoteImages,
      loadMessageDetailById,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
    ]
  );

  const handleOpenComposeNew = useCallback(() => {
    if (accounts.length === 0) {
      pushToast({ kind: "info", title: "请先添加至少一个邮箱账号" });
      return;
    }
    const defaultAccountId =
      viewScope.kind === "account"
        ? viewScope.accountId
        : accounts[0]?.id ?? null;
    setComposeMode("new");
    setComposeSourceDetail(null);
    setComposeInitialAccountId(defaultAccountId);
    setComposeOpen(true);
  }, [accounts, viewScope, pushToast]);

  const handleOpenComposeForDetail = useCallback(
    (mode: Exclude<ComposeMode, "new">, detail: MessageDetail) => {
      setComposeMode(mode);
      setComposeSourceDetail(detail);
      setComposeInitialAccountId(detail.summary.accountId);
      setComposeOpen(true);
    },
    []
  );

  const handleOpenComposeForSummary = useCallback(
    async (mode: Exclude<ComposeMode, "new">, summary: MessageSummary) => {
      if (messageDetail && messageDetail.summary.id === summary.id) {
        handleOpenComposeForDetail(mode, messageDetail);
        return;
      }

      setSelectedMessageId(summary.id);
      const loaded = await loadMessageDetailById(
        summary.id,
        settings.autoLoadRemoteImages
      );
      if (loaded) {
        handleOpenComposeForDetail(mode, loaded);
        return;
      }

      const fallbackDetail: MessageDetail = {
        summary,
        toRaw: summary.toRaw,
        messageId: null,
        textBody: summary.snippet || null,
        sanitizedHtml: null,
        hasRemoteImages: false,
        remoteImagesLoaded: false,
        actionLinks: [],
        attachments: [],
        darkReaderApplied: false,
      };
      handleOpenComposeForDetail(mode, fallbackDetail);
    },
    [
      messageDetail,
      settings.autoLoadRemoteImages,
      loadMessageDetailById,
      handleOpenComposeForDetail,
    ]
  );

  const handleRequestDeleteMessage = useCallback(
    async (msg: MessageSummary) => {
      if (!isTauriRuntime()) return;
      if (msg.folder === "trash") {
        setPendingPermanentDelete(msg);
        return;
      }

      const previousMessages = messages;
      const wasSelected = selectedMessageId === msg.id;

      setMessages((prev) => prev.filter((item) => item.id !== msg.id));
      if (wasSelected) {
        setSelectedMessageId(null);
        setMessageDetail(null);
        setDetailError(null);
      }

      try {
        await deleteMessage(msg.id);
        pushToast({ kind: "success", title: "已移至回收站" });
        await Promise.all([refreshAccounts(), refreshFolderCounts()]);
      } catch (err) {
        setMessages(previousMessages);
        pushToast({
          kind: "error",
          title: "移至回收站失败",
          description: formatError(err),
        });
        void Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(true),
        ]);
      }
    },
    [
      messages,
      selectedMessageId,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
      pushToast,
    ]
  );

  const handleConfirmPermanentDelete = useCallback(async () => {
    if (!pendingPermanentDelete || permanentDeleting || !isTauriRuntime()) {
      return;
    }
    const target = pendingPermanentDelete;
    setPermanentDeleting(true);
    try {
      await deleteMessage(target.id);
      setMessages((prev) => prev.filter((item) => item.id !== target.id));
      if (selectedMessageId === target.id) {
        setSelectedMessageId(null);
        setMessageDetail(null);
        setDetailError(null);
      }
      setPendingPermanentDelete(null);
      pushToast({ kind: "success", title: "已彻底删除邮件" });
      await Promise.all([refreshAccounts(), refreshFolderCounts()]);
    } catch (err) {
      pushToast({
        kind: "error",
        title: "彻底删除失败",
        description: formatError(err),
      });
    } finally {
      setPermanentDeleting(false);
    }
  }, [
    pendingPermanentDelete,
    permanentDeleting,
    selectedMessageId,
    refreshAccounts,
    refreshFolderCounts,
    pushToast,
  ]);

  const handleRestoreMessage = useCallback(
    async (msg: MessageSummary) => {
      if (!isTauriRuntime()) return;
      const previousMessages = messages;
      const wasSelected = selectedMessageId === msg.id;

      if (quickView === "folder" && activeFolder === "trash") {
        setMessages((prev) => prev.filter((item) => item.id !== msg.id));
      }
      if (wasSelected) {
        setSelectedMessageId(null);
        setMessageDetail(null);
        setDetailError(null);
      }

      try {
        const res = await restoreMessage(msg.id);
        const restoredLabel =
          FOLDER_META[res.restoredFolder]?.label ?? res.restoredFolder;
        pushToast({
          kind: "success",
          title: `已放回原处（${restoredLabel}）`,
        });
        await Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(true),
        ]);
      } catch (err) {
        setMessages(previousMessages);
        pushToast({
          kind: "error",
          title: "放回原处失败",
          description: formatError(err),
        });
        void Promise.all([
          refreshAccounts(),
          refreshFolderCounts(),
          refreshMessages(true),
        ]);
      }
    },
    [
      messages,
      selectedMessageId,
      quickView,
      activeFolder,
      refreshAccounts,
      refreshFolderCounts,
      refreshMessages,
      pushToast,
    ]
  );

  const handleConfirmEmptyTrash = useCallback(async () => {
    if (!pendingEmptyTrash || isEmptyingTrash || !isTauriRuntime()) {
      return;
    }
    setIsEmptyingTrash(true);
    try {
      const { accountId, providers } = getScopeQueryParams(viewScope);
      const res = await emptyTrash(accountId, providers);
      const selectedWasInTrash =
        messageDetail?.summary.folder === "trash" ||
        (selectedMessageId !== null &&
          messages.some(
            (item) => item.id === selectedMessageId && item.folder === "trash"
          ));
      if (selectedWasInTrash) {
        setSelectedMessageId(null);
        setMessageDetail(null);
        setDetailError(null);
      }
      setPendingEmptyTrash(false);
      await Promise.all([
        refreshAccounts(),
        refreshFolderCounts(),
        refreshMessages(),
      ]);
      if (res.failedAccounts.length > 0) {
        pushToast(
          {
            kind: "error",
            title:
              res.deletedCount > 0
                ? `已清空部分回收站（共删除 ${res.deletedCount} 封邮件）`
                : "清空回收站部分失败",
            description: `以下账号同步失败：${res.failedAccounts.join("、")}`,
          },
          4500
        );
      } else {
        pushToast({
          kind: "success",
          title: `已清空回收站（共删除 ${res.deletedCount} 封邮件）`,
        });
      }
    } catch (err) {
      pushToast({
        kind: "error",
        title: "清空回收站失败",
        description: formatError(err),
      });
    } finally {
      setIsEmptyingTrash(false);
    }
  }, [
    pendingEmptyTrash,
    isEmptyingTrash,
    viewScope,
    messageDetail,
    selectedMessageId,
    messages,
    refreshAccounts,
    refreshFolderCounts,
    refreshMessages,
    pushToast,
  ]);

  const handleFilterBySender = useCallback((fromEmail: string) => {
    setWorkspaceMode("mail");
    setSearchQuery(fromEmail);
    setDebouncedSearch(fromEmail);
  }, []);

  const handleToggleMuteSender = useCallback(
    async (fromEmail: string) => {
      const { vipSenders, mutedSenders, active, normalizedEmail } =
        toggleMutedSenderLists(
          fromEmail,
          settings.vipSenders,
          settings.mutedSenders
        );
      if (!normalizedEmail) return;
      if (!isTauriRuntime()) {
        setSettings((prev) => ({ ...prev, vipSenders, mutedSenders }));
        return;
      }
      try {
        const updated = await updateSettings({ vipSenders, mutedSenders });
        setSettings(updated);
        pushToast({
          kind: "success",
          title: active
            ? `已静音 ${normalizedEmail} 的新邮件通知（验证码仍放行）`
            : `已恢复 ${normalizedEmail} 的新邮件通知`,
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: "更新发件人静音规则失败",
          description: formatError(err),
        });
      }
    },
    [settings.vipSenders, settings.mutedSenders, pushToast]
  );

  const handleToggleVipSender = useCallback(
    async (fromEmail: string) => {
      const { vipSenders, mutedSenders, active, normalizedEmail } =
        toggleVipSenderLists(
          fromEmail,
          settings.vipSenders,
          settings.mutedSenders
        );
      if (!normalizedEmail) return;
      if (!isTauriRuntime()) {
        setSettings((prev) => ({ ...prev, vipSenders, mutedSenders }));
        return;
      }
      try {
        const updated = await updateSettings({ vipSenders, mutedSenders });
        setSettings(updated);
        pushToast({
          kind: "success",
          title: active
            ? `已将 ${normalizedEmail} 设为重要发件人（始终弹窗）`
            : `已取消 ${normalizedEmail} 的重要发件人标记`,
        });
      } catch (err) {
        pushToast({
          kind: "error",
          title: "更新重要发件人规则失败",
          description: formatError(err),
        });
      }
    },
    [settings.vipSenders, settings.mutedSenders, pushToast]
  );

  const handlePrintMessage = useCallback(
    (msg: MessageSummary) => {
      setWorkspaceMode("mail");
      if (
        selectedMessageId === msg.id &&
        messageDetail?.summary.id === msg.id &&
        !detailLoading
      ) {
        window.print();
        return;
      }
      pendingPrintMessageIdRef.current = msg.id;
      handleSelectMessage(msg);
    },
    [selectedMessageId, messageDetail, detailLoading, handleSelectMessage]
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
  const openMessageFromNotificationRef = useRef(handleOpenMessageFromToast);

  useEffect(() => {
    refreshAccountsRef.current = refreshAccounts;
    refreshFolderCountsRef.current = refreshFolderCounts;
    refreshMessagesRef.current = refreshMessages;
    openMessageFromNotificationRef.current = handleOpenMessageFromToast;
  }, [
    refreshAccounts,
    refreshFolderCounts,
    refreshMessages,
    handleOpenMessageFromToast,
  ]);

  // Subscribe to Tauri real-time backend events
  useEffect(() => {
    if (!isTauriRuntime()) return;
    let active = true;
    const unlisteners: (() => void)[] = [];

    void (async () => {
      const [u1, u2, u3, u4, u5, u6] = await Promise.all([
        onSyncStatus((event) => {
          if (!active) return;
          setSyncStatusMap((prev) => ({ ...prev, [event.accountId]: event }));
          if (event.state === "idle" || event.state === "error") {
            void refreshAccountsRef.current();
            void refreshFolderCountsRef.current();
            if (event.state === "idle" && event.newCount > 0) {
              void refreshMessagesRef.current(true);
            }
          }
        }),
        onMailUpdated(() => {
          if (!active) return;
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current(true);
        }),
        onNewOtp(() => {
          if (!active) return;
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current(true);
        }),
        onNewMail(() => {
          if (!active) return;
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current(true);
        }),
        onMailFocusMessage(({ messageId }) => {
          if (!active || !messageId) return;
          openMessageFromNotificationRef.current(messageId);
        }),
        onSettingsUpdated((updated) => {
          if (!active) return;
          setSettings(updated);
        }),
      ]);

      if (!active) {
        u1();
        u2();
        u3();
        u4();
        u5();
        u6();
      } else {
        unlisteners.push(u1, u2, u3, u4, u5, u6);
      }
    })();

    return () => {
      active = false;
      for (const unlisten of unlisteners) {
        unlisten();
      }
    };
  }, []);

  // Silent background auto-sync on window focus / tab visibility restore (10s throttle)
  useEffect(() => {
    if (!isTauriRuntime()) return;

    const triggerFocusAutoSync = () => {
      if (accountsCountRef.current === 0 || anySyncingRef.current) return;
      const now = Date.now();
      if (now - lastAutoSyncAtRef.current < 10_000) return;
      lastAutoSyncAtRef.current = now;

      void syncAllNow()
        .then((results) => {
          setSyncStatusMap((prev) => {
            const next = { ...prev };
            for (const ev of results) {
              next[ev.accountId] = ev;
            }
            return next;
          });
          void refreshAccountsRef.current();
          void refreshFolderCountsRef.current();
          void refreshMessagesRef.current(true);
        })
        .catch(() => {
          // Silent background sync: do not spam toast errors on focus
        });
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === "visible") {
        triggerFocusAutoSync();
      }
    };

    window.addEventListener("focus", triggerFocusAutoSync);
    document.addEventListener("visibilitychange", handleVisibilityChange);
    return () => {
      window.removeEventListener("focus", triggerFocusAutoSync);
      document.removeEventListener("visibilitychange", handleVisibilityChange);
    };
  }, []);

  // Global desktop keyboard shortcuts
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      const mod = e.ctrlKey || e.metaKey;
      const key = e.key.toLowerCase();
      const anyModalOpen =
        accountModalOpen ||
        settingsModalOpen ||
        composeOpen ||
        pendingPermanentDelete !== null ||
        pendingEmptyTrash;

      const activeEl = document.activeElement as HTMLElement | null;
      const activeTag = activeEl?.tagName;
      const isEditingInput = Boolean(
        activeEl &&
          (activeTag === "INPUT" ||
            activeTag === "TEXTAREA" ||
            activeTag === "SELECT" ||
            activeEl.isContentEditable)
      );

      if (e.key === "Escape") {
        if (pendingEmptyTrash) {
          if (!isEmptyingTrash) {
            e.preventDefault();
            setPendingEmptyTrash(false);
          }
          return;
        }
        if (pendingPermanentDelete) {
          if (!permanentDeleting) {
            e.preventDefault();
            setPendingPermanentDelete(null);
          }
          return;
        }
        if (!anyModalOpen && workspaceMode === "mail" && selectedMessageId) {
          e.preventDefault();
          handleCloseReader();
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && key === "n") {
        e.preventDefault();
        if (!anyModalOpen) {
          handleOpenComposeNew();
        }
        return;
      }

      if (mod && e.shiftKey && !e.altKey && key === "r") {
        e.preventDefault();
        if (!anyModalOpen && workspaceMode === "mail" && selectedMessageId) {
          if (messageDetail?.summary.id === selectedMessageId) {
            handleOpenComposeForDetail("replyAll", messageDetail);
          } else {
            const currentMsg = messages.find((m) => m.id === selectedMessageId);
            if (currentMsg) {
              void handleOpenComposeForSummary("replyAll", currentMsg);
            }
          }
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && key === "r") {
        e.preventDefault();
        if (!anyModalOpen && workspaceMode === "mail" && selectedMessageId) {
          if (messageDetail?.summary.id === selectedMessageId) {
            handleOpenComposeForDetail("reply", messageDetail);
          } else {
            const currentMsg = messages.find((m) => m.id === selectedMessageId);
            if (currentMsg) {
              void handleOpenComposeForSummary("reply", currentMsg);
            }
          }
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && key === "p") {
        if (!anyModalOpen && workspaceMode === "mail" && selectedMessageId) {
          e.preventDefault();
          window.print();
        }
        return;
      }

      if (mod && e.shiftKey && key === "c") {
        if (!anyModalOpen) {
          e.preventDefault();
          void handleCopyLatestOtp();
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && key === "k") {
        if (!anyModalOpen && workspaceMode === "mail") {
          e.preventDefault();
          searchInputRef.current?.focus();
          searchInputRef.current?.select();
        }
        return;
      }

      if (mod && !e.shiftKey && !e.altKey && key === "b") {
        if (!anyModalOpen) {
          e.preventDefault();
          setSidebarCollapsed((prev) => !prev);
        }
        return;
      }

      if (anyModalOpen || workspaceMode !== "mail" || isEditingInput) {
        return;
      }

      const currentMsg = selectedMessageId
        ? messages.find((m) => m.id === selectedMessageId) ??
          (messageDetail?.summary.id === selectedMessageId
            ? messageDetail.summary
            : null)
        : null;

      if (!mod && !e.altKey && e.shiftKey && key === "f" && currentMsg) {
        e.preventDefault();
        if (messageDetail?.summary.id === currentMsg.id) {
          handleOpenComposeForDetail("forward", messageDetail);
        } else {
          void handleOpenComposeForSummary("forward", currentMsg);
        }
        return;
      }

      if (
        !mod &&
        !e.altKey &&
        !e.shiftKey &&
        e.key === "Delete" &&
        currentMsg
      ) {
        e.preventDefault();
        void handleRequestDeleteMessage(currentMsg);
        return;
      }

      if (!mod && !e.altKey && !e.shiftKey && key === "s" && currentMsg) {
        e.preventDefault();
        void handleToggleStar(currentMsg.id, !currentMsg.isStarred);
        return;
      }

      if (!mod && !e.altKey && !e.shiftKey && key === "u" && currentMsg) {
        e.preventDefault();
        void handleToggleRead(currentMsg.id, !currentMsg.isReadLocal);
        return;
      }

      // Arrow key navigation through message list
      if (
        (e.key === "ArrowDown" || e.key === "ArrowUp") &&
        messages.length > 0
      ) {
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
    composeOpen,
    pendingPermanentDelete,
    permanentDeleting,
    pendingEmptyTrash,
    isEmptyingTrash,
    messages,
    selectedMessageId,
    messageDetail,
    handleCloseReader,
    handleOpenComposeNew,
    handleOpenComposeForDetail,
    handleOpenComposeForSummary,
    handleCopyLatestOtp,
    handleRequestDeleteMessage,
    handleSelectMessage,
    handleToggleRead,
    handleToggleStar,
  ]);

  const anySyncing =
    isSyncingAll ||
    syncingFolder !== null ||
    Object.values(syncStatusMap).some((s) => s.state === "syncing");

  useEffect(() => {
    accountsCountRef.current = accounts.length;
    anySyncingRef.current = anySyncing;
  }, [accounts.length, anySyncing]);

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

  const emptyTrashScopeLabel =
    viewScope.kind === "account"
      ? accounts.find((a) => a.id === viewScope.accountId)?.label ?? "当前邮箱"
      : viewScope.kind === "provider"
        ? getProviderGroupMeta(viewScope.groupId).label
        : "全部邮箱";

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
        onCompose={handleOpenComposeNew}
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
          {/* Middle Pane: Unified / Filtered Timeline (expands full-width when reader is closed) */}
          <MessageList
            ref={searchInputRef}
            width={listWidth}
            isExpanded={selectedMessageId === null}
            accounts={accounts}
            messages={messages}
            aliasDomains={settings.aliasDomains}
            vipSenders={settings.vipSenders}
            mutedSenders={settings.mutedSenders}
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
            isEmptyingTrash={isEmptyingTrash}
            onSearchChange={setSearchQuery}
            onSelectCategory={setActiveCategory}
            onSelectMessage={handleSelectMessage}
            onLoadMore={() => void loadMoreMessages()}
            onToggleStar={(id, nextStarred) =>
              void handleToggleStar(id, nextStarred)
            }
            onToggleRead={(id, nextIsRead) =>
              void handleToggleRead(id, nextIsRead)
            }
            onReplyMessage={(msg) =>
              void handleOpenComposeForSummary("reply", msg)
            }
            onReplyAllMessage={(msg) =>
              void handleOpenComposeForSummary("replyAll", msg)
            }
            onForwardMessage={(msg) =>
              void handleOpenComposeForSummary("forward", msg)
            }
            onDeleteMessage={(msg) => void handleRequestDeleteMessage(msg)}
            onRestoreMessage={(msg) => void handleRestoreMessage(msg)}
            onEmptyTrash={() => setPendingEmptyTrash(true)}
            onFilterBySender={handleFilterBySender}
            onCopySenderEmail={(email) =>
              void handleCopyLabeledText("发件人地址", email)
            }
            onToggleVipSender={(email) => void handleToggleVipSender(email)}
            onToggleMuteSender={(email) => void handleToggleMuteSender(email)}
            onPrintMessage={handlePrintMessage}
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

          {selectedMessageId !== null && (
            <>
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
                    void loadMessageDetailById(
                      selectedMessageId,
                      settings.autoLoadRemoteImages
                    );
                  }
                }}
                onLoadRemoteImages={() => {
                  if (selectedMessageId) {
                    void loadMessageDetailById(
                      selectedMessageId,
                      true,
                      undefined,
                      true
                    );
                  }
                }}
                onAlwaysLoadRemoteImages={() =>
                  void handleAlwaysLoadRemoteImages()
                }
                onToggleDarkReader={handleToggleDarkReader}
                onToggleRead={(id, nextIsRead) =>
                  void handleToggleRead(id, nextIsRead)
                }
                onToggleStar={(id, nextStarred) =>
                  void handleToggleStar(id, nextStarred)
                }
                onReply={(detail) =>
                  handleOpenComposeForDetail("reply", detail)
                }
                onReplyAll={(detail) =>
                  handleOpenComposeForDetail("replyAll", detail)
                }
                onForward={(detail) =>
                  handleOpenComposeForDetail("forward", detail)
                }
                onDelete={(detail) =>
                  void handleRequestDeleteMessage(detail.summary)
                }
                onRestoreMessage={(msg) => void handleRestoreMessage(msg)}
                onClose={handleCloseReader}
                onCopyOtp={handleCopyOtp}
                onOpenExternalUrl={handleOpenExternalUrl}
                onDownloadAttachment={handleDownloadAttachmentInReader}
                onOpenLocalAttachment={handleOpenLocalAttachmentInReader}
                onRevealLocalAttachment={handleRevealLocalAttachmentInReader}
                onDeleteLocalAttachment={handleDeleteLocalAttachmentInReader}
              />
            </>
          )}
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
          if (
            updated.autoLoadRemoteImages &&
            selectedMessageId &&
            messageDetail?.hasRemoteImages &&
            !messageDetail.remoteImagesLoaded
          ) {
            void loadMessageDetailById(selectedMessageId, true, undefined, true);
          }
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

      {/* Compose / Reply / Forward Modal */}
      <ComposeModal
        open={composeOpen}
        mode={composeMode}
        accounts={accounts}
        initialAccountId={composeInitialAccountId}
        sourceDetail={composeSourceDetail}
        onClose={() => setComposeOpen(false)}
        onSent={(info) => {
          setComposeOpen(false);
          pushToast({
            kind: "success",
            title: "邮件已发送",
            description: info.to.join(", "),
          });
          void refreshAccounts();
          void refreshFolderCounts();
          if (quickView === "folder" && activeFolder === "sent") {
            void handleSyncFolder("sent", true);
          }
        }}
      />

      {/* Permanent Delete Confirmation Modal (Trash Folder) */}
      {pendingPermanentDelete && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
          onMouseDown={(e) => {
            if (e.target === e.currentTarget && !permanentDeleting) {
              setPendingPermanentDelete(null);
            }
          }}
        >
          <div className="w-full max-w-[420px] overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl">
            <div className="flex items-start justify-between gap-3 px-5 pt-5 pb-3">
              <div className="flex items-start gap-3">
                <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-rose-500/12 text-rose-600 dark:text-rose-400">
                  <AlertTriangle className="h-4.5 w-4.5" />
                </div>
                <div>
                  <h3 className="text-[14.5px] font-semibold text-[var(--text-primary)]">
                    彻底删除邮件
                  </h3>
                  <p className="mt-1 text-xs leading-relaxed text-[var(--text-muted)]">
                    确认彻底删除这封邮件？将从邮箱服务器永久清除，无法恢复。
                  </p>
                  {pendingPermanentDelete.subject.trim() && (
                    <p className="mt-2 truncate rounded-lg bg-[var(--surface-subtle)] px-2.5 py-1.5 text-[11.5px] font-medium text-[var(--text-secondary)]">
                      {pendingPermanentDelete.subject}
                    </p>
                  )}
                </div>
              </div>
              <button
                type="button"
                onClick={() => setPendingPermanentDelete(null)}
                disabled={permanentDeleting}
                className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="flex items-center justify-end gap-2 border-t border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-3">
              <button
                type="button"
                onClick={() => setPendingPermanentDelete(null)}
                disabled={permanentDeleting}
                className="inline-flex h-8 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => void handleConfirmPermanentDelete()}
                disabled={permanentDeleting}
                className="inline-flex h-8 items-center gap-1.5 rounded-lg bg-rose-600 px-3.5 text-xs font-medium text-white transition-colors hover:bg-rose-700 disabled:opacity-50"
              >
                {permanentDeleting ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Trash2 className="h-3.5 w-3.5" />
                )}
                <span>{permanentDeleting ? "删除中..." : "彻底删除"}</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Empty Trash Confirmation Modal */}
      {pendingEmptyTrash && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
          onMouseDown={(e) => {
            if (e.target === e.currentTarget && !isEmptyingTrash) {
              setPendingEmptyTrash(false);
            }
          }}
        >
          <div className="w-full max-w-[420px] overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl">
            <div className="flex items-start justify-between gap-3 px-5 pt-5 pb-3">
              <div className="flex items-start gap-3">
                <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-rose-500/12 text-rose-600 dark:text-rose-400">
                  <AlertTriangle className="h-4.5 w-4.5" />
                </div>
                <div>
                  <h3 className="text-[14.5px] font-semibold text-[var(--text-primary)]">
                    清空回收站
                  </h3>
                  <p className="mt-1 text-xs leading-relaxed text-[var(--text-muted)]">
                    确定彻底清空「{emptyTrashScopeLabel} · 回收站」吗？将同步永久删除邮箱服务器回收站中的全部邮件，删除后无法恢复。
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setPendingEmptyTrash(false)}
                disabled={isEmptyingTrash}
                className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="flex items-center justify-end gap-2 border-t border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-3">
              <button
                type="button"
                onClick={() => setPendingEmptyTrash(false)}
                disabled={isEmptyingTrash}
                className="inline-flex h-8 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => void handleConfirmEmptyTrash()}
                disabled={isEmptyingTrash}
                className="inline-flex h-8 items-center gap-1.5 rounded-lg bg-rose-600 px-3.5 text-xs font-medium text-white transition-colors hover:bg-rose-700 disabled:opacity-50"
              >
                {isEmptyingTrash ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Trash2 className="h-3.5 w-3.5" />
                )}
                <span>{isEmptyingTrash ? "清空中..." : "彻底清空"}</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Floating In-App Action Feedback Toasts */}
      <ToastContainer toasts={toasts} onDismiss={dismissToast} />
    </div>
  );
}
