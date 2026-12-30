import { useEffect, useMemo, useRef, useState } from "react";
import {
  AlertCircle,
  Loader2,
  Paperclip,
  Send,
  X,
} from "lucide-react";
import { formatByteSize, formatFullDateTime } from "../lib/format";
import { formatError, sendMail } from "../lib/tauri";
import type {
  AccountSummary,
  MessageDetail,
  OutgoingAttachment,
} from "../types";

export type ComposeMode = "new" | "reply" | "replyAll" | "forward";

interface ComposeModalProps {
  open: boolean;
  mode: ComposeMode;
  accounts: AccountSummary[];
  initialAccountId?: string | null;
  sourceDetail?: MessageDetail | null;
  onClose: () => void;
  onSent: (info: {
    accountId: string;
    to: string[];
    subject: string;
  }) => void;
}

interface DraftAttachment {
  id: string;
  filename: string;
  mimeType: string;
  sizeBytes: number;
  contentBase64: string;
}

const MAX_ATTACHMENTS = 10;
const MAX_TOTAL_ATTACHMENT_BYTES = 25 * 1024 * 1024;
const EMAIL_RE = /^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]{2,}$/;

const MODE_TITLES: Record<ComposeMode, string> = {
  new: "写邮件",
  reply: "回复邮件",
  replyAll: "回复全部",
  forward: "转发邮件",
};

function prefixRe(subject: string): string {
  const trimmed = subject.trim();
  if (!trimmed) return "Re: ";
  if (/^re\s*:/i.test(trimmed)) return trimmed;
  return `Re: ${trimmed}`;
}

function prefixFwd(subject: string): string {
  const trimmed = subject.trim();
  if (!trimmed) return "Fwd: ";
  if (/^(fwd|fw)\s*:/i.test(trimmed)) return trimmed;
  return `Fwd: ${trimmed}`;
}

function extractEmailsFromHeader(raw: string): string[] {
  const results: string[] = [];
  const seen = new Set<string>();
  const matches =
    raw.match(/[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/g) ?? [];
  for (const match of matches) {
    const cleaned = match.trim();
    const lower = cleaned.toLowerCase();
    if (lower && !seen.has(lower)) {
      seen.add(lower);
      results.push(cleaned);
    }
  }
  return results;
}

function parseRecipientInput(raw: string): {
  valid: string[];
  invalid: string[];
} {
  const valid: string[] = [];
  const invalid: string[] = [];
  const seen = new Set<string>();

  const segments = raw
    .split(/[,;，；\n]+/)
    .map((s) => s.trim())
    .filter(Boolean);

  for (const segment of segments) {
    const angleMatches = segment.match(/<([^<>]+)>/g);
    if (angleMatches && angleMatches.length > 0) {
      for (const wrapped of angleMatches) {
        const inner = wrapped.slice(1, -1).trim();
        const lower = inner.toLowerCase();
        if (EMAIL_RE.test(inner)) {
          if (!seen.has(lower)) {
            seen.add(lower);
            valid.push(inner);
          }
        } else if (inner) {
          invalid.push(inner);
        }
      }
      continue;
    }

    const parts = segment.split(/\s+/).filter(Boolean);
    for (const part of parts) {
      const cleaned = part.replace(/^<|>$/g, "").trim();
      if (!cleaned) continue;
      const lower = cleaned.toLowerCase();
      if (EMAIL_RE.test(cleaned)) {
        if (!seen.has(lower)) {
          seen.add(lower);
          valid.push(cleaned);
        }
      } else {
        invalid.push(cleaned);
      }
    }
  }

  return { valid, invalid };
}

function extractPlainTextFromDetail(detail: MessageDetail): string {
  if (detail.textBody && detail.textBody.trim()) {
    return detail.textBody.trim();
  }
  if (detail.sanitizedHtml && detail.sanitizedHtml.trim()) {
    try {
      const doc = new DOMParser().parseFromString(
        detail.sanitizedHtml,
        "text/html"
      );
      const text = (doc.body?.textContent ?? "").replace(/\n{3,}/g, "\n\n").trim();
      if (text) return text;
    } catch {
      // Fallback to regex strip
    }
    return detail.sanitizedHtml
      .replace(/<style[\s\S]*?<\/style>/gi, "")
      .replace(/<script[\s\S]*?<\/script>/gi, "")
      .replace(/<[^>]+>/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }
  return detail.summary.snippet.trim();
}

function buildQuotedBody(detail: MessageDetail): string {
  const { summary } = detail;
  const sender = summary.fromName.trim()
    ? `${summary.fromName.trim()} <${summary.fromEmail}>`
    : summary.fromEmail;
  const orig = extractPlainTextFromDetail(detail);
  const quoted = orig
    ? orig
        .split(/\r?\n/)
        .map((line) => `> ${line}`)
        .join("\n")
    : "> ";
  return `\n\n在 ${formatFullDateTime(summary.dateTs)}，${sender} 写道：\n${quoted}`;
}

function buildForwardedBody(detail: MessageDetail): string {
  const { summary } = detail;
  const sender = summary.fromName.trim()
    ? `${summary.fromName.trim()} <${summary.fromEmail}>`
    : summary.fromEmail;
  const toLine = (detail.toRaw || summary.toRaw || "").trim();
  const orig = extractPlainTextFromDetail(detail);
  const headerLines = [
    "---------- 转发的邮件 ----------",
    `发件人：${sender}`,
    `日期：${formatFullDateTime(summary.dateTs)}`,
    `主题：${summary.subject.trim() || "(无主题)"}`,
    ...(toLine ? [`收件人：${toLine}`] : []),
  ];
  return `\n\n${headerLines.join("\n")}\n\n${orig}`;
}

function readFileAsBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = reader.result;
      if (typeof result !== "string") {
        reject(new Error(`无法读取文件 ${file.name}`));
        return;
      }
      const commaIdx = result.indexOf(",");
      resolve(commaIdx >= 0 ? result.slice(commaIdx + 1) : result);
    };
    reader.onerror = () => {
      reject(new Error(`读取文件失败：${file.name}`));
    };
    reader.readAsDataURL(file);
  });
}

