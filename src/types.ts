export type ProviderKind = "gmail" | "qq" | "163" | "126" | "outlook" | "custom";

export type ProviderGroupId = "gmail" | "qq" | "netease" | "outlook" | "custom";

export type FolderKind = "inbox" | "junk" | "sent" | "drafts" | "trash";

export type QuickViewMode = "folder" | "unread" | "starred";

export type MailCategory =
  | "otp"
  | "security"
  | "billing"
  | "order"
  | "promotion"
  | "general";

export type NotificationMode = "otpOnly" | "smartImportant" | "all";

export interface ActionLink {
  label: string;
  url: string;
  domain: string;
}

export interface FolderCounts {
  inbox: number;
  inboxUnread: number;
  junk: number;
  junkUnread: number;
  sent: number;
  drafts: number;
  trash: number;
  trashUnread: number;
  allUnread: number;
  starred: number;
}

export type AuthType = "password" | "oauth2";

export type ProxyProtocol = "http" | "socks5";

export type ThemeMode = "system" | "light" | "dark";

export type PushRelayMode = "disabled" | "webhook" | "ntfy" | "fcmRelay";

export interface ExportConfigInput {
  accountIds: string[] | null;
  includeProxy: boolean;
  includePushPairing: boolean;
  passphrase: string;
}

export interface ExportConfigOutput {
  sealedJson: string;
  qrChunks: string[];
}

export interface ImportReport {
  added: number;
  updated: number;
  skipped: number;
  proxyImported: boolean;
  pushPairingImported: boolean;
}

export interface AccountSummary {
  id: string;
  provider: ProviderKind;
  label: string;
  color: string;
  email: string;
  imapHost: string;
  imapPort: number;
  smtpHost?: string | null;
  smtpPort?: number | null;
  useTls: boolean;
  authType: AuthType;
  useProxy: boolean;
  enabled: boolean;
  hasSecret: boolean;
  oauthConnected: boolean;
  oauthClientId: string | null;
  lastSyncAt: number | null;
  lastError: string | null;
  messageCount: number;
  unreadCount: number;
  otpCount: number;
  vaultEntryCount: number;
  createdAt: number;
  notifyEnabled: boolean;
}

export interface CreateAccountInput {
  provider: ProviderKind;
  label: string;
  color: string;
  email: string;
  imapHost?: string | null;
  imapPort?: number | null;
  smtpHost?: string | null;
  smtpPort?: number | null;
  useTls?: boolean | null;
  authType: AuthType;
  password?: string | null;
  oauthSessionId?: string | null;
  oauthClientId?: string | null;
  useProxy: boolean;
  notifyEnabled?: boolean;
}

export interface UpdateAccountInput {
  id: string;
  label?: string | null;
  color?: string | null;
  imapHost?: string | null;
  imapPort?: number | null;
  smtpHost?: string | null;
  smtpPort?: number | null;
  useTls?: boolean | null;
  password?: string | null;
  oauthSessionId?: string | null;
  oauthClientId?: string | null;
  useProxy?: boolean | null;
  enabled?: boolean | null;
  notifyEnabled?: boolean | null;
}

export interface TestConnectionInput {
  provider: ProviderKind;
  email: string;
  imapHost?: string | null;
  imapPort?: number | null;
  useTls?: boolean | null;
  authType: AuthType;
  password?: string | null;
  oauthSessionId?: string | null;
  existingAccountId?: string | null;
  useProxy: boolean;
}

export interface TestConnectionResult {
  ok: boolean;
  message: string;
  inboxTotal: number | null;
  latencyMs: number;
}

export interface AppSettingsView {
  proxyEnabled: boolean;
  proxyProtocol: ProxyProtocol;
  proxyHost: string;
  proxyPort: number;
  proxyUsername: string | null;
  proxyHasPassword: boolean;
  pollIntervalSec: number;
  maxMessagesPerAccount: number;
  theme: ThemeMode;
  accentColor: string;
  notifyOnOtp: boolean;
  notifyOnNewMail: boolean;
  notificationMode: NotificationMode;
  vipSenders: string[];
  mutedSenders: string[];
  autoCopyOtp: boolean;
  autoLoadRemoteImages: boolean;
  closeToTray: boolean;
  launchOnStartup: boolean;
  startMinimized: boolean;
  outlookDefaultClientId: string | null;
  pushRelayEnabled: boolean;
  pushRelayMode: PushRelayMode;
  pushRelayUrl: string | null;
  pushRelayHasToken: boolean;
  pushDeviceToken: string | null;
  pushE2eeEnabled: boolean;
  pushE2eeHasKey: boolean;
  aliasDomains: string[];
}

