import { invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import {
  DEFAULT_PLATFORM_INFO,
  type AccountSummary,
  type AccountVaultEntry,
  type AppSettingsView,
  type AttachmentCacheStats,
  type AttachmentFilter,
  type AttachmentSummary,
  type CreateAccountInput,
  type CreateVaultEntryInput,
  type DeleteMessageResult,
  type EmptyTrashResult,
  type ExportConfigInput,
  type ExportConfigOutput,
  type FolderCounts,
  type FolderKind,
  type ImportReport,
  type MailUpdatedEvent,
  type MessageDetail,
  type MessageFilter,
  type MessageSummary,
  type NewMailEvent,
  type NewOtpEvent,
  type OAuthStartResult,
  type PlatformInfo,
  type PopupItem,
  type ProviderKind,
  type RestoreMessageResult,
  type SendMailInput,
  type SendMailResult,
  type SyncStatusEvent,
  type TestConnectionInput,
  type TestConnectionResult,
  type UpdateAccountInput,
  type UpdateSettingsInput,
  type UpdateVaultEntryInput,
} from "../types";

export function isTauriRuntime(): boolean {
  return (
    typeof window !== "undefined" &&
    ("__TAURI_INTERNALS__" in window || "__TAURI__" in window)
  );
}

export function formatError(err: unknown): string {
  if (typeof err === "string") {
    return err;
  }
  if (err instanceof Error) {
    return err.message;
  }
  if (err && typeof err === "object" && "message" in err) {
    const maybeMsg = (err as { message?: unknown }).message;
    if (typeof maybeMsg === "string") {
      return maybeMsg;
    }
  }
  try {
    return JSON.stringify(err);
  } catch {
    return String(err);
  }
}

export async function getPlatformInfo(): Promise<PlatformInfo> {
  if (!isTauriRuntime()) {
    return DEFAULT_PLATFORM_INFO;
  }
  return invoke<PlatformInfo>("get_platform_info");
}

export async function listAccounts(): Promise<AccountSummary[]> {
  return invoke<AccountSummary[]>("list_accounts");
}

export async function createAccount(
  input: CreateAccountInput
): Promise<AccountSummary> {
  return invoke<AccountSummary>("create_account", { input });
}

export async function updateAccount(
  input: UpdateAccountInput
): Promise<AccountSummary> {
  return invoke<AccountSummary>("update_account", { input });
}

export async function deleteAccount(accountId: string): Promise<void> {
  return invoke<void>("delete_account", { accountId });
}

export async function testConnection(
  input: TestConnectionInput
): Promise<TestConnectionResult> {
  return invoke<TestConnectionResult>("test_connection", { input });
}

export async function startOutlookOAuth(
  clientId: string,
  tenant: string | null,
  useProxy: boolean
): Promise<OAuthStartResult> {
  return invoke<OAuthStartResult>("start_outlook_oauth", {
    clientId,
    tenant,
    useProxy,
  });
}

export async function listMessages(
  filter: MessageFilter
): Promise<MessageSummary[]> {
  return invoke<MessageSummary[]>("list_messages", { filter });
}

export async function getMessageDetail(
  messageId: string,
  loadRemoteImages: boolean,
  darkMode?: boolean
): Promise<MessageDetail> {
  return invoke<MessageDetail>("get_message_detail", {
    messageId,
    loadRemoteImages,
    darkMode: darkMode ?? false,
  });
}

export async function markMessageRead(
  messageId: string,
  isRead: boolean
): Promise<void> {
  return invoke<void>("mark_message_read", { messageId, isRead });
}

export async function markMessageStarred(
  messageId: string,
  isStarred: boolean
): Promise<void> {
  return invoke<void>("mark_message_starred", { messageId, isStarred });
}

export async function sendMail(input: SendMailInput): Promise<SendMailResult> {
  return invoke<SendMailResult>("send_mail", { input });
}

export async function deleteMessage(
  messageId: string
): Promise<DeleteMessageResult> {
  return invoke<DeleteMessageResult>("delete_message", { messageId });
}

export async function restoreMessage(
  messageId: string
): Promise<RestoreMessageResult> {
  return invoke<RestoreMessageResult>("restore_message", { messageId });
}

export async function emptyTrash(
  accountId?: string | null,
  providers?: ProviderKind[] | null
): Promise<EmptyTrashResult> {
  return invoke<EmptyTrashResult>("empty_trash", {
    accountId: accountId ?? null,
    providers: providers ?? null,
  });
}

export async function markAllRead(
  accountId: string | null,
  providers?: ProviderKind[] | null,
  folder?: FolderKind | null
): Promise<void> {
  return invoke<void>("mark_all_read", {
    accountId,
    providers: providers ?? null,
    folder: folder ?? null,
  });
}

export async function syncAccountNow(
  accountId: string
): Promise<SyncStatusEvent> {
  return invoke<SyncStatusEvent>("sync_account_now", { accountId });
}

export async function syncAllNow(): Promise<SyncStatusEvent[]> {
  return invoke<SyncStatusEvent[]>("sync_all_now");
}

export async function syncFolderNow(
  folder: FolderKind,
  accountId?: string | null,
  providers?: ProviderKind[] | null
): Promise<SyncStatusEvent[]> {
  return invoke<SyncStatusEvent[]>("sync_folder_now", {
    folder,
    accountId: accountId ?? null,
    providers: providers ?? null,
  });
}

export async function syncProviderGroupNow(
  providers: ProviderKind[],
  folder?: FolderKind | null
): Promise<SyncStatusEvent[]> {
  return invoke<SyncStatusEvent[]>("sync_provider_group_now", {
    providers,
    folder: folder ?? null,
  });
}

export async function getFolderCounts(
  accountId?: string | null,
  providers?: ProviderKind[] | null
): Promise<FolderCounts> {
  return invoke<FolderCounts>("get_folder_counts", {
    accountId: accountId ?? null,
    providers: providers ?? null,
  });
}

export async function openExternalUrl(url: string): Promise<void> {
  return invoke<void>("open_external_url", { url });
}

export async function getSettings(): Promise<AppSettingsView> {
  return invoke<AppSettingsView>("get_settings");
}

export async function updateSettings(
  input: UpdateSettingsInput
): Promise<AppSettingsView> {
  return invoke<AppSettingsView>("update_settings", { input });
}

export async function exportEncryptedConfig(
  input: ExportConfigInput
): Promise<ExportConfigOutput> {
  return invoke<ExportConfigOutput>("export_encrypted_config", { input });
}

export async function importEncryptedConfig(
  sealedJson: string,
  passphrase: string,
  updateExisting: boolean
): Promise<ImportReport> {
  return invoke<ImportReport>("import_encrypted_config", {
    sealedJson,
    passphrase,
    updateExisting,
  });
}

export async function getOrCreatePushE2eeKey(): Promise<string> {
  return invoke<string>("get_or_create_push_e2ee_key");
}

export async function regeneratePushE2eeKey(): Promise<string> {
  return invoke<string>("regenerate_push_e2ee_key");
}

export async function testPushRelay(): Promise<void> {
  return invoke<void>("test_push_relay");
}

export async function listVaultEntries(
  accountId?: string | null,
  search?: string | null
): Promise<AccountVaultEntry[]> {
  return invoke<AccountVaultEntry[]>("list_vault_entries", {
    accountId: accountId ?? null,
    search: search ?? null,
  });
}

export async function createVaultEntry(
  input: CreateVaultEntryInput
): Promise<AccountVaultEntry> {
  return invoke<AccountVaultEntry>("create_vault_entry", { input });
}

export async function updateVaultEntry(
  input: UpdateVaultEntryInput
): Promise<AccountVaultEntry> {
  return invoke<AccountVaultEntry>("update_vault_entry", { input });
}

export async function deleteVaultEntry(entryId: string): Promise<void> {
  return invoke<void>("delete_vault_entry", { entryId });
}

export async function listAttachments(
  filter: AttachmentFilter
): Promise<AttachmentSummary[]> {
  return invoke<AttachmentSummary[]>("list_attachments", { filter });
}

export async function getAttachmentCacheStats(
  accountId?: string | null
): Promise<AttachmentCacheStats> {
  return invoke<AttachmentCacheStats>("get_attachment_cache_stats", {
    accountId: accountId ?? null,
  });
}

export async function downloadAttachment(
  attachmentId: string
): Promise<AttachmentSummary> {
  return invoke<AttachmentSummary>("download_attachment", { attachmentId });
}

export async function deleteLocalAttachmentFile(
  attachmentId: string
): Promise<number> {
  return invoke<number>("delete_local_attachment_file", { attachmentId });
}

export async function clearLocalAttachmentCache(
  accountId?: string | null
): Promise<number> {
  return invoke<number>("clear_local_attachment_cache", {
    accountId: accountId ?? null,
  });
}

export async function openLocalAttachment(attachmentId: string): Promise<void> {
  return invoke<void>("open_local_attachment", { attachmentId });
}

export async function revealLocalAttachment(
  attachmentId: string
): Promise<void> {
  return invoke<void>("reveal_local_attachment", { attachmentId });
}

export async function copyToClipboard(text: string): Promise<void> {
  if (isTauriRuntime()) {
    try {
      await invoke<void>("copy_to_clipboard", { text });
      return;
    } catch {
      // Fallback to Web Clipboard API below
    }
  }
  if (typeof navigator !== "undefined" && navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text);
    return;
  }
  throw new Error("剪贴板不可用");
}

