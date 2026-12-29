import { invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import type {
  AccountSummary,
  AppSettingsView,
  CreateAccountInput,
  MailUpdatedEvent,
  MessageDetail,
  MessageFilter,
  MessageSummary,
  NewOtpEvent,
  OAuthStartResult,
  SyncStatusEvent,
  TestConnectionInput,
  TestConnectionResult,
  UpdateAccountInput,
  UpdateSettingsInput,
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
  loadRemoteImages: boolean
): Promise<MessageDetail> {
  return invoke<MessageDetail>("get_message_detail", {
    messageId,
    loadRemoteImages,
  });
}

export async function markMessageRead(
  messageId: string,
  isRead: boolean
): Promise<void> {
  return invoke<void>("mark_message_read", { messageId, isRead });
}

export async function markAllRead(accountId: string | null): Promise<void> {
  return invoke<void>("mark_all_read", { accountId });
}

export async function syncAccountNow(
  accountId: string
): Promise<SyncStatusEvent> {
  return invoke<SyncStatusEvent>("sync_account_now", { accountId });
}

export async function syncAllNow(): Promise<SyncStatusEvent[]> {
  return invoke<SyncStatusEvent[]>("sync_all_now");
}

export async function getSettings(): Promise<AppSettingsView> {
  return invoke<AppSettingsView>("get_settings");
}

export async function updateSettings(
  input: UpdateSettingsInput
): Promise<AppSettingsView> {
  return invoke<AppSettingsView>("update_settings", { input });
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