export interface UpdateSettingsInput {
  proxyEnabled?: boolean | null;
  proxyProtocol?: ProxyProtocol | null;
  proxyHost?: string | null;
  proxyPort?: number | null;
  proxyUsername?: string | null;
  /** Set to "" to clear password, non-empty string to update, null/undefined to keep existing */
  proxyPassword?: string | null;
  pollIntervalSec?: number | null;
  maxMessagesPerAccount?: number | null;
  theme?: ThemeMode | null;
  accentColor?: string | null;
  notifyOnOtp?: boolean | null;
  notifyOnNewMail?: boolean | null;
  notificationMode?: NotificationMode | null;
  vipSenders?: string[] | null;
  mutedSenders?: string[] | null;
  autoCopyOtp?: boolean | null;
  autoLoadRemoteImages?: boolean | null;
  closeToTray?: boolean | null;
  launchOnStartup?: boolean | null;
  startMinimized?: boolean | null;
  outlookDefaultClientId?: string | null;
  pushRelayEnabled?: boolean | null;
  pushRelayMode?: PushRelayMode | null;
  pushRelayUrl?: string | null;
  /** Set to "" to clear token, non-empty string to update, null/undefined to keep existing */
  pushRelayToken?: string | null;
  pushDeviceToken?: string | null;
  pushE2eeEnabled?: boolean | null;
  pushE2eeKeyB64?: string | null;
  aliasDomains?: string[] | null;
}

export interface MessageSummary {
  id: string;
  accountId: string;
  accountLabel: string;
  accountColor: string;
  accountEmail: string;
  provider: ProviderKind;
  folder: FolderKind;
  category: MailCategory;
  hasActionLink: boolean;
  uid: number;
  subject: string;
  fromName: string;
  fromEmail: string;
  toRaw: string;
  dateTs: number;
  snippet: string;
  otpCode: string | null;
  otpConfidence: number;
  isReadLocal: boolean;
  isStarred: boolean;
  hasHtml: boolean;
  fetchedAt: number;
}

export type VaultEntryKind = "credential" | "note";

export interface AccountVaultEntry {
  id: string;
  accountId: string;
  accountLabel: string;
  accountColor: string;
  accountEmail: string;
  entryKind: VaultEntryKind;
  title: string;
  username: string | null;
  password: string | null;
  url: string | null;
  note: string;
  createdAt: number;
  updatedAt: number;
}

export interface CreateVaultEntryInput {
  accountId: string;
  entryKind: VaultEntryKind;
  title: string;
  username?: string | null;
  password?: string | null;
  url?: string | null;
  note?: string;
}

export interface UpdateVaultEntryInput {
  id: string;
  entryKind?: VaultEntryKind | null;
  title?: string | null;
  username?: string | null;
  password?: string | null;
  url?: string | null;
  note?: string | null;
}

export type AttachmentFileKind =
  | "image"
  | "video"
  | "document"
  | "audio"
  | "archive"
  | "other";

export interface AttachmentSummary {
  id: string;
  messageId: string | null;
  accountId: string;
  accountLabel: string;
  accountColor: string;
  accountEmail: string;
  messageSubject: string | null;
  partIndex: number;
  filename: string;
  mimeType: string;
  fileKind: AttachmentFileKind;
  sizeBytes: number;
  localPath: string | null;
  downloadedAt: number | null;
  createdAt: number;
}

export interface AttachmentFilter {
  accountId?: string | null;
  fileKind?: AttachmentFileKind | null;
  downloadedOnly?: boolean | null;
  search?: string | null;
  limit?: number | null;
  offset?: number | null;
}

export interface AttachmentCacheStats {
  totalCount: number;
  downloadedCount: number;
  downloadedBytes: number;
}

export interface OutgoingAttachment {
  filename: string;
  mimeType?: string | null;
  filePath?: string | null;
  contentBase64?: string | null;
}

export interface SendMailInput {
  accountId: string;
  to: string[];
  cc?: string[];
  subject: string;
  textBody: string;
  inReplyTo?: string | null;
  references?: string | null;
  attachments?: OutgoingAttachment[];
}

export interface SendMailResult {
  messageId: string;
  sentAt: number;
}

export type DeleteMode = "movedToTrash" | "deletedPermanently";

export interface DeleteMessageResult {
  messageId: string;
  mode: DeleteMode;
}

