import { useCallback, useEffect, useRef, useState } from "react";
import {
  BellOff,
  Check,
  Copy,
  KeyRound,
  Mail,
  MailOpen,
  Package,
  Receipt,
  ShieldAlert,
  X,
} from "lucide-react";
import { formatOtpDisplay } from "../lib/format";
import {
  copyToClipboard,
  getSettings,
  isTauriRuntime,
  onPopupQueueUpdated,
  onSettingsUpdated,
  popupDismiss,
  popupGetQueue,
  popupMarkRead,
  popupMuteSender,
  popupOpenMessage,
  popupResize,
} from "../lib/tauri";
import { applyThemeAndAccent, readCachedThemePreference } from "../lib/theme";
import type { MailCategory, PopupItem, ThemeMode } from "../types";

const OTP_AUTO_DISMISS_MS = 15_000;
const MAIL_AUTO_DISMISS_MS = 10_000;
const TICK_INTERVAL_MS = 250;

function CategoryMicroBadge({ category }: { category: MailCategory }) {
  if (category === "security") {
    return (
      <span className="inline-flex shrink-0 items-center gap-0.5 rounded bg-amber-500/12 px-1.5 py-0.5 text-[10px] font-medium text-amber-700 dark:text-amber-300">
        <ShieldAlert className="h-2.5 w-2.5 shrink-0" />
        <span>安全</span>
      </span>
    );
  }
  if (category === "billing") {
    return (
      <span className="inline-flex shrink-0 items-center gap-0.5 rounded bg-[var(--surface-subtle)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--text-secondary)]">
        <Receipt className="h-2.5 w-2.5 shrink-0" />
        <span>账单</span>
      </span>
    );
  }
  if (category === "order") {
    return (
      <span className="inline-flex shrink-0 items-center gap-0.5 rounded bg-[var(--surface-subtle)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--text-secondary)]">
        <Package className="h-2.5 w-2.5 shrink-0" />
        <span>订单</span>
      </span>
    );
  }
  return null;
}

function OtpPopupCard({
  item,
  onDismiss,
  onOpen,
}: {
  item: Extract<PopupItem, { kind: "otp" }>;
  onDismiss: (id: string) => void;
  onOpen: (popupId: string, messageId: string) => void;
}) {
  const [copied, setCopied] = useState(false);
  const dismissTimerRef = useRef<number | null>(null);
  const { otp } = item;
  const targetMessageId = otp.localMessageId || otp.messageId;

  useEffect(() => {
    return () => {
      if (dismissTimerRef.current !== null) {
        window.clearTimeout(dismissTimerRef.current);
      }
    };
  }, []);

  const handleCopy = async (e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await copyToClipboard(otp.otpCode);
      setCopied(true);
      if (dismissTimerRef.current !== null) {
        window.clearTimeout(dismissTimerRef.current);
      }
      dismissTimerRef.current = window.setTimeout(() => {
        onDismiss(item.id);
      }, 1200);
    } catch {
      // Clipboard write failed; keep card visible so user can retry or click through
    }
  };

  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => onOpen(item.id, targetMessageId)}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          onOpen(item.id, targetMessageId);
        }
      }}
      className="cursor-pointer rounded-xl border border-[var(--accent-border)] bg-[var(--surface-elevated)] p-3.5 shadow-lg transition-colors duration-150 hover:border-[var(--accent)]"
    >
      <div className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 flex-wrap items-center gap-1.5">
          <KeyRound className="h-3.5 w-3.5 shrink-0 text-[var(--accent-soft-fg)]" />
          <span className="text-xs font-semibold text-[var(--text-primary)]">
            收到新验证码
          </span>
          {otp.autoCopied && (
            <span className="inline-flex shrink-0 items-center rounded-md bg-[var(--accent-soft)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--accent-soft-fg)]">
              已自动复制
            </span>
          )}
          {otp.accountLabel && (
            <span className="max-w-[110px] truncate rounded bg-[var(--surface-subtle)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--text-muted)]">
              {otp.accountLabel}
            </span>
          )}
        </div>
        <button
          type="button"
          aria-label="关闭通知"
          onClick={(e) => {
            e.stopPropagation();
            onDismiss(item.id);
          }}
          className="rounded p-0.5 text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      <p className="mt-1 truncate text-[11px] text-[var(--text-muted)]">
        {otp.fromName.trim() || "未知发件人"} · {otp.subject.trim() || "(无主题)"}
      </p>

      <div className="mt-2.5 flex items-center justify-between gap-2 rounded-lg border border-[var(--accent-border)] bg-[var(--accent-soft)] px-3 py-2">
        <span className="font-mono text-lg font-semibold tracking-[0.14em] tabular-nums text-[var(--text-primary)]">
          {formatOtpDisplay(otp.otpCode)}
        </span>
        <button
          type="button"
          onClick={(e) => void handleCopy(e)}
          className="btn-accent inline-flex h-7 shrink-0 items-center gap-1 rounded-md px-2.5 text-xs font-medium"
        >
          {copied ? (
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
    </div>
  );
}