export function ComposeModal({
  open,
  mode,
  accounts,
  initialAccountId,
  sourceDetail,
  onClose,
  onSent,
}: ComposeModalProps) {
  const [accountId, setAccountId] = useState("");
  const [toInput, setToInput] = useState("");
  const [ccInput, setCcInput] = useState("");
  const [subject, setSubject] = useState("");
  const [textBody, setTextBody] = useState("");
  const [inReplyTo, setInReplyTo] = useState<string | null>(null);
  const [references, setReferences] = useState<string | null>(null);
  const [attachments, setAttachments] = useState<DraftAttachment[]>([]);
  const [readingFiles, setReadingFiles] = useState(false);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const wasOpenRef = useRef(false);
  const toInputRef = useRef<HTMLInputElement>(null);
  const bodyTextareaRef = useRef<HTMLTextAreaElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (open && !wasOpenRef.current) {
      const fallbackAccountId =
        (sourceDetail &&
        mode !== "new" &&
        accounts.some((a) => a.id === sourceDetail.summary.accountId)
          ? sourceDetail.summary.accountId
          : null) ??
        (initialAccountId && accounts.some((a) => a.id === initialAccountId)
          ? initialAccountId
          : null) ??
        accounts[0]?.id ??
        "";

      const selectedAcc =
        accounts.find((a) => a.id === fallbackAccountId) ?? null;

      setAccountId(fallbackAccountId);
      setAttachments([]);
      setError(null);
      setSending(false);
      setReadingFiles(false);

      if (mode !== "new" && sourceDetail) {
        const src = sourceDetail.summary;
        const msgId = sourceDetail.messageId?.trim() || null;

        if (mode === "reply") {
          setToInput(src.fromEmail);
          setCcInput("");
          setSubject(prefixRe(src.subject));
          setTextBody(buildQuotedBody(sourceDetail));
          setInReplyTo(msgId);
          setReferences(msgId);
        } else if (mode === "replyAll") {
          setToInput(src.fromEmail);
          const ownEmailLower = (
            selectedAcc?.email ?? src.accountEmail
          ).toLowerCase();
          const fromEmailLower = src.fromEmail.toLowerCase();
          const ccCandidates = extractEmailsFromHeader(
            sourceDetail.toRaw || src.toRaw
          ).filter((addr) => {
            const lower = addr.toLowerCase();
            return lower !== ownEmailLower && lower !== fromEmailLower;
          });
          setCcInput(ccCandidates.join(", "));
          setSubject(prefixRe(src.subject));
          setTextBody(buildQuotedBody(sourceDetail));
          setInReplyTo(msgId);
          setReferences(msgId);
        } else {
          // forward
          setToInput("");
          setCcInput("");
          setSubject(prefixFwd(src.subject));
          setTextBody(buildForwardedBody(sourceDetail));
          setInReplyTo(null);
          setReferences(null);
        }
      } else {
        setToInput("");
        setCcInput("");
        setSubject("");
        setTextBody("");
        setInReplyTo(null);
        setReferences(null);
      }

      window.requestAnimationFrame(() => {
        if (mode === "reply" || mode === "replyAll") {
          bodyTextareaRef.current?.focus();
          bodyTextareaRef.current?.setSelectionRange(0, 0);
        } else {
          toInputRef.current?.focus();
        }
      });
    }
    wasOpenRef.current = open;
  }, [open, mode, accounts, initialAccountId, sourceDetail]);

  const totalAttachmentBytes = useMemo(
    () => attachments.reduce((sum, item) => sum + item.sizeBytes, 0),
    [attachments]
  );

  const handleSend = async () => {
    if (sending || readingFiles) return;
    setError(null);

    if (!accountId) {
      setError("请先选择一个发件邮箱账号。");
      return;
    }

    const parsedTo = parseRecipientInput(toInput);
    if (parsedTo.invalid.length > 0) {
      setError(`收件人邮箱格式无效：${parsedTo.invalid.join(", ")}`);
      return;
    }
    if (parsedTo.valid.length === 0) {
      setError("请填写至少一个有效的收件人邮箱地址。");
      return;
    }

    const parsedCc = parseRecipientInput(ccInput);
    if (parsedCc.invalid.length > 0) {
      setError(`抄送邮箱格式无效：${parsedCc.invalid.join(", ")}`);
      return;
    }

    const outgoingAttachments: OutgoingAttachment[] = attachments.map(
      (att) => ({
        filename: att.filename,
        mimeType: att.mimeType || null,
        contentBase64: att.contentBase64,
      })
    );

    setSending(true);
    try {
      await sendMail({
        accountId,
        to: parsedTo.valid,
        cc: parsedCc.valid.length > 0 ? parsedCc.valid : undefined,
        subject: subject.trim(),
        textBody,
        inReplyTo,
        references,
        attachments:
          outgoingAttachments.length > 0 ? outgoingAttachments : undefined,
      });
      onSent({
        accountId,
        to: parsedTo.valid,
        subject: subject.trim(),
      });
    } catch (err) {
      setError(`发送失败：${formatError(err)}`);
    } finally {
      setSending(false);
    }
  };

  useEffect(() => {
    if (!open) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        if (!sending) {
          onClose();
        }
        return;
      }
      if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
        e.preventDefault();
        e.stopPropagation();
        void handleSend();
      }
    };
    window.addEventListener("keydown", handleKeyDown, true);
    return () => window.removeEventListener("keydown", handleKeyDown, true);
  });

  if (!open) return null;

  const handleFilesSelected = async (
    e: React.ChangeEvent<HTMLInputElement>
  ) => {
    const fileList = e.target.files;
    if (!fileList || fileList.length === 0) return;

    const incoming = Array.from(fileList);
    e.target.value = "";
    setError(null);

    if (attachments.length + incoming.length > MAX_ATTACHMENTS) {
      setError(`单封邮件最多添加 ${MAX_ATTACHMENTS} 个附件。`);
      return;
    }

    const incomingBytes = incoming.reduce((sum, f) => sum + f.size, 0);
    if (totalAttachmentBytes + incomingBytes > MAX_TOTAL_ATTACHMENT_BYTES) {
      setError(
        `附件总大小不能超过 ${formatByteSize(MAX_TOTAL_ATTACHMENT_BYTES)}（当前已选 ${formatByteSize(totalAttachmentBytes)}，新增 ${formatByteSize(incomingBytes)}）。`
      );
      return;
    }

    setReadingFiles(true);
    try {
      const encoded = await Promise.all(
        incoming.map(async (file) => ({
          id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
          filename: file.name,
          mimeType: file.type || "application/octet-stream",
          sizeBytes: file.size,
          contentBase64: await readFileAsBase64(file),
        }))
      );
      setAttachments((prev) => [...prev, ...encoded]);
    } catch (err) {
      setError(formatError(err));
    } finally {
      setReadingFiles(false);
    }
  };

  const handleRemoveAttachment = (id: string) => {
    setAttachments((prev) => prev.filter((item) => item.id !== id));
  };

  const selectedAccount = accounts.find((a) => a.id === accountId) ?? null;

  return (
    <div
      className="fixed inset-0 z-40 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget && !sending) {
          onClose();
        }
      }}
    >
      <div className="flex max-h-[88vh] w-full max-w-[680px] flex-col overflow-hidden rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-elevated)] shadow-2xl">
        {/* Header */}
        <div className="flex shrink-0 items-center justify-between border-b border-[var(--border-hairline)] px-5 py-3.5">
          <div className="flex min-w-0 items-center gap-2">
            <h2 className="text-[15px] font-semibold text-[var(--text-primary)]">
              {MODE_TITLES[mode]}
            </h2>
            {selectedAccount && (
              <span className="truncate text-xs text-[var(--text-muted)]">
                · {selectedAccount.email}
              </span>
            )}
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={sending}
            aria-label="关闭写邮件窗口"
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg text-[var(--text-muted)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Form Body */}
        <form
          id="compose-mail-form"
          onSubmit={(e) => {
            e.preventDefault();
            void handleSend();
          }}
          className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto px-5 py-4"
        >
          {accounts.length === 0 ? (
            <div className="rounded-xl border border-amber-500/25 bg-amber-500/[0.08] px-4 py-3 text-xs text-amber-800 dark:text-amber-200">
              尚未添加任何邮箱账号，请先在侧边栏添加邮箱后再发信。
            </div>
          ) : (
            <>
              {/* Sender Account */}
              <div className="grid grid-cols-[68px_1fr] items-center gap-2.5">
                <label
                  htmlFor="compose-from"
                  className="text-xs font-medium text-[var(--text-secondary)]"
                >
                  发件邮箱
                </label>
                <select
                  id="compose-from"
                  value={accountId}
                  onChange={(e) => setAccountId(e.target.value)}
                  disabled={sending}
                  className="input-surface h-8.5 w-full rounded-lg px-2.5 text-xs"
                >
                  {accounts.map((acc) => (
                    <option key={acc.id} value={acc.id}>
                      {acc.label} ({acc.email})
                    </option>
                  ))}
                </select>
              </div>

              {/* To */}
              <div className="grid grid-cols-[68px_1fr] items-center gap-2.5">
                <label
                  htmlFor="compose-to"
                  className="text-xs font-medium text-[var(--text-secondary)]"
                >
                  收件人
                </label>
                <input
                  id="compose-to"
                  ref={toInputRef}
                  type="text"
                  value={toInput}
                  onChange={(e) => setToInput(e.target.value)}
                  disabled={sending}
                  placeholder="多个地址可用逗号、分号或空格分隔，如 alice@example.com"
                  className="input-surface h-8.5 w-full rounded-lg px-3 text-xs"
                />
              </div>

              {/* Cc */}
              <div className="grid grid-cols-[68px_1fr] items-center gap-2.5">
                <label
                  htmlFor="compose-cc"
                  className="text-xs font-medium text-[var(--text-secondary)]"
                >
                  抄送 (Cc)
                </label>
                <input
                  id="compose-cc"
                  type="text"
                  value={ccInput}
                  onChange={(e) => setCcInput(e.target.value)}
                  disabled={sending}
                  placeholder="可选，多个抄送地址用逗号或空格分隔"
                  className="input-surface h-8.5 w-full rounded-lg px-3 text-xs"
                />
              </div>

              {/* Subject */}
              <div className="grid grid-cols-[68px_1fr] items-center gap-2.5">
                <label
                  htmlFor="compose-subject"
                  className="text-xs font-medium text-[var(--text-secondary)]"
                >
                  主题
                </label>
                <input
                  id="compose-subject"
                  type="text"
                  value={subject}
                  onChange={(e) => setSubject(e.target.value)}
                  disabled={sending}
                  placeholder="输入邮件主题"
                  className="input-surface h-8.5 w-full rounded-lg px-3 text-xs"
                />
              </div>

              {/* Body */}
              <div className="flex min-h-[220px] flex-1 flex-col">
                <textarea
                  ref={bodyTextareaRef}
                  value={textBody}
                  onChange={(e) => setTextBody(e.target.value)}
                  disabled={sending}
                  placeholder="输入邮件正文..."
                  className="input-surface min-h-[220px] w-full flex-1 resize-y rounded-xl p-3.5 text-[13px] leading-relaxed"
                />
              </div>

              {/* Attachments */}
              <div className="space-y-2 rounded-xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)]/45 px-3.5 py-2.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <input
                      ref={fileInputRef}
                      type="file"
                      multiple
                      onChange={(e) => void handleFilesSelected(e)}
                      className="hidden"
                    />
                    <button
                      type="button"
                      onClick={() => fileInputRef.current?.click()}
                      disabled={
                        sending ||
                        readingFiles ||
                        attachments.length >= MAX_ATTACHMENTS
                      }
                      className="btn-surface inline-flex h-7 items-center gap-1.5 rounded-md px-2.5 text-[11.5px] font-medium disabled:cursor-not-allowed disabled:opacity-50"
                    >
                      {readingFiles ? (
                        <Loader2 className="h-3.5 w-3.5 animate-spin" />
                      ) : (
                        <Paperclip className="h-3.5 w-3.5" />
                      )}
                      <span>{readingFiles ? "读取中..." : "添加附件"}</span>
                    </button>
                    <span className="text-[11px] text-[var(--text-faint)]">
                      最多 {MAX_ATTACHMENTS} 个文件，总计不超过 25 MB
                    </span>
                  </div>

                  {attachments.length > 0 && (
                    <span className="font-mono text-[11px] tabular-nums text-[var(--text-muted)]">
                      {attachments.length}/{MAX_ATTACHMENTS} ·{" "}
                      {formatByteSize(totalAttachmentBytes)}
                    </span>
                  )}
                </div>

                {attachments.length > 0 && (
                  <div className="flex flex-wrap gap-1.5 pt-0.5">
                    {attachments.map((att) => (
                      <span
                        key={att.id}
                        className="inline-flex max-w-full items-center gap-1.5 rounded-lg border border-[var(--border-hairline)] bg-[var(--surface-elevated)] py-1 pr-1.5 pl-2.5 text-[11.5px] text-[var(--text-primary)]"
                      >
                        <Paperclip className="h-3 w-3 shrink-0 text-[var(--text-muted)]" />
                        <span
                          title={att.filename}
                          className="max-w-[200px] truncate font-medium"
                        >
                          {att.filename}
                        </span>
                        <span className="shrink-0 font-mono text-[10.5px] tabular-nums text-[var(--text-faint)]">
                          {formatByteSize(att.sizeBytes)}
                        </span>
                        <button
                          type="button"
                          onClick={() => handleRemoveAttachment(att.id)}
                          disabled={sending}
                          title={`移除 ${att.filename}`}
                          className="inline-flex h-4 w-4 shrink-0 items-center justify-center rounded text-[var(--text-faint)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-40"
                        >
                          <X className="h-3 w-3" />
                        </button>
                      </span>
                    ))}
                  </div>
                )}
              </div>
            </>
          )}

          {/* Inline Error */}
          {error && (
            <div className="flex items-start gap-2 rounded-xl border border-red-500/25 bg-red-500/[0.08] px-3.5 py-2.5 text-xs text-red-700 dark:text-red-300">
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              <span className="break-words">{error}</span>
            </div>
          )}
        </form>

        {/* Footer */}
        <div className="flex shrink-0 items-center justify-between gap-2 border-t border-[var(--border-hairline)] bg-[var(--surface-rail)]/65 px-5 py-3">
          <span className="inline-flex items-center gap-1.5 text-[11px] text-[var(--text-muted)]">
            <kbd className="rounded border border-[var(--border-hairline)] bg-[var(--surface-elevated)] px-1.5 py-0.5 font-mono text-[10px] text-[var(--text-secondary)]">
              Ctrl+Enter
            </kbd>
            <span>快捷发送</span>
          </span>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              disabled={sending}
              className="inline-flex h-8.5 items-center rounded-lg px-3 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] disabled:opacity-50"
            >
              取消
            </button>
            <button
              type="submit"
              form="compose-mail-form"
              disabled={sending || readingFiles || accounts.length === 0}
              className="btn-accent inline-flex h-8.5 items-center gap-1.5 rounded-lg px-4 text-xs font-medium disabled:opacity-50"
            >
              {sending ? (
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
              ) : (
                <Send className="h-3.5 w-3.5" />
              )}
              <span>{sending ? "发送中..." : "发送邮件"}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