export interface RestoreMessageResult {
  messageId: string;
  restoredFolder: FolderKind;
}

export interface EmptyTrashResult {
  deletedCount: number;
  affectedAccounts: number;
  failedAccounts: string[];
}

export interface MessageDetail {
  summary: MessageSummary;
  toRaw: string;
  messageId: string | null;
  textBody: string | null;
  sanitizedHtml: string | null;
  hasRemoteImages: boolean;
  remoteImagesLoaded: boolean;
  actionLinks: ActionLink[];
  attachments: AttachmentSummary[];
  darkReaderApplied: boolean;
}

export interface MessageFilter {
  accountId?: string | null;
  providers?: ProviderKind[] | null;
  folder?: FolderKind | null;
  category?: MailCategory | null;
  search?: string | null;
  otpOnly?: boolean | null;
  unreadOnly?: boolean | null;
  starredOnly?: boolean | null;
  limit?: number | null;
  offset?: number | null;
}

export interface OAuthStartResult {
  sessionId: string;
  emailHint: string | null;
  expiresAt: number;
}

export type SyncStateKind = "syncing" | "idle" | "error";

export interface SyncStatusEvent {
  accountId: string;
  state: SyncStateKind;
  error: string | null;
  syncedAt: number | null;
  newCount: number;
}

export interface MailUpdatedEvent {
  accountId: string;
  newCount: number;
}

export interface NewOtpEvent {
  localMessageId?: string;
  messageId: string;
  accountId: string;
  accountLabel: string;
  accountColor: string;
  fromName: string;
  subject: string;
  otpCode: string;
  dateTs: number;
  autoCopied: boolean;
}

export interface NewMailEvent {
  localMessageId: string;
  messageId: string | null;
  uidValidity: number;
  uid: number;
  accountId: string;
  accountLabel: string;
  accountColor: string;
  fromName: string;
  fromEmail: string;
  subject: string;
  snippet: string;
  dateTs: number;
  category: MailCategory;
}

export type WorkspaceMode = "mail" | "vault" | "files";

export type ViewScope =
  | { kind: "all" }
  | { kind: "provider"; groupId: ProviderGroupId; providers: ProviderKind[] }
  | { kind: "account"; accountId: string };

export type SettingsSection =
  | "proxy"
  | "sync"
  | "push"
  | "transfer"
  | "appearance";

export type PopupItem =
  | {
      kind: "otp";
      id: string;
      otp: NewOtpEvent;
      createdAtMs: number;
    }
  | {
      kind: "mail";
      id: string;
      mail: NewMailEvent;
      createdAtMs: number;
    };

export type ToastItem = {
  id: string;
  kind: "success" | "info" | "error";
  title: string;
  description?: string;
};

export type VaultBackend =
  | "windows_dpapi"
  | "linux_secret_service"
  | "linux_key_file";

export interface PlatformInfo {
  os: "windows" | "linux" | "macos" | string;
  vaultBackend: VaultBackend;
  autostartSupported: boolean;
  trayAvailable: boolean;
}

export const DEFAULT_PLATFORM_INFO: PlatformInfo = {
  os: "windows",
  vaultBackend: "windows_dpapi",
  autostartSupported: true,
  trayAvailable: true,
};

export function formatVaultBackendLabel(backend: VaultBackend): string {
  switch (backend) {
    case "windows_dpapi":
      return "Windows DPAPI";
    case "linux_secret_service":
      return "Linux 系统密钥环 (Secret Service)";
    case "linux_key_file":
      return "本机 0600 密钥文件";
  }
}

export const DEFAULT_SETTINGS: AppSettingsView = {
  proxyEnabled: false,
  proxyProtocol: "http",
  proxyHost: "127.0.0.1",
  proxyPort: 7890,
  proxyUsername: null,
  proxyHasPassword: false,
  pollIntervalSec: 30,
  maxMessagesPerAccount: 30,
  theme: "system",
  accentColor: "graphite",
  notifyOnOtp: true,
  notifyOnNewMail: true,
  notificationMode: "smartImportant",
  vipSenders: [],
  mutedSenders: [],
  autoCopyOtp: false,
  autoLoadRemoteImages: true,
  closeToTray: true,
  launchOnStartup: false,
  startMinimized: true,
  outlookDefaultClientId: null,
  pushRelayEnabled: false,
  pushRelayMode: "disabled",
  pushRelayUrl: null,
  pushRelayHasToken: false,
  pushDeviceToken: null,
  pushE2eeEnabled: true,
  pushE2eeHasKey: false,
  aliasDomains: [],
};