function MailPopupCard({
  item,
  onDismiss,
  onOpen,
  onMarkRead,
  onMuteSender,
}: {
  item: Extract<PopupItem, { kind: "mail" }>;
  onDismiss: (id: string) => void;
  onOpen: (popupId: string, messageId: string) => void;
  onMarkRead: (popupId: string, messageId: string) => void;
  onMuteSender: (popupId: string, fromEmail: string) => void;
}) {
  const { mail } = item;
  const sender = mail.fromName.trim() || mail.fromEmail.trim() || "未知发件人";

  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => onOpen(item.id, mail.localMessageId)}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          onOpen(item.id, mail.localMessageId);
        }
      }}
      className="cursor-pointer rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] p-3.5 shadow-lg transition-colors duration-150 hover:border-[var(--accent)]"
    >
      <div className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 items-center gap-1.5">
          <Mail className="h-3.5 w-3.5 shrink-0 text-[var(--accent-soft-fg)]" />
          <span className="truncate text-xs font-semibold text-[var(--text-primary)]">
            {sender}
          </span>
          <CategoryMicroBadge category={mail.category} />
        </div>
        <button
          type="button"
          aria-label="关闭通知"
          onClick={(e) => {
            e.stopPropagation();
            onDismiss(item.id);
          }}
          className="rounded p-0.5 text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      <div className="mt-1 truncate text-xs font-semibold text-[var(--text-primary)]">
        {mail.subject.trim() || "(无主题)"}
      </div>

      {mail.snippet.trim() && (
        <p className="mt-0.5 line-clamp-2 text-[11px] leading-relaxed text-[var(--text-muted)]">
          {mail.snippet}
        </p>
      )}

      <div className="mt-2.5 flex items-center justify-end gap-1.5 border-t border-[var(--border-hairline)] pt-2">
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            onMarkRead(item.id, mail.localMessageId);
          }}
          className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <MailOpen className="h-3 w-3 shrink-0" />
          <span>标为已读</span>
        </button>
        {mail.fromEmail.trim() && (
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onMuteSender(item.id, mail.fromEmail);
            }}
            className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <BellOff className="h-3 w-3 shrink-0" />
            <span>静音此发件人</span>
          </button>
        )}
      </div>
    </div>
  );
}

