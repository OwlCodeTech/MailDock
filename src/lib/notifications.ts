import type { NotificationMode } from "../types";

export const MAX_NOTIFICATION_SENDER_RULES = 200;

export interface NotificationModeOption {
  id: NotificationMode;
  label: string;
  badge?: string;
  description: string;
}

export const NOTIFICATION_MODE_OPTIONS: readonly NotificationModeOption[] = [
  {
    id: "otpOnly",
    label: "仅验证码",
    description: "只弹验证码与 VIP 重要发件人，其余静默入箱。",
  },
  {
    id: "smartImportant",
    label: "智能重要",
    badge: "默认",
    description:
      "验证码、安全、账单、订单与真人直发邮件弹窗；广告/推广与垃圾箱非验证码邮件自动静默。",
  },
  {
    id: "all",
    label: "全部新邮件",
    description:
      "除已静音发件人与垃圾箱非验证码外，所有收件箱新邮件均弹窗。",
  },
] as const;

const DNS_LABEL_RE = /^[a-z0-9-]+$/;
const ALPHA_TLD_RE = /^[a-z]{2,}$/;
const EMAIL_LOCAL_RE = /^[a-z0-9!#$%&'*+\-/=?^_`{|}~.]+$/;

function isValidDnsDomain(domain: string): boolean {
  if (domain.length < 3 || domain.length > 253 || !domain.includes(".")) {
    return false;
  }
  const labels = domain.split(".");
  if (labels.length < 2) {
    return false;
  }
  for (const label of labels) {
    if (
      label.length < 1 ||
      label.length > 63 ||
      label.startsWith("-") ||
      label.endsWith("-") ||
      !DNS_LABEL_RE.test(label)
    ) {
      return false;
    }
  }
  const tld = labels[labels.length - 1];
  const isAlphaTld = ALPHA_TLD_RE.test(tld);
  const isPunycodeTld = tld.startsWith("xn--") && tld.length > 4;
  return isAlphaTld || isPunycodeTld;
}

function isValidRuleEmail(email: string): boolean {
  const atIdx = email.indexOf("@");
  if (atIdx <= 0) {
    return false;
  }
  const local = email.slice(0, atIdx);
  const host = email.slice(atIdx + 1);
  if (
    !local ||
    local.length > 64 ||
    email.length > 254 ||
    host.includes("@") ||
    !isValidDnsDomain(host)
  ) {
    return false;
  }
  if (local.startsWith(".") || local.endsWith(".") || local.includes("..")) {
    return false;
  }
  return EMAIL_LOCAL_RE.test(local);
}

/**
 * Normalizes a raw `From` email string into a lowercase `local@host` address.
 * Mirrors Rust `maildock_core::models::normalize_sender_email`.
 */
export function normalizeSenderEmail(fromEmail: string): string | null {
  const trimmed = fromEmail.trim();
  if (!trimmed) {
    return null;
  }
  const lt = trimmed.lastIndexOf("<");
  const gt = trimmed.lastIndexOf(">");
  const candidate =
    lt !== -1 && gt !== -1 && lt < gt
      ? trimmed.slice(lt + 1, gt).trim()
      : trimmed.replace(/^["'<>]+|["'<>]+$/g, "").trim();

  const atIdx = candidate.indexOf("@");
  if (atIdx <= 0) {
    return null;
  }
  const local = candidate.slice(0, atIdx);
  const host = candidate.slice(atIdx + 1);
  if (!local || !host || host.includes("@") || /\s/.test(candidate)) {
    return null;
  }
  return candidate.toLowerCase();
}

/**
 * Normalizes a user-entered VIP / mute sender rule (trim, lowercase).
 * Accepts exact email `user@domain.tld` or domain `@domain.tld`, and normalizes
 * bare valid domains `domain.tld` to `@domain.tld`. Returns `""` when empty or invalid.
 * Mirrors Rust `maildock_core::models::normalize_sender_rules`.
 */
export function normalizeSenderRuleInput(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "";
  }
  const lower = trimmed.toLowerCase();
  if (lower.startsWith("@")) {
    const domain = lower.slice(1);
    return isValidDnsDomain(domain) ? `@${domain}` : "";
  }
  if (lower.includes("@")) {
    return isValidRuleEmail(lower) ? lower : "";
  }
  if (isValidDnsDomain(lower)) {
    return `@${lower}`;
  }
  return "";
}

/**
 * Checks whether `fromEmail` matches any exact-email or `@domain` entry in `rules`.
 * Domain matching respects DNS label boundaries (`host === domain || host.endsWith("." + domain)`),
 * preventing suffix spoofing like `evil-bank.com` matching `@bank.com`.
 */
export function senderMatchesRuleList(
  fromEmail: string,
  rules: readonly string[]
): { exact: boolean; domain: boolean } {
  const sender = normalizeSenderEmail(fromEmail);
  if (!sender) {
    return { exact: false, domain: false };
  }
  const atIdx = sender.indexOf("@");
  const host = atIdx > 0 ? sender.slice(atIdx + 1) : "";

  let exact = false;
  let domain = false;

  for (const rawRule of rules) {
    const rule = rawRule.trim();
    if (!rule) continue;

    if (!rule.startsWith("@") && rule.includes("@")) {
      if (rule.toLowerCase() === sender) {
        exact = true;
      }
      continue;
    }

    const ruleDomain = (rule.startsWith("@") ? rule.slice(1) : rule)
      .trim()
      .toLowerCase();
    if (!ruleDomain || !host) continue;

    if (host === ruleDomain || host.endsWith(`.${ruleDomain}`)) {
      domain = true;
    }
  }

  return { exact, domain };
}

/**
 * Evaluates effective notification override state for a sender.
 * Exact email rules take precedence over domain rules; within the same specificity,
 * mute beats VIP. Mirrors Rust `maildock_core::models::evaluate_sender_override`.
 */
export function getSenderNotificationState(
  fromEmail: string,
  vipSenders: readonly string[],
  mutedSenders: readonly string[]
): "vip" | "muted" | "default" {
  const mutedMatch = senderMatchesRuleList(fromEmail, mutedSenders);
  const vipMatch = senderMatchesRuleList(fromEmail, vipSenders);

  if (mutedMatch.exact) return "muted";
  if (vipMatch.exact) return "vip";
  if (mutedMatch.domain) return "muted";
  if (vipMatch.domain) return "vip";
  return "default";
}

export interface SenderRuleToggleResult {
  vipSenders: string[];
  mutedSenders: string[];
  active: boolean;
  normalizedEmail: string;
}

/**
 * Toggles an exact sender address in `vipSenders`.
 * Enabling VIP removes the exact address from `mutedSenders` to keep lists clean.
 */
export function toggleVipSenderLists(
  fromEmail: string,
  vipSenders: readonly string[],
  mutedSenders: readonly string[]
): SenderRuleToggleResult {
  const normalizedEmail = normalizeSenderEmail(fromEmail);
  if (!normalizedEmail) {
    return {
      vipSenders: [...vipSenders],
      mutedSenders: [...mutedSenders],
      active: false,
      normalizedEmail: "",
    };
  }

  const alreadyExactVip = vipSenders.some(
    (rule) => rule.trim().toLowerCase() === normalizedEmail
  );

  if (alreadyExactVip) {
    return {
      vipSenders: vipSenders.filter(
        (rule) => rule.trim().toLowerCase() !== normalizedEmail
      ),
      mutedSenders: [...mutedSenders],
      active: false,
      normalizedEmail,
    };
  }

  return {
    vipSenders: [...vipSenders, normalizedEmail],
    mutedSenders: mutedSenders.filter(
      (rule) => rule.trim().toLowerCase() !== normalizedEmail
    ),
    active: true,
    normalizedEmail,
  };
}

/**
 * Toggles an exact sender address in `mutedSenders`.
 * Enabling mute removes the exact address from `vipSenders` to keep lists clean.
 */
export function toggleMutedSenderLists(
  fromEmail: string,
  vipSenders: readonly string[],
  mutedSenders: readonly string[]
): SenderRuleToggleResult {
  const normalizedEmail = normalizeSenderEmail(fromEmail);
  if (!normalizedEmail) {
    return {
      vipSenders: [...vipSenders],
      mutedSenders: [...mutedSenders],
      active: false,
      normalizedEmail: "",
    };
  }

  const alreadyExactMuted = mutedSenders.some(
    (rule) => rule.trim().toLowerCase() === normalizedEmail
  );

  if (alreadyExactMuted) {
    return {
      vipSenders: [...vipSenders],
      mutedSenders: mutedSenders.filter(
        (rule) => rule.trim().toLowerCase() !== normalizedEmail
      ),
      active: false,
      normalizedEmail,
    };
  }

  return {
    vipSenders: vipSenders.filter(
      (rule) => rule.trim().toLowerCase() !== normalizedEmail
    ),
    mutedSenders: [...mutedSenders, normalizedEmail],
    active: true,
    normalizedEmail,
  };
}
