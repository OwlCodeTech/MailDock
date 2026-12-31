import { useState } from "react";
import {
  AlertCircle,
  BellOff,
  Check,
  CheckCircle2,
  Copy,
  Info,
  KeyRound,
  Mail,
  X,
} from "lucide-react";
import { formatOtpDisplay } from "../lib/format";
import type { ToastItem } from "../types";

interface ToastContainerProps {
  toasts: ToastItem[];
  onDismiss: (id: string) => void;
  onCopyOtp: (code: string) => Promise<void>;
  onOpenMessage: (messageId: string) => void;
  onMuteSender?: (fromEmail: string) => void;
}

function OtpToastCard({
  toast,
  onDismiss,
  onCopyOtp,
  onOpenMessage,
}: {
  toast: Extract<ToastItem, { kind: "otp" }>;
  onDismiss: (id: string) => void;
  onCopyOtp: (code: string) => Promise<void>;
  onOpenMessage: (messageId: string) => void;
}) {
  const [copied, setCopied] = useState(false);
  const { otp } = toast;

  const handleCopy = async (e: React.MouseEvent) => {
    e.stopPropagation();
    try {
      await onCopyOtp(otp.otpCode);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1600);
    } catch {
      // handled upstream
    }
  };

  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => {
        onOpenMessage(otp.messageId);
        onDismiss(toast.id);
      }}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          onOpenMessage(otp.messageId);
          onDismiss(toast.id);
        }
      }}
      className="pointer-events-auto cursor-pointer rounded-xl border border-[var(--accent-border)] bg-[var(--surface-elevated)]/95 p-3.5 shadow-lg backdrop-blur-md transition-colors duration-150 hover:border-[var(--accent)]"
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
          <span className="inline-flex max-w-[120px] items-center gap-1 text-[10.5px] text-[var(--text-muted)]">
            <span
              className="h-1.5 w-1.5 shrink-0 rounded-full"
              style={{ backgroundColor: otp.accountColor }}
            />
            <span className="truncate">{otp.accountLabel}</span>
          </span>
        </div>
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            onDismiss(toast.id);
          }}
          className="rounded p-0.5 text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      <p className="mt-1 truncate text-[11px] text-[var(--text-muted)]">
        {otp.fromName || "未知发件人"} · {otp.subject || "(无主题)"}
      </p>

      <div className="mt-2.5 flex items-center justify-between gap-2 rounded-lg border border-[var(--accent-border)] bg-[var(--accent-soft)] px-3 py-2">
        <span className="font-mono text-lg font-semibold tracking-[0.14em] tabular-nums text-[var(--text-primary)]">
          {formatOtpDisplay(otp.otpCode)}
        </span>
        <button
          type="button"
          onClick={(e) => void handleCopy(e)}
          className="btn-accent inline-flex h-7 items-center gap-1 rounded-md px-2.5 text-xs font-medium"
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

function NewMailToastCard({
  toast,
  onDismiss,
  onOpenMessage,
  onMuteSender,
}: {
  toast: Extract<ToastItem, { kind: "mail" }>;
  onDismiss: (id: string) => void;
  onOpenMessage: (messageId: string) => void;
  onMuteSender?: (fromEmail: string) => void;
}) {
  const { mail } = toast;
  const sender = mail.fromName.trim() || mail.fromEmail;

  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => {
        onOpenMessage(mail.localMessageId);
        onDismiss(toast.id);
      }}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          onOpenMessage(mail.localMessageId);
          onDismiss(toast.id);
        }
      }}
      className="pointer-events-auto cursor-pointer rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)]/95 p-3.5 shadow-lg backdrop-blur-md transition-colors duration-150 hover:border-[var(--accent)]"
    >
      <div className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 flex-wrap items-center gap-1.5">
          <Mail className="h-3.5 w-3.5 shrink-0 text-[var(--accent-soft-fg)]" />
          <span className="text-xs font-semibold text-[var(--text-primary)]">
            收到新邮件
          </span>
          <span className="inline-flex max-w-[120px] items-center gap-1 text-[10.5px] text-[var(--text-muted)]">
            <span
              className="h-1.5 w-1.5 shrink-0 rounded-full"
              style={{ backgroundColor: mail.accountColor }}
            />
            <span className="truncate">{mail.accountLabel}</span>
          </span>
        </div>
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            onDismiss(toast.id);
          }}
          className="rounded p-0.5 text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      <p className="mt-1 truncate text-[11px] text-[var(--text-muted)]">
        {sender}
      </p>

      <div className="mt-1 truncate text-xs font-medium text-[var(--text-primary)]">
        {mail.subject.trim() || "(无主题)"}
      </div>

      {mail.snippet.trim() && (
        <p className="mt-1 line-clamp-2 text-[11px] leading-relaxed text-[var(--text-muted)]">
          {mail.snippet}
        </p>
      )}

      {mail.fromEmail.trim() && onMuteSender && (
        <div className="mt-2 flex items-center justify-end border-t border-[var(--border-hairline)] pt-2">
          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onMuteSender(mail.fromEmail);
              onDismiss(toast.id);
            }}
            className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          >
            <BellOff className="h-3 w-3 shrink-0" />
            <span>静音此发件人</span>
          </button>
        </div>
      )}
    </div>
  );
}

export function ToastContainer({
  toasts,
  onDismiss,
  onCopyOtp,
  onOpenMessage,
  onMuteSender,
}: ToastContainerProps) {
  if (toasts.length === 0) return null;

  return (
    <div className="pointer-events-none fixed right-4 bottom-4 z-50 flex w-[340px] max-w-[calc(100vw-2rem)] flex-col gap-2">
      {toasts.map((toast) => {
        if (toast.kind === "otp") {
          return (
            <OtpToastCard
              key={toast.id}
              toast={toast}
              onDismiss={onDismiss}
              onCopyOtp={onCopyOtp}
              onOpenMessage={onOpenMessage}
            />
          );
        }

        if (toast.kind === "mail") {
          return (
            <NewMailToastCard
              key={toast.id}
              toast={toast}
              onDismiss={onDismiss}
              onOpenMessage={onOpenMessage}
              onMuteSender={onMuteSender}
            />
          );
        }

        const Icon =
          toast.kind === "error"
            ? AlertCircle
            : toast.kind === "success"
              ? CheckCircle2
              : Info;

        const iconColor =
          toast.kind === "error"
            ? "text-red-500 dark:text-red-400"
            : toast.kind === "success"
              ? "text-emerald-600 dark:text-emerald-400"
              : "text-[var(--accent-soft-fg)]";

        return (
          <div
            key={toast.id}
            className="pointer-events-auto flex items-start gap-2.5 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)]/95 px-3.5 py-2.5 shadow-lg backdrop-blur-md"
          >
            <Icon className={`mt-0.5 h-4 w-4 shrink-0 ${iconColor}`} />
            <div className="min-w-0 flex-1">
              <div className="text-xs font-medium text-[var(--text-primary)]">
                {toast.title}
              </div>
              {toast.description && (
                <div className="mt-0.5 break-words text-[11px] text-[var(--text-muted)]">
                  {toast.description}
                </div>
              )}
            </div>
            <button
              type="button"
              onClick={() => onDismiss(toast.id)}
              className="rounded p-0.5 text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