export async function onSyncStatus(
  handler: (payload: SyncStatusEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<SyncStatusEvent>("sync:status", (event) => {
    handler(event.payload);
  });
}

export async function onMailUpdated(
  handler: (payload: MailUpdatedEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<MailUpdatedEvent>("mail:updated", (event) => {
    handler(event.payload);
  });
}

export async function onNewOtp(
  handler: (payload: NewOtpEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<NewOtpEvent>("otp:new", (event) => {
    handler(event.payload);
  });
}

export async function onNewMail(
  handler: (payload: NewMailEvent) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<NewMailEvent>("mail:new", (event) => {
    handler(event.payload);
  });
}

export async function popupGetQueue(): Promise<PopupItem[]> {
  if (!isTauriRuntime()) {
    return [];
  }
  return invoke<PopupItem[]>("popup_get_queue");
}

export async function popupDismiss(id: string): Promise<void> {
  if (!isTauriRuntime()) return;
  return invoke<void>("popup_dismiss", { id });
}

export async function popupResize(height: number): Promise<void> {
  if (!isTauriRuntime()) return;
  return invoke<void>("popup_resize", { height });
}

export async function popupOpenMessage(
  popupId: string,
  messageId: string
): Promise<void> {
  if (!isTauriRuntime()) return;
  return invoke<void>("popup_open_message", { popupId, messageId });
}

export async function popupMarkRead(
  popupId: string,
  messageId: string
): Promise<void> {
  if (!isTauriRuntime()) return;
  return invoke<void>("popup_mark_read", { popupId, messageId });
}

export async function popupMuteSender(
  popupId: string,
  fromEmail: string
): Promise<AppSettingsView> {
  return invoke<AppSettingsView>("popup_mute_sender", { popupId, fromEmail });
}

export async function onPopupQueueUpdated(
  handler: (items: PopupItem[]) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<PopupItem[]>("popup:queue-updated", (event) => {
    handler(event.payload);
  });
}

export async function onMailFocusMessage(
  handler: (payload: { messageId: string }) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<{ messageId: string }>("mail:focus-message", (event) => {
    handler(event.payload);
  });
}

export async function onSettingsUpdated(
  handler: (settings: AppSettingsView) => void
): Promise<UnlistenFn> {
  if (!isTauriRuntime()) {
    return () => {};
  }
  return listen<AppSettingsView>("settings:updated", (event) => {
    handler(event.payload);
  });
}
