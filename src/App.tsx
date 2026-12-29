import { useCallback, useEffect, useRef, useState } from "react";
import { AccountModal } from "./components/AccountModal";
import { MessageList } from "./components/MessageList";
import { MessageReader } from "./components/MessageReader";
import { SettingsModal } from "./components/SettingsModal";
import { Sidebar } from "./components/Sidebar";
import { ToastContainer } from "./components/Toast";
import {
  copyToClipboard,
  formatError,
  getMessageDetail,
  getSettings,
  isTauriRuntime,
  listAccounts,
  listMessages,
  markAllRead,
  markMessageRead,
  onMailUpdated,
  onNewOtp,
  onSyncStatus,
  syncAccountNow,
  syncAllNow,
  updateSettings,
} from "./lib/tauri";
import {
  DEFAULT_SETTINGS,
  type AccountSummary,
  type AppSettingsView,
  type MessageDetail,
  type MessageSummary,
  type ProviderKind,
  type SettingsSection,
  type SyncStatusEvent,
  type ThemeMode,
  type ToastItem,
  type ViewScope,
} from "./types";

const THEME_CYCLE: ThemeMode[] = ["system", "light", "dark"];

export default function App() {
  const [accounts, setAccounts] = useState<AccountSummary[]>([]);
  const [settings, setSettings] = useState<AppSettingsView>(DEFAULT_SETTINGS);
  const [viewScope, setViewScope] = useState<ViewScope>({ kind: "all" });

  const [messages, setMessages] = useState<MessageSummary[]>([]);
  const [messagesLoading, setMessagesLoading] = useState(false);

  const [searchQuery, setSearchQuery] = useState("");
  const [debouncedSearch, setDebouncedSearch] = useState("");
  const [otpOnlyChip, setOtpOnlyChip] = useState(false);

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
      toast: Omit<Extract<ToastItem, { kind: "success" | "info" | "error" }>, "id">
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

  // Theme application (Tailwind v4 class-based dark mode)
  useEffect(() => {
    const root = document.documentElement;
    const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");

    const applyTheme = () => {
      const isDark =
        settings.theme === "dark" ||
        (settings.theme === "system" && mediaQuery.matches);
      root.classList.toggle("dark", isDark);
    };

    applyTheme();
    mediaQuery.addEventListener("change", applyTheme);
    return () => mediaQuery.removeEventListener("change", applyTheme);
  }, [settings.theme]);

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

  // Fetch messages for current scope & filters
  const refreshMessages = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const reqId = ++messagesReqIdRef.current;
    setMessagesLoading(true);
    try {
      const result = await listMessages({
        accountId: viewScope.kind === "account" ? viewScope.accountId : null,
        search: debouncedSearch.trim() ? debouncedSearch.trim() : null,
        otpOnly: viewScope.kind === "otp" || otpOnlyChip ? true : null,
        limit: 200,
        offset: 0,
      });
      if (reqId === messagesReqIdRef.current) {
        setMessages(result);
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
  }, [viewScope, debouncedSearch, otpOnlyChip, pushToast]);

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

  // Reload messages whenever scope/filters change
  useEffect(() => {
    void refreshMessages();
  }, [refreshMessages]);

  // Load message detail
  const loadMessageDetailById = useCallback(
    async (messageId: string, loadRemoteImages: boolean) => {
      if (!isTauriRuntime()) return;
      const reqId = ++detailReqIdRef.current;
      if (loadRemoteImages) {
        setDetailLoadingImages(true);
      } else {
        setDetailLoading(true);
        setDetailError(null);
      }
      try {
        const detail = await getMessageDetail(messageId, loadRemoteImages);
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
    [pushToast]
  );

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
        setAccounts((prev) =>
          prev.map((acc) =>
            acc.id === msg.accountId
              ? { ...acc, unreadCount: Math.max(0, acc.unreadCount - 1) }
              : acc
          )
        );
        void markMessageRead(msg.id, true).catch(() => {
          void refreshAccounts();
          void refreshMessages();
        });
      }
    },
    [loadMessageDetailById, refreshAccounts, refreshMessages]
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
        await refreshAccounts();
      } catch (err) {
        pushToast({
          kind: "error",
          title: "更新已读状态失败",
          description: formatError(err),
        });
      }
    },
    [refreshAccounts, pushToast]
  );

  const handleMarkAllRead = useCallback(async () => {
    if (!isTauriRuntime()) return;
    const accountId =
      viewScope.kind === "account" ? viewScope.accountId : null;
    try {
      await markAllRead(accountId);
      setMessages((prev) => prev.map((m) => ({ ...m, isReadLocal: true })));
      setMessageDetail((prev) =>
        prev
          ? { ...prev, summary: { ...prev.summary, isReadLocal: true } }
          : prev
      );
      await refreshAccounts();
      pushToast({ kind: "success", title: "已全部标记为已读" });
    } catch (err) {
      pushToast({
        kind: "error",
        title: "批量标记已读失败",
        description: formatError(err),
      });
    }
  }, [viewScope, refreshAccounts, pushToast]);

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
        await Promise.all([refreshAccounts(), refreshMessages()]);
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
    [refreshAccounts, refreshMessages, pushToast]
  );

  const handleRefreshAll = useCallback(async () => {
    if (!isTauriRuntime() || accounts.length === 0 || isSyncingAll) return;
    setIsSyncingAll(true);
    try {
      const results = await syncAllNow();
      setSyncStatusMap((prev) => {
        const next = { ...prev };
        for (const ev of results) {
          next[ev.accountId] = ev;
        }
        return next;
      });
      await Promise.all([refreshAccounts(), refreshMessages()]);
      const totalNew = results.reduce((sum, r) => sum + r.newCount, 0);
      const failedCount = results.filter((r) => r.state === "error").length;
      if (failedCount > 0) {
        pushToast({
          kind: "error",
          title: `${failedCount} 个邮箱同步失败`,
          description: "鼠标悬停左侧红点图标可查看错误详情",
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
  }, [accounts.length, isSyncingAll, refreshAccounts, refreshMessages, pushToast]);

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

  const handleOpenMessageFromToast = useCallback(
    (messageId: string) => {
      setSelectedMessageId(messageId);
      void loadMessageDetailById(messageId, false);
      void markMessageRead(messageId, true)
        .then(() => Promise.all([refreshAccounts(), refreshMessages()]))
        .catch(() => {});
    },
    [loadMessageDetailById, refreshAccounts, refreshMessages]
  );

  // Refs for live event subscriptions so listeners never go stale
  const refreshAccountsRef = useRef(refreshAccounts);
  const refreshMessagesRef = useRef(refreshMessages);
  const pushToastRef = useRef(pushToast);

  useEffect(() => {
    refreshAccountsRef.current = refreshAccounts;
    refreshMessagesRef.current = refreshMessages;
    pushToastRef.current = pushToast;
  }, [refreshAccounts, refreshMessages, pushToast]);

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
            if (event.state === "idle" && event.newCount > 0) {
              void refreshMessagesRef.current();
            }
          }
        }),
        onMailUpdated(() => {
          if (!active) return;
          void refreshAccountsRef.current();
          void refreshMessagesRef.current();
        }),
        onNewOtp((otpEvent) => {
          if (!active) return;
          pushToastRef.current({ kind: "otp", otp: otpEvent }, 9000);
          void refreshAccountsRef.current();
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

      if (mod && e.key.toLowerCase() === "k") {
        e.preventDefault();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
        return;
      }

      if (mod && e.key.toLowerCase() === "r") {
        if (!accountModalOpen && !settingsModalOpen) {
          e.preventDefault();
          void handleRefreshAll();
        }
        return;
      }

      // Arrow key navigation through message list
      if (
        (e.key === "ArrowDown" || e.key === "ArrowUp") &&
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
    accountModalOpen,
    settingsModalOpen,
    messages,
    selectedMessageId,
    handleRefreshAll,
    handleSelectMessage,
  ]);

  const anySyncing =
    isSyncingAll ||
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

  return (
    <div className="flex h-screen w-screen overflow-hidden bg-zinc-50 text-zinc-900 dark:bg-zinc-950 dark:text-zinc-100">
      {/* Left Rail: Accounts & Navigation */}
      <Sidebar
        accounts={accounts}
        settings={settings}
        viewScope={viewScope}
        syncStatusMap={syncStatusMap}
        isSyncingAll={isSyncingAll}
        onSelectScope={(scope) => {
          setViewScope(scope);
          if (scope.kind === "otp") {
            setOtpOnlyChip(false);
          }
        }}
        onRefreshAll={() => void handleRefreshAll()}
        onSyncAccount={(id) => void handleSyncAccount(id)}
        onAddAccount={() => handleOpenAddAccount()}
        onEditAccount={handleOpenEditAccount}
        onOpenSettings={handleOpenSettings}
        onCycleTheme={() => void handleCycleTheme()}
      />

      {/* Middle Pane: Unified / Filtered Timeline */}
      <MessageList
        ref={searchInputRef}
        accounts={accounts}
        messages={messages}
        viewScope={viewScope}
        selectedMessageId={selectedMessageId}
        searchQuery={searchQuery}
        otpOnlyChip={otpOnlyChip}
        isLoading={messagesLoading}
        isSyncing={anySyncing}
        onSearchChange={setSearchQuery}
        onToggleOtpOnlyChip={() => setOtpOnlyChip((prev) => !prev)}
        onSelectMessage={handleSelectMessage}
        onMarkAllRead={() => void handleMarkAllRead()}
        onCopyOtp={handleCopyOtp}
        onAddAccountWithPreset={handleOpenAddAccount}
        onRefresh={() => {
          if (viewScope.kind === "account") {
            void handleSyncAccount(viewScope.accountId);
          } else {
            void handleRefreshAll();
          }
        }}
        onClearFilters={() => {
          setSearchQuery("");
          setDebouncedSearch("");
          setOtpOnlyChip(false);
        }}
      />

      {/* Right Pane: Sandboxed Email Reader + OTP Hero */}
      <MessageReader
        detail={messageDetail}
        isLoading={detailLoading}
        isLoadingImages={detailLoadingImages}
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
        onToggleRead={(id, nextIsRead) => void handleToggleRead(id, nextIsRead)}
        onCopyOtp={handleCopyOtp}
      />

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
          }
          if (messageDetail?.summary.accountId === deletedId) {
            setSelectedMessageId(null);
            setMessageDetail(null);
          }
          pushToast({ kind: "info", title: "邮箱账号已删除" });
          void Promise.all([refreshAccounts(), refreshMessages()]);
        }}
      />

      {/* Preferences & Proxy Settings Modal */}
      <SettingsModal
        isOpen={settingsModalOpen}
        initialSection={settingsSection}
        settings={settings}
        onClose={() => setSettingsModalOpen(false)}
        onSaved={(updated) => {
          setSettings(updated);
          setSettingsModalOpen(false);
          pushToast({ kind: "success", title: "设置已保存" });
        }}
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