export function DesktopNotifyPopup() {
  const [items, setItems] = useState<PopupItem[]>([]);
  const [hovered, setHovered] = useState(false);

  const stackRef = useRef<HTMLDivElement>(null);
  const lastReportedHeightRef = useRef<number>(0);
  const elapsedMsRef = useRef<Map<string, number>>(new Map());
  const themePrefRef = useRef<{ theme: ThemeMode; accentColor: string }>(
    readCachedThemePreference()
  );

  // Sync theme and accent color from backend settings and system color scheme
  useEffect(() => {
    let active = true;
    const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");

    const applyCurrentTheme = () => {
      applyThemeAndAccent(
        themePrefRef.current.theme,
        themePrefRef.current.accentColor,
        false
      );
    };

    applyCurrentTheme();
    mediaQuery.addEventListener("change", applyCurrentTheme);

    let unlistenSettings: (() => void) | null = null;
    if (isTauriRuntime()) {
      void getSettings()
        .then((s) => {
          if (!active) return;
          themePrefRef.current = {
            theme: s.theme,
            accentColor: s.accentColor,
          };
          applyCurrentTheme();
        })
        .catch(() => {});

      void onSettingsUpdated((updated) => {
        if (!active) return;
        themePrefRef.current = {
          theme: updated.theme,
          accentColor: updated.accentColor,
        };
        applyCurrentTheme();
      }).then((fn) => {
        if (!active) {
          fn();
        } else {
          unlistenSettings = fn;
        }
      });
    }

    return () => {
      active = false;
      mediaQuery.removeEventListener("change", applyCurrentTheme);
      unlistenSettings?.();
    };
  }, []);

  // Hydrate initial popup queue and subscribe to live queue updates
  useEffect(() => {
    if (!isTauriRuntime()) return;
    let active = true;
    let unlistenQueue: (() => void) | null = null;

    void popupGetQueue()
      .then((initial) => {
        if (active) setItems(initial);
      })
      .catch(() => {});

    void onPopupQueueUpdated((nextItems) => {
      if (active) setItems(nextItems);
    }).then((fn) => {
      if (!active) {
        fn();
      } else {
        unlistenQueue = fn;
      }
    });

    return () => {
      active = false;
      unlistenQueue?.();
    };
  }, []);

  // Clean up elapsed trackers for dismissed items
  useEffect(() => {
    const liveIds = new Set(items.map((it) => it.id));
    for (const id of elapsedMsRef.current.keys()) {
      if (!liveIds.has(id)) {
        elapsedMsRef.current.delete(id);
      }
    }
    if (items.length === 0) {
      lastReportedHeightRef.current = 0;
    }
  }, [items]);

  const handleDismiss = useCallback((id: string) => {
    elapsedMsRef.current.delete(id);
    setItems((prev) => prev.filter((item) => item.id !== id));
    void popupDismiss(id).catch(() => {});
  }, []);

  const handleOpen = useCallback((popupId: string, messageId: string) => {
    elapsedMsRef.current.delete(popupId);
    setItems((prev) => prev.filter((item) => item.id !== popupId));
    void popupOpenMessage(popupId, messageId).catch(() => {});
  }, []);

  const handleMarkRead = useCallback((popupId: string, messageId: string) => {
    elapsedMsRef.current.delete(popupId);
    setItems((prev) => prev.filter((item) => item.id !== popupId));
    void popupMarkRead(popupId, messageId).catch(() => {});
  }, []);

  const handleMuteSender = useCallback((popupId: string, fromEmail: string) => {
    elapsedMsRef.current.delete(popupId);
    setItems((prev) => prev.filter((item) => item.id !== popupId));
    void popupMuteSender(popupId, fromEmail).catch(() => {});
  }, []);

  // Hover-paused auto-dismiss countdown per card (OTP 15s, Mail 10s)
  useEffect(() => {
    if (items.length === 0 || hovered) return;

    const interval = window.setInterval(() => {
      const expiredIds: string[] = [];
      for (const item of items) {
        const ttl =
          item.kind === "otp" ? OTP_AUTO_DISMISS_MS : MAIL_AUTO_DISMISS_MS;
        const nextElapsed =
          (elapsedMsRef.current.get(item.id) ?? 0) + TICK_INTERVAL_MS;
        elapsedMsRef.current.set(item.id, nextElapsed);
        if (nextElapsed >= ttl) {
          expiredIds.push(item.id);
        }
      }
      for (const id of expiredIds) {
        handleDismiss(id);
      }
    }, TICK_INTERVAL_MS);

    return () => window.clearInterval(interval);
  }, [items, hovered, handleDismiss]);

  // Measure rendered stack height and re-anchor popup cleanly at bottom-right
  useEffect(() => {
    const el = stackRef.current;
    if (!el || items.length === 0) return;

    const reportHeight = () => {
      const measured = Math.ceil(el.getBoundingClientRect().height);
      if (measured > 0 && measured !== lastReportedHeightRef.current) {
        lastReportedHeightRef.current = measured;
        void popupResize(measured).catch(() => {});
      }
    };

    reportHeight();
    const observer = new ResizeObserver(() => {
      reportHeight();
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, [items]);

  if (items.length === 0) {
    return null;
  }

  return (
    <div
      className="h-screen w-screen overflow-hidden bg-transparent select-none"
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
    >
      <div ref={stackRef} className="flex flex-col gap-2.5 p-2">
        {items.map((item) =>
          item.kind === "otp" ? (
            <OtpPopupCard
              key={item.id}
              item={item}
              onDismiss={handleDismiss}
              onOpen={handleOpen}
            />
          ) : (
            <MailPopupCard
              key={item.id}
              item={item}
              onDismiss={handleDismiss}
              onOpen={handleOpen}
              onMarkRead={handleMarkRead}
              onMuteSender={handleMuteSender}
            />
          )
        )}
      </div>
    </div>
  );
}
