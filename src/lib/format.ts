import type { ProviderKind } from "../types";

export const ACCOUNT_COLORS = [
  "#3B82F6",
  "#10B981",
  "#8B5CF6",
  "#F59E0B",
  "#EF4444",
  "#EC4899",
  "#06B6D4",
  "#6366F1",
] as const;

export interface ProviderPresetMeta {
  id: ProviderKind;
  name: string;
  shortName: string;
  host: string;
  port: number;
  useTls: boolean;
  defaultColor: string;
  preferProxy: boolean;
}

export const PROVIDER_META: Record<ProviderKind, ProviderPresetMeta> = {
  gmail: {
    id: "gmail",
    name: "Gmail",
    shortName: "Gmail",
    host: "imap.gmail.com",
    port: 993,
    useTls: true,
    defaultColor: "#EF4444",
    preferProxy: true,
  },
  qq: {
    id: "qq",
    name: "QQ 邮箱",
    shortName: "QQ",
    host: "imap.qq.com",
    port: 993,
    useTls: true,
    defaultColor: "#3B82F6",
    preferProxy: false,
  },
  "163": {
    id: "163",
    name: "163 邮箱",
    shortName: "163",
    host: "imap.163.com",
    port: 993,
    useTls: true,
    defaultColor: "#10B981",
    preferProxy: false,
  },
  "126": {
    id: "126",
    name: "126 邮箱",
    shortName: "126",
    host: "imap.126.com",
    port: 993,
    useTls: true,
    defaultColor: "#06B6D4",
    preferProxy: false,
  },
  outlook: {
    id: "outlook",
    name: "Outlook / Hotmail",
    shortName: "Outlook",
    host: "outlook.office365.com",
    port: 993,
    useTls: true,
    defaultColor: "#6366F1",
    preferProxy: true,
  },
  custom: {
    id: "custom",
    name: "自定义 IMAP",
    shortName: "IMAP",
    host: "",
    port: 993,
    useTls: true,
    defaultColor: "#8B5CF6",
    preferProxy: false,
  },
};

function pad2(value: number): string {
  return value < 10 ? `0${value}` : String(value);
}

/**
 * Formats a Unix timestamp in seconds into concise Chinese relative time.
 */
export function formatRelativeTime(tsSec: number): string {
  if (!Number.isFinite(tsSec) || tsSec <= 0) {
    return "";
  }
  const date = new Date(tsSec * 1000);
  const now = new Date();
  const diffSec = Math.floor((now.getTime() - date.getTime()) / 1000);

  if (diffSec < 60 && diffSec >= -60) {
    return "刚刚";
  }
  if (diffSec > 0 && diffSec < 3600) {
    return `${Math.floor(diffSec / 60)}分钟前`;
  }

  const startOfToday = new Date(
    now.getFullYear(),
    now.getMonth(),
    now.getDate()
  ).getTime();
  const startOfYesterday = startOfToday - 86_400_000;
  const dateMs = date.getTime();
  const hhmm = `${pad2(date.getHours())}:${pad2(date.getMinutes())}`;

  if (dateMs >= startOfToday) {
    return `今天 ${hhmm}`;
  }
  if (dateMs >= startOfYesterday) {
    return "昨天";
  }
  if (date.getFullYear() === now.getFullYear()) {
    return `${pad2(date.getMonth() + 1)}/${pad2(date.getDate())}`;
  }
  return `${date.getFullYear()}/${pad2(date.getMonth() + 1)}/${pad2(date.getDate())}`;
}

/**
 * Formats a Unix timestamp in seconds into full local date-time string.
 */
export function formatFullDateTime(tsSec: number): string {
  if (!Number.isFinite(tsSec) || tsSec <= 0) {
    return "未知时间";
  }
  const date = new Date(tsSec * 1000);
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`;
}

/**
 * Formats pure 6-digit numeric OTP codes as "482 910" for visual scanability.
 * Always copy the raw `code` string to clipboard, not the display string.
 */
export function formatOtpDisplay(code: string): string {
  const trimmed = code.trim();
  if (/^\d{6}$/.test(trimmed)) {
    return `${trimmed.slice(0, 3)} ${trimmed.slice(3)}`;
  }
  return trimmed;
}
