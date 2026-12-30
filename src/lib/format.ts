import type {
  FolderCounts,
  FolderKind,
  ProviderGroupId,
  ProviderKind,
} from "../types";

export interface ProviderGroupMeta {
  id: ProviderGroupId;
  label: string;
  providers: ProviderKind[];
  defaultPreset: ProviderKind;
  glyph: string;
  glyphClass: string;
}

export const PROVIDER_GROUPS: ProviderGroupMeta[] = [
  {
    id: "gmail",
    label: "Gmail",
    providers: ["gmail"],
    defaultPreset: "gmail",
    glyph: "G",
    glyphClass:
      "bg-red-500/12 text-red-600 dark:bg-red-500/20 dark:text-red-400",
  },
  {
    id: "qq",
    label: "QQ 邮箱",
    providers: ["qq"],
    defaultPreset: "qq",
    glyph: "Q",
    glyphClass:
      "bg-blue-500/12 text-blue-600 dark:bg-blue-500/20 dark:text-blue-400",
  },
  {
    id: "netease",
    label: "网易邮箱",
    providers: ["163", "126"],
    defaultPreset: "163",
    glyph: "163",
    glyphClass:
      "bg-emerald-500/12 text-emerald-700 dark:bg-emerald-500/20 dark:text-emerald-400",
  },
  {
    id: "outlook",
    label: "Outlook",
    providers: ["outlook"],
    defaultPreset: "outlook",
    glyph: "O",
    glyphClass:
      "bg-indigo-500/12 text-indigo-600 dark:bg-indigo-500/20 dark:text-indigo-400",
  },
  {
    id: "custom",
    label: "自定义 IMAP",
    providers: ["custom"],
    defaultPreset: "custom",
    glyph: "IMAP",
    glyphClass:
      "bg-violet-500/12 text-violet-600 dark:bg-violet-500/20 dark:text-violet-400",
  },
];

export function getProviderGroupMeta(
  groupId: ProviderGroupId
): ProviderGroupMeta {
  return (
    PROVIDER_GROUPS.find((g) => g.id === groupId) ?? PROVIDER_GROUPS[4]
  );
}

export interface FolderMeta {
  label: string;
  shortLabel: string;
}

export const FOLDER_META: Record<FolderKind, FolderMeta> = {
  inbox: { label: "收件箱", shortLabel: "收件箱" },
  junk: { label: "垃圾邮件", shortLabel: "垃圾邮件" },
  sent: { label: "已发送", shortLabel: "已发送" },
  drafts: { label: "草稿箱", shortLabel: "草稿箱" },
  trash: { label: "已删除邮件", shortLabel: "已删除" },
};

export const FOLDER_LABELS: Record<FolderKind, string> = {
  inbox: FOLDER_META.inbox.label,
  junk: FOLDER_META.junk.label,
  sent: FOLDER_META.sent.label,
  drafts: FOLDER_META.drafts.label,
  trash: FOLDER_META.trash.label,
};

export const DEFAULT_FOLDER_COUNTS: FolderCounts = {
  inbox: 0,
  inboxUnread: 0,
  junk: 0,
  junkUnread: 0,
  sent: 0,
  drafts: 0,
  trash: 0,
  trashUnread: 0,
  allUnread: 0,
  starred: 0,
};

export const OTP_FRESH_WINDOW_SEC = 15 * 60;

export function isOtpFresh(dateTs: number, nowMs: number = Date.now()): boolean {
  if (!Number.isFinite(dateTs) || dateTs <= 0) {
    return false;
  }
  return nowMs / 1000 - dateTs <= OTP_FRESH_WINDOW_SEC;
}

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
