import { useState } from "react";
import {
  AlertCircle,
  Check,
  CheckCircle2,
  Copy,
  Info,
  KeyRound,
  X,
} from "lucide-react";
import { formatOtpDisplay } from "../lib/format";
import type { ToastItem } from "../types";

interface ToastContainerProps {
  toasts: ToastItem[];
  onDismiss: (id: string) => void;
  onCopyOtp: (code: string) => Promise<void>;
  onOpenMessage: (messageId: string) => void;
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
      className="pointer-events-auto cursor-pointer rounded-xl border border-emerald-200/90 bg-white/95 p-3.5 shadow-lg backdrop-blur-md transition-colors hover:border-emerald-300 dark:border-emerald-500/30 dark:bg-zinc-900/95 dark:hover:border-emerald-500/50"
    >
      <div className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 flex-wrap items-center gap-1.5">
          <KeyRound className="h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
          <span className="text-xs font-semibold text-zinc-900 dark:text-zinc-100">
            收到新验证码
          </span>
          {otp.autoCopied && (
            <span className="inline-flex shrink-0 items-center rounded-full bg-emerald-500/15 px-1.5 py-0.5 text-[10px] font-medium text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-300">
              已自动复制 ✓
            </span>
          )}
          <span className="inline-flex max-w-[120px] items-center gap-1 rounded bg-zinc-100 px-1.5 py-0.5 text-[10px] font-medium text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300">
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
          className="rounded p-0.5 text-zinc-400 hover:bg-zinc-100 hover:text-zinc-700 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>

      <p className="mt-1 truncate text-[11px] text-zinc-500 dark:text-zinc-400">
        {otp.fromName || "未知发件人"} · {otp.subject || "(无主题)"}
      </p>

      <div className="mt-2.5 flex items-center justify-between gap-2 rounded-lg border border-emerald-200/80 bg-emerald-50/75 px-3 py-2 dark:border-emerald-500/25 dark:bg-emerald-500/10">
        <span className="font-mono text-lg font-semibold tracking-[0.14em] tabular-nums text-emerald-900 dark:text-emerald-100">
          {formatOtpDisplay(otp.otpCode)}
        </span>
        <button
          type="button"
          onClick={(e) => void handleCopy(e)}
          className={`inline-flex h-7 items-center gap-1 rounded-md px-2.5 text-xs font-medium transition-colors ${
            copied
              ? "bg-emerald-700 text-white dark:bg-emerald-400 dark:text-zinc-950"
              : "bg-emerald-600 text-white hover:bg-emerald-700 dark:bg-emerald-500 dark:text-zinc-950 dark:hover:bg-emerald-400"
          }`}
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

export function ToastContainer({
  toasts,
  onDismiss,
  onCopyOtp,
  onOpenMessage,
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
              : "text-blue-600 dark:text-blue-400";

        return (
          <div
            key={toast.id}
            className="pointer-events-auto flex items-start gap-2.5 rounded-xl border border-zinc-200/90 bg-white/95 px-3.5 py-2.5 shadow-lg backdrop-blur-md dark:border-zinc-800 dark:bg-zinc-900/95"
          >
            <Icon className={`mt-0.5 h-4 w-4 shrink-0 ${iconColor}`} />
            <div className="min-w-0 flex-1">
              <div className="text-xs font-medium text-zinc-900 dark:text-zinc-100">
                {toast.title}
              </div>
              {toast.description && (
                <div className="mt-0.5 break-words text-[11px] text-zinc-500 dark:text-zinc-400">
                  {toast.description}
                </div>
              )}
            </div>
            <button
              type="button"
              onClick={() => onDismiss(toast.id)}
              className="rounded p-0.5 text-zinc-400 hover:bg-zinc-100 hover:text-zinc-700 dark:hover:bg-zinc-800 dark:hover:text-zinc-200"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
