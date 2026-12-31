mod attachments;
mod vault_entries;
pub use attachments::StoredAttachmentRecord;

use crate::{
    error::{AppError, AppResult},
    models::*,
    push::{decode_key, generate_e2ee_key_b64, PushRelayRuntimeConfig, PushSecrets},
    transfer::{ExportAccount, ImportConflictStrategy, ImportReport},
    vault::{seal_json, unseal_json, SecretVault},
};
use rusqlite::{params, params_from_iter, types::Value, Connection, OptionalExtension, Row};
use std::{
    path::Path,
    sync::{Arc, Mutex, MutexGuard},
    time::Duration,
};
use zeroize::Zeroizing;

#[derive(Clone, Copy, Default)]
pub struct DbOptions {
    pub mobile_low_memory: bool,
}

pub fn make_dedup_key(message_id: Option<&str>, uid_validity: u32, uid: u32) -> String {
    match message_id.map(str::trim).filter(|id| !id.is_empty()) {
        Some(id) => format!("mid:{id}"),
        None => format!("uid:{uid_validity}:{uid}"),
    }
}

pub fn make_trash_origin_key(
    message_id: Option<&str>,
    from_email: &str,
    subject: &str,
    date_ts: i64,
) -> String {
    match message_id.map(str::trim).filter(|id| !id.is_empty()) {
        Some(id) => format!("mid:{id}"),
        None => format!(
            "meta:{}|{}|{}",
            from_email.trim().to_ascii_lowercase(),
            date_ts,
            subject.trim()
        ),
    }
}

pub struct Database {
    pub(crate) vault: Arc<dyn SecretVault>,
    conn: Mutex<Connection>,
}

#[derive(Debug, Clone, Default)]
pub struct AccountFolderState {
    pub remote_mailbox: Option<String>,
    pub uid_validity: Option<u32>,
    pub last_uid: Option<u32>,
    pub last_sync_at: Option<i64>,
}

#[derive(Debug, Clone)]
pub struct StoredMessageDetail {
    pub summary: MessageSummary,
    pub to_raw: String,
    pub message_id: Option<String>,
    pub text_body: Option<String>,
    pub html_body: Option<String>,
}

#[derive(Debug, Clone)]
pub struct MessageDeleteInfo {
    pub account_id: String,
    pub folder: FolderKind,
    pub uid: u32,
    pub uid_validity: u32,
    pub message_id: Option<String>,
    pub from_email: String,
    pub subject: String,
    pub date_ts: i64,
}

const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS accounts (
 id TEXT PRIMARY KEY NOT NULL, provider TEXT NOT NULL, label TEXT NOT NULL,
 color TEXT NOT NULL, email TEXT NOT NULL, imap_host TEXT NOT NULL,
 imap_port INTEGER NOT NULL, use_tls INTEGER NOT NULL, auth_type TEXT NOT NULL,
 secret_dpapi_b64 TEXT NOT NULL, oauth_client_id TEXT, use_proxy INTEGER NOT NULL,
 uid_validity INTEGER, last_uid INTEGER, last_sync_at INTEGER, last_error TEXT,
 enabled INTEGER NOT NULL, created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS account_folders (
 account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
 folder TEXT NOT NULL, remote_mailbox TEXT, uid_validity INTEGER,
 last_uid INTEGER, last_sync_at INTEGER, PRIMARY KEY(account_id, folder)
);
INSERT OR IGNORE INTO account_folders(account_id,folder,remote_mailbox,uid_validity,last_uid,last_sync_at)
 SELECT id,'inbox','INBOX',uid_validity,last_uid,last_sync_at FROM accounts;
CREATE TABLE IF NOT EXISTS notified_events (
 account_id TEXT NOT NULL, dedup_key TEXT NOT NULL, notified_at INTEGER NOT NULL,
 PRIMARY KEY(account_id,dedup_key)
);
CREATE INDEX IF NOT EXISTS notified_events_time ON notified_events(notified_at);
CREATE TABLE IF NOT EXISTS paired_accounts (
 remote_id TEXT PRIMARY KEY NOT NULL, local_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS settings (
 id INTEGER PRIMARY KEY CHECK(id=1), view_json TEXT NOT NULL, proxy_password_dpapi_b64 TEXT
);
CREATE TABLE IF NOT EXISTS trashed_origins (
 account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
 origin_key TEXT NOT NULL,
 origin_folder TEXT NOT NULL,
 trashed_at INTEGER NOT NULL,
 PRIMARY KEY(account_id, origin_key)
);
CREATE INDEX IF NOT EXISTS trashed_origins_time ON trashed_origins(trashed_at);";

const MESSAGE_COLUMNS: &str = "(
 id TEXT PRIMARY KEY NOT NULL, account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
 uid INTEGER NOT NULL, uid_validity INTEGER NOT NULL, message_id TEXT, subject TEXT NOT NULL,
 from_name TEXT NOT NULL, from_email TEXT NOT NULL, to_raw TEXT NOT NULL, date_ts INTEGER NOT NULL,
 snippet TEXT NOT NULL, text_body TEXT, html_body TEXT, otp_code TEXT, otp_confidence INTEGER NOT NULL,
 fetched_at INTEGER NOT NULL, is_read_local INTEGER NOT NULL DEFAULT 0,
 folder TEXT NOT NULL DEFAULT 'inbox', category TEXT NOT NULL DEFAULT 'general',
 has_action_link INTEGER NOT NULL DEFAULT 0,
 is_starred INTEGER NOT NULL DEFAULT 0,
 UNIQUE(account_id,folder,uid_validity,uid)
);";

const INDEXES: &str = "
CREATE INDEX IF NOT EXISTS messages_date ON messages(date_ts DESC,id DESC);
CREATE INDEX IF NOT EXISTS messages_account_folder_date ON messages(account_id,folder,date_ts DESC,id DESC);
CREATE INDEX IF NOT EXISTS messages_folder_date ON messages(folder,date_ts DESC,id DESC);
CREATE INDEX IF NOT EXISTS messages_otp ON messages(folder,date_ts DESC,id DESC) WHERE otp_code IS NOT NULL;
CREATE INDEX IF NOT EXISTS messages_starred ON messages(date_ts DESC,id DESC) WHERE is_starred=1;
CREATE INDEX IF NOT EXISTS messages_unread ON messages(date_ts DESC,id DESC) WHERE is_read_local=0;";

fn migrate_messages(tx: &rusqlite::Transaction<'_>) -> rusqlite::Result<()> {
    tx.execute_batch(&format!(
        "CREATE TABLE IF NOT EXISTS messages {MESSAGE_COLUMNS}"
    ))?;
    let columns = tx
        .prepare("PRAGMA table_info(messages)")?
        .query_map([], |row| row.get::<_, String>(1))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    if !columns.iter().any(|name| name == "folder") {
        // Replace the old account-wide UID constraint while preserving local IDs and read flags.
        tx.execute_batch(&format!("CREATE TABLE messages_new {MESSAGE_COLUMNS}"))?;
        tx.execute_batch("
            INSERT INTO messages_new(id,account_id,uid,uid_validity,message_id,subject,from_name,
                from_email,to_raw,date_ts,snippet,text_body,html_body,otp_code,otp_confidence,
                fetched_at,is_read_local,category)
            SELECT id,account_id,uid,uid_validity,message_id,subject,from_name,
                from_email,to_raw,date_ts,snippet,text_body,html_body,otp_code,otp_confidence,
                fetched_at,is_read_local,CASE WHEN otp_code IS NOT NULL THEN 'otp' ELSE 'general' END
            FROM messages;
            DROP TABLE messages;
            ALTER TABLE messages_new RENAME TO messages;")?;
    } else if !columns.iter().any(|name| name == "is_starred") {
        tx.execute_batch("ALTER TABLE messages ADD COLUMN is_starred INTEGER NOT NULL DEFAULT 0;")?;
    }
    tx.execute_batch(INDEXES)
}

// Use the same intersection of account and provider filters for reads, counts and local updates.
fn account_scope(
    account_id: Option<&str>,
    providers: Option<&[ProviderKind]>,
    args: &mut Vec<Value>,
) -> String {
    let mut sql = String::new();
    if let Some(id) = account_id {
        sql.push_str(" AND a.id=?");
        args.push(id.to_owned().into());
    }
    if let Some(group) = providers.filter(|group| !group.is_empty()) {
        sql.push_str(" AND a.provider IN (");
        sql.push_str(&vec!["?"; group.len()].join(","));
        sql.push(')');
        args.extend(
            group
                .iter()
                .map(|provider| Value::from(provider.as_str().to_owned())),
        );
    }
    sql
}

fn account(row: &Row<'_>) -> rusqlite::Result<AccountRecord> {
    Ok(AccountRecord {
        id: row.get("id")?,
        provider: ProviderKind::from_db(row.get_ref("provider")?.as_str()?),
        label: row.get("label")?,
        color: row.get("color")?,
        email: row.get("email")?,
        imap_host: row.get("imap_host")?,
        imap_port: row.get("imap_port")?,
        smtp_host: row.get("smtp_host")?,
        smtp_port: row.get("smtp_port")?,
        use_tls: row.get("use_tls")?,
        auth_type: AuthType::from_db(row.get_ref("auth_type")?.as_str()?),
        secret_dpapi_b64: row.get("secret_dpapi_b64")?,
        oauth_client_id: row.get("oauth_client_id")?,
        use_proxy: row.get("use_proxy")?,
        uid_validity: row.get("uid_validity")?,
        last_uid: row.get("last_uid")?,
        last_sync_at: row.get("last_sync_at")?,
        last_error: row.get("last_error")?,
        enabled: row.get("enabled")?,
        notify_enabled: row.get("notify_enabled")?,
        created_at: row.get("created_at")?,
    })
}

// AccountRecord carries pre-encrypted credentials. Reject accidental plaintext before binding.
fn validate_secret(vault: &dyn SecretVault, value: &str) -> AppResult<()> {
    if !value.is_empty() {
        let _secret = Zeroizing::new(vault.unseal(value)?);
    }
    Ok(())
}

impl Database {
    pub fn open(path: &Path, vault: Arc<dyn SecretVault>) -> AppResult<Self> {
        Self::open_with_options(path, vault, DbOptions::default())
    }
    pub fn open_with_options(
        path: &Path,
        vault: Arc<dyn SecretVault>,
        options: DbOptions,
    ) -> AppResult<Self> {
        Self::init(Connection::open(path)?, vault, options)
    }
    pub fn open_in_memory(vault: Arc<dyn SecretVault>) -> AppResult<Self> {
        Self::init(Connection::open_in_memory()?, vault, DbOptions::default())
    }
    fn init(
        mut conn: Connection,
        vault: Arc<dyn SecretVault>,
        options: DbOptions,
    ) -> AppResult<Self> {
        conn.busy_timeout(Duration::from_millis(5000))?;
        conn.execute_batch("PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;")?;
        if options.mobile_low_memory {
            conn.execute_batch(
                "PRAGMA cache_size=-2000; PRAGMA wal_autocheckpoint=200; PRAGMA temp_store=MEMORY;",
            )?;
        }
        let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        tx.execute_batch(SCHEMA)?;
        for (table, column, spec) in [
            ("accounts", "notify_enabled", "INTEGER NOT NULL DEFAULT 1"),
            ("accounts", "smtp_host", "TEXT"),
            ("accounts", "smtp_port", "INTEGER"),
            ("settings", "push_secrets_sealed", "TEXT"),
        ] {
            let exists: bool = tx.query_row(
                "SELECT EXISTS(SELECT 1 FROM pragma_table_info(?1) WHERE name=?2)",
                [table, column],
                |row| row.get(0),
            )?;
            if !exists {
                tx.execute_batch(&format!("ALTER TABLE {table} ADD COLUMN {column} {spec}"))?;
            }
        }
        migrate_messages(&tx)?;
        tx.execute_batch(vault_entries::SCHEMA)?;
        tx.execute_batch(attachments::SCHEMA)?;
        tx.execute(
            "INSERT OR IGNORE INTO settings(id,view_json) VALUES(1,?1)",
            [serde_json::to_string(&AppSettingsView::default())?],
        )?;
        migrate_settings_view_json(&tx)?;
        tx.commit()?;
        Ok(Self {
            conn: Mutex::new(conn),
            vault,
        })
    }

    fn lock(&self) -> AppResult<MutexGuard<'_, Connection>> {
        self.conn
            .lock()
            .map_err(|_| AppError::Database("Database lock poisoned".into()))
    }

    pub fn insert_account(&self, a: &AccountRecord) -> AppResult<()> {
        self.write_account(a, true)
    }
    pub fn update_account(&self, a: &AccountRecord) -> AppResult<()> {
        self.write_account(a, false)
    }

    fn write_account(&self, a: &AccountRecord, insert: bool) -> AppResult<()> {
        validate_secret(self.vault.as_ref(), &a.secret_dpapi_b64)?;
        let conn = self.lock()?;
        Self::persist_account(&conn, a, insert)
    }

    fn persist_account(conn: &Connection, a: &AccountRecord, insert: bool) -> AppResult<()> {
        let sql = if insert {
            "INSERT INTO accounts(id,provider,label,color,email,imap_host,imap_port,smtp_host,smtp_port,use_tls,auth_type,
            secret_dpapi_b64,oauth_client_id,use_proxy,uid_validity,last_uid,last_sync_at,last_error,enabled,created_at,notify_enabled)
            VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,?20,?21)"
        } else {
            "UPDATE accounts SET provider=?2,label=?3,color=?4,email=?5,imap_host=?6,imap_port=?7,
            smtp_host=?8,smtp_port=?9,use_tls=?10,auth_type=?11,secret_dpapi_b64=?12,oauth_client_id=?13,use_proxy=?14,
            uid_validity=?15,last_uid=?16,last_sync_at=?17,last_error=?18,enabled=?19,created_at=?20,notify_enabled=?21 WHERE id=?1"
        };
        if conn.execute(
            sql,
            params![
                a.id,
                a.provider.as_str(),
                a.label,
                a.color,
                a.email,
                a.imap_host,
                a.imap_port,
                a.smtp_host,
                a.smtp_port,
                a.use_tls,
                a.auth_type.as_str(),
                a.secret_dpapi_b64,
                a.oauth_client_id,
                a.use_proxy,
                a.uid_validity,
                a.last_uid,
                a.last_sync_at,
                a.last_error,
                a.enabled,
                a.created_at,
                a.notify_enabled
            ],
        )? == 0
        {
            return Err(AppError::NotFound("Record not found".into()));
        }
        Ok(())
    }

    // Keep existing local IDs (and their mail/cursors) while pairing incoming relay IDs.
    pub(crate) fn import_accounts(
        &self,
        accounts: Vec<ExportAccount>,
        settings: UpdateSettingsInput,
        strategy: ImportConflictStrategy,
    ) -> AppResult<ImportReport> {
        let mut conn = self.lock()?;
        let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let mut report = ImportReport {
            proxy_imported: settings.proxy_enabled.is_some(),
            push_pairing_imported: settings.push_relay_mode.is_some(),
            ..Default::default()
        };
        for a in accounts {
            crate::mail::proxy::validate_host(&a.imap_host, a.imap_port)?;
            let smtp_host = a
                .smtp_host
                .as_deref()
                .map(str::trim)
                .filter(|h| !h.is_empty())
                .map(str::to_owned);
            let smtp_port = a.smtp_port.filter(|&p| p > 0);
            if let Some(host) = smtp_host.as_deref() {
                crate::mail::proxy::validate_host(host, smtp_port.unwrap_or(465))?;
            }
            if a.id.is_empty()
                || !matches!(
                    (&a.secret, a.auth_type),
                    (AccountSecret::Password { .. }, AuthType::Password)
                        | (AccountSecret::OAuth2 { .. }, AuthType::OAuth2)
                )
            {
                return Err(AppError::Validation("Invalid transferred account".into()));
            }
            let existing = tx
                .query_row(
                    "SELECT * FROM accounts WHERE email=?1 COLLATE NOCASE
                AND imap_host=?2 COLLATE NOCASE ORDER BY created_at,id LIMIT 1",
                    params![a.email, a.imap_host],
                    account,
                )
                .optional()?;
            let id = existing.as_ref().map_or(&a.id, |old| &old.id);
            if id != &a.id {
                tx.execute(
                    "INSERT INTO paired_accounts(remote_id,local_id) VALUES(?1,?2)
                    ON CONFLICT(remote_id) DO UPDATE SET local_id=excluded.local_id",
                    params![a.id, id],
                )?;
            }
            if existing.is_some() && strategy == ImportConflictStrategy::SkipExisting {
                report.skipped += 1;
                continue;
            }
            let secret_dpapi_b64 = seal_json(self.vault.as_ref(), &a.secret)?;
            let record = AccountRecord {
                id: id.clone(),
                provider: a.provider,
                label: a.label,
                color: a.color,
                email: a.email,
                imap_host: a.imap_host,
                imap_port: a.imap_port,
                smtp_host,
                smtp_port,
                use_tls: a.use_tls,
                auth_type: a.auth_type,
                secret_dpapi_b64,
                oauth_client_id: a.oauth_client_id,
                use_proxy: a.use_proxy,
                notify_enabled: a.notify_enabled,
                uid_validity: existing.as_ref().and_then(|old| old.uid_validity),
                last_uid: existing.as_ref().and_then(|old| old.last_uid),
                last_sync_at: existing.as_ref().and_then(|old| old.last_sync_at),
                last_error: None,
                enabled: existing.as_ref().is_none_or(|old| old.enabled),
                created_at: existing
                    .as_ref()
                    .map_or_else(|| chrono::Utc::now().timestamp(), |old| old.created_at),
            };
            Self::persist_account(&tx, &record, existing.is_none())?;
            for entry in a.vault_entries {
                self.import_vault_entry(&tx, &record.id, entry, existing.is_some())?;
            }
            if existing.is_some() {
                report.updated += 1
            } else {
                report.added += 1
            }
        }
        if report.proxy_imported
            || report.push_pairing_imported
            || settings.alias_domains.is_some()
            || settings.notification_mode.is_some()
            || settings.vip_senders.is_some()
            || settings.muted_senders.is_some()
        {
            self.write_settings(&tx, &settings)?;
        }
        tx.commit()?;
        Ok(report)
    }

    fn modify(&self, sql: &str, args: impl rusqlite::Params) -> AppResult<()> {
        if self.lock()?.execute(sql, args)? == 0 {
            return Err(AppError::NotFound("Record not found".into()));
        }
        Ok(())
    }

    pub fn delete_account(&self, id: &str) -> AppResult<()> {
        self.modify("DELETE FROM accounts WHERE id=?1", [id])
    }

    pub fn get_account(&self, id: &str) -> AppResult<Option<AccountRecord>> {
        Ok(self
            .lock()?
            .query_row("SELECT * FROM accounts WHERE id=?1", [id], account)
            .optional()?)
    }

    pub fn list_account_records(&self) -> AppResult<Vec<AccountRecord>> {
        let conn = self.lock()?;
        let mut query = conn.prepare("SELECT * FROM accounts ORDER BY created_at,id")?;
        let rows = query.query_map([], account)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn list_account_summaries(&self) -> AppResult<Vec<AccountSummary>> {
        let conn = self.lock()?;
        let mut query = conn.prepare("SELECT a.*,count(m.id) AS total,count(CASE WHEN m.is_read_local=0 THEN 1 END) AS unread,
            count(m.otp_code) AS codes,
            (SELECT count(*) FROM account_vault_entries v WHERE v.account_id=a.id) AS vault_count
            FROM accounts a LEFT JOIN messages m ON m.account_id=a.id AND m.folder='inbox'
            GROUP BY a.id ORDER BY a.created_at,a.id")?;
        let rows = query.query_map([], |row| {
            let a = account(row)?;
            let has_secret = !a.secret_dpapi_b64.is_empty();
            Ok(AccountSummary {
                id: a.id,
                provider: a.provider,
                label: a.label,
                color: a.color,
                email: a.email,
                imap_host: a.imap_host,
                imap_port: a.imap_port,
                smtp_host: a.smtp_host,
                smtp_port: a.smtp_port,
                use_tls: a.use_tls,
                auth_type: a.auth_type,
                use_proxy: a.use_proxy,
                enabled: a.enabled,
                notify_enabled: a.notify_enabled,
                has_secret,
                oauth_connected: has_secret && a.auth_type == AuthType::OAuth2,
                oauth_client_id: a.oauth_client_id,
                last_sync_at: a.last_sync_at,
                last_error: a.last_error,
                message_count: row.get("total")?,
                unread_count: row.get("unread")?,
                otp_count: row.get("codes")?,
                vault_entry_count: row.get("vault_count")?,
                created_at: a.created_at,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn update_account_sync_state(
        &self,
        id: &str,
        uid_validity: impl Into<Option<u32>>,
        last_uid: impl Into<Option<u32>>,
        synced_at: i64,
    ) -> AppResult<()> {
        self.update_account_folder_state(
            id,
            FolderKind::Inbox,
            Some("INBOX"),
            uid_validity.into(),
            last_uid.into(),
            synced_at,
        )
    }

    pub fn get_account_folder_state(
        &self,
        account_id: &str,
        folder: FolderKind,
    ) -> AppResult<Option<AccountFolderState>> {
        Ok(self.lock()?.query_row(
            "SELECT remote_mailbox,uid_validity,last_uid,last_sync_at FROM account_folders WHERE account_id=?1 AND folder=?2",
            params![account_id, folder.as_str()],
            |row| Ok(AccountFolderState {
                remote_mailbox: row.get(0)?,
                uid_validity: row.get(1)?,
                last_uid: row.get(2)?,
                last_sync_at: row.get(3)?,
            }),
        ).optional()?)
    }

    pub fn update_account_folder_state(
        &self,
        account_id: &str,
        folder: FolderKind,
        remote_mailbox: Option<&str>,
        uid_validity: Option<u32>,
        last_uid: Option<u32>,
        synced_at: i64,
    ) -> AppResult<()> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        tx.execute("INSERT INTO account_folders(account_id,folder,remote_mailbox,uid_validity,last_uid,last_sync_at)
            VALUES(?1,?2,?3,?4,?5,?6) ON CONFLICT(account_id,folder) DO UPDATE SET
            remote_mailbox=excluded.remote_mailbox,uid_validity=excluded.uid_validity,
            last_uid=excluded.last_uid,last_sync_at=excluded.last_sync_at",
            params![account_id,folder.as_str(),remote_mailbox,uid_validity,last_uid,synced_at])?;
        if folder == FolderKind::Inbox {
            tx.execute("UPDATE accounts SET uid_validity=?2,last_uid=?3,last_sync_at=?4,last_error=NULL WHERE id=?1",
                params![account_id,uid_validity,last_uid,synced_at])?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn update_account_error(&self, id: &str, error: Option<&str>) -> AppResult<()> {
        self.modify(
            "UPDATE accounts SET last_error=?2 WHERE id=?1",
            params![id, error],
        )
    }

    pub fn update_account_secret(&self, id: &str, secret_dpapi_b64: &str) -> AppResult<()> {
        validate_secret(self.vault.as_ref(), secret_dpapi_b64)?;
        self.modify(
            "UPDATE accounts SET secret_dpapi_b64=?2 WHERE id=?1",
            [id, secret_dpapi_b64],
        )
    }

    pub fn upsert_messages(&self, messages: &[NewMessageRecord]) -> AppResult<Vec<String>> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        let mut inserted = Vec::new();
        {
            // Refresh the existing row in place, retaining its original id, local read flag, and starred flag.
            let mut update = tx.prepare("UPDATE messages SET message_id=?4,subject=?5,from_name=?6,from_email=?7,
                to_raw=?8,date_ts=?9,snippet=?10,text_body=?11,html_body=?12,otp_code=?13,otp_confidence=?14,
                fetched_at=?15,category=?16,has_action_link=?17
                WHERE account_id=?1 AND uid_validity=?2 AND uid=?3 AND folder=?18")?;
            let mut insert = tx.prepare("INSERT INTO messages(account_id,uid_validity,uid,message_id,subject,from_name,
                from_email,to_raw,date_ts,snippet,text_body,html_body,otp_code,otp_confidence,fetched_at,category,has_action_link,folder,id)
                VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19)")?;
            for m in messages {
                let args = params![
                    m.account_id,
                    m.uid_validity,
                    m.uid,
                    m.message_id,
                    m.subject,
                    m.from_name,
                    m.from_email,
                    m.to_raw,
                    m.date_ts,
                    m.snippet,
                    m.text_body,
                    m.html_body,
                    m.otp_code,
                    m.otp_confidence,
                    m.fetched_at,
                    m.category.as_str(),
                    m.has_action_link,
                    m.folder.as_str(),
                    m.id
                ];
                if update.execute(&args[..18])? == 0 {
                    insert.execute(args)?;
                    inserted.push(m.id.clone());
                }
                attachments::upsert(&tx, m)?;
            }
        }
        tx.commit()?;
        Ok(inserted)
    }

    pub fn prune_account_messages(&self, id: &str, keep: u32) -> AppResult<usize> {
        self.prune_account_folder_messages(id, FolderKind::Inbox, keep)
    }

    pub fn prune_account_folder_messages(
        &self,
        account_id: &str,
        folder: FolderKind,
        keep: u32,
    ) -> AppResult<usize> {
        Ok(self.lock()?.execute(
            "DELETE FROM messages WHERE id IN (SELECT id FROM messages
            WHERE account_id=?1 AND folder=?2 AND is_starred=0 ORDER BY date_ts DESC,id DESC LIMIT -1 OFFSET ?3)",
            params![account_id, folder.as_str(), keep],
        )?)
    }

    pub fn clear_account_folder_messages(
        &self,
        account_id: &str,
        folder: FolderKind,
    ) -> AppResult<usize> {
        Ok(self.lock()?.execute(
            "DELETE FROM messages WHERE account_id=?1 AND folder=?2 AND is_starred=0",
            params![account_id, folder.as_str()],
        )?)
    }

    pub fn clear_account_messages(&self, id: &str) -> AppResult<usize> {
        Ok(self
            .lock()?
            .execute("DELETE FROM messages WHERE account_id=?1", [id])?)
    }

    pub fn list_messages(&self, filter: &MessageFilter) -> AppResult<Vec<MessageSummary>> {
        let search = filter
            .search
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| {
                format!(
                    "%{}%",
                    s.replace('\\', r"\\")
                        .replace('%', r"\%")
                        .replace('_', r"\_")
                )
            });
        let mut args = vec![
            filter.folder.map(|f| f.as_str().to_owned()).into(),
            filter.otp_only.unwrap_or(false).into(),
            search.into(),
            filter.category.map(|c| c.as_str().to_owned()).into(),
            filter.unread_only.unwrap_or(false).into(),
            filter.starred_only.unwrap_or(false).into(),
        ];
        let scope = account_scope(
            filter.account_id.as_deref(),
            filter.providers.as_deref(),
            &mut args,
        );
        args.push(filter.limit.map_or(-1, i64::from).into());
        args.push(filter.offset.unwrap_or_default().into());
        let sql = format!(
            r"SELECT {SUMMARY} FROM messages m JOIN accounts a ON a.id=m.account_id
            WHERE (?1 IS NULL OR m.folder=?1) AND (NOT ?2 OR m.otp_code IS NOT NULL)
            AND (?3 IS NULL OR m.subject LIKE ?3 ESCAPE '\' OR m.from_name LIKE ?3 ESCAPE '\'
            OR m.from_email LIKE ?3 ESCAPE '\' OR m.to_raw LIKE ?3 ESCAPE '\'
            OR m.snippet LIKE ?3 ESCAPE '\'
            OR m.text_body LIKE ?3 ESCAPE '\' OR m.otp_code LIKE ?3 ESCAPE '\')
            AND (?4 IS NULL OR m.category=?4)
            AND (NOT ?5 OR m.is_read_local=0)
            AND (NOT ?6 OR m.is_starred=1) {scope}
            ORDER BY m.date_ts DESC,m.id DESC LIMIT ? OFFSET ?"
        );
        let conn = self.lock()?;
        let mut query = conn.prepare(&sql)?;
        let rows = query.query_map(params_from_iter(args), summary)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn get_message_detail(&self, id: &str) -> AppResult<Option<StoredMessageDetail>> {
        let sql = format!(
            "SELECT {SUMMARY},m.message_id,m.text_body,m.html_body
            FROM messages m JOIN accounts a ON a.id=m.account_id WHERE m.id=?1"
        );
        Ok(self
            .lock()?
            .query_row(&sql, [id], |row| {
                Ok(StoredMessageDetail {
                    summary: summary(row)?,
                    to_raw: row.get("to_raw")?,
                    message_id: row.get("message_id")?,
                    text_body: row.get("text_body")?,
                    html_body: row.get("html_body")?,
                })
            })
            .optional()?)
    }

    pub fn get_message_delete_info(&self, message_id: &str) -> AppResult<Option<MessageDeleteInfo>> {
        Ok(self
            .lock()?
            .query_row(
                "SELECT account_id, folder, uid, uid_validity, message_id, from_email, subject, date_ts FROM messages WHERE id=?1",
                [message_id],
                |row| {
                    Ok(MessageDeleteInfo {
                        account_id: row.get(0)?,
                        folder: FolderKind::from_db(row.get_ref(1)?.as_str()?),
                        uid: row.get(2)?,
                        uid_validity: row.get(3)?,
                        message_id: row.get(4)?,
                        from_email: row.get(5)?,
                        subject: row.get(6)?,
                        date_ts: row.get(7)?,
                    })
                },
            )
            .optional()?)
    }

    pub fn record_trashed_origin(
        &self,
        account_id: &str,
        origin_key: &str,
        folder: FolderKind,
        now_ts: i64,
    ) -> AppResult<()> {
        if folder == FolderKind::Trash {
            return Ok(());
        }
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM trashed_origins WHERE trashed_at < ?1",
            [now_ts.saturating_sub(90 * 86400)],
        )?;
        tx.execute(
            "INSERT INTO trashed_origins(account_id, origin_key, origin_folder, trashed_at)
            VALUES(?1, ?2, ?3, ?4)
            ON CONFLICT(account_id, origin_key) DO UPDATE SET
                origin_folder=excluded.origin_folder,
                trashed_at=excluded.trashed_at",
            params![account_id, origin_key, folder.as_str(), now_ts],
        )?;
        tx.commit()?;
        Ok(())
    }

    pub fn take_trashed_origin(
        &self,
        account_id: &str,
        origin_key: &str,
    ) -> AppResult<Option<FolderKind>> {
        let folder = self
            .lock()?
            .query_row(
                "SELECT origin_folder FROM trashed_origins WHERE account_id=?1 AND origin_key=?2",
                params![account_id, origin_key],
                |row| row.get::<_, String>(0),
            )
            .optional()?
            .map(|raw| FolderKind::from_db(&raw))
            .filter(|f| *f != FolderKind::Trash);
        Ok(folder)
    }

    pub fn delete_trashed_origin(&self, account_id: &str, origin_key: &str) -> AppResult<()> {
        self.lock()?.execute(
            "DELETE FROM trashed_origins WHERE account_id=?1 AND origin_key=?2",
            params![account_id, origin_key],
        )?;
        Ok(())
    }

    /// Permanently clear all local Trash messages (including starred rows), their cached
    /// attachments (DB rows + disk files), and stored origin records for the account.
    pub fn clear_account_trash_all(&self, account_id: &str) -> AppResult<u32> {
        let (deleted_count, paths): (u32, Vec<String>) = {
            let mut conn = self.lock()?;
            let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
            let paths: Vec<String> = {
                let mut stmt = tx.prepare(
                    "SELECT a.local_path
                    FROM attachments a
                    JOIN messages m ON m.id=a.message_id
                    WHERE m.account_id=?1 AND m.folder='trash' AND a.local_path IS NOT NULL",
                )?;
                let rows = stmt.query_map([account_id], |r| r.get::<_, String>(0))?;
                rows.collect::<rusqlite::Result<_>>()?
            };
            tx.execute(
                "DELETE FROM attachments
                WHERE message_id IN (SELECT id FROM messages WHERE account_id=?1 AND folder='trash')",
                [account_id],
            )?;
            let deleted = tx.execute(
                "DELETE FROM messages WHERE account_id=?1 AND folder='trash'",
                [account_id],
            )?;
            tx.execute(
                "DELETE FROM trashed_origins WHERE account_id=?1",
                [account_id],
            )?;
            tx.commit()?;
            (u32::try_from(deleted).unwrap_or(u32::MAX), paths)
        };
        for path in paths {
            if let Err(err) = std::fs::remove_file(&path) {
                if err.kind() != std::io::ErrorKind::NotFound {
                    tracing::warn!("删除回收站附件缓存文件失败 ({path}): {err}");
                }
            }
        }
        Ok(deleted_count)
    }

    /// Delete a message row from local SQLite and clean up its cached attachment rows/files.
    pub fn delete_local_message(&self, message_id: &str) -> AppResult<()> {
        let paths: Vec<String> = {
            let mut conn = self.lock()?;
            let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
            let paths: Vec<String> = {
                let mut stmt = tx.prepare(
                    "SELECT local_path FROM attachments WHERE message_id=?1 AND local_path IS NOT NULL",
                )?;
                let rows = stmt.query_map([message_id], |r| r.get::<_, String>(0))?;
                rows.collect::<rusqlite::Result<_>>()?
            };
            tx.execute("DELETE FROM attachments WHERE message_id=?1", [message_id])?;
            if tx.execute("DELETE FROM messages WHERE id=?1", [message_id])? == 0 {
                return Err(AppError::NotFound("邮件不存在".into()));
            }
            tx.commit()?;
            paths
        };
        for path in paths {
            if let Err(err) = std::fs::remove_file(&path) {
                if err.kind() != std::io::ErrorKind::NotFound {
                    tracing::warn!("删除本地附件缓存文件失败 ({path}): {err}");
                }
            }
        }
        Ok(())
    }

    pub fn mark_message_read(&self, id: &str, read: bool) -> AppResult<()> {
        self.modify(
            "UPDATE messages SET is_read_local=?2 WHERE id=?1",
            params![id, read],
        )
    }

    pub fn mark_message_starred(&self, id: &str, starred: bool) -> AppResult<()> {
        self.modify(
            "UPDATE messages SET is_starred=?2 WHERE id=?1",
            params![id, starred],
        )
    }

    pub fn mark_all_read(&self, account_id: Option<&str>) -> AppResult<()> {
        self.mark_all_read_scoped(account_id, None, None)
    }

    pub fn mark_all_read_scoped(
        &self,
        account_id: Option<&str>,
        providers: Option<&[ProviderKind]>,
        folder: Option<FolderKind>,
    ) -> AppResult<()> {
        let mut args = vec![folder.map(|f| f.as_str().to_owned()).into()];
        let scope = account_scope(account_id, providers, &mut args);
        self.lock()?.execute(
            &format!("UPDATE messages SET is_read_local=1 WHERE (?1 IS NULL OR folder=?1) AND account_id IN (SELECT a.id FROM accounts a WHERE 1 {scope})"),
            params_from_iter(args),
        )?;
        Ok(())
    }

    pub fn get_folder_counts(
        &self,
        account_id: Option<&str>,
        providers: Option<&[ProviderKind]>,
    ) -> AppResult<FolderCounts> {
        let mut args = Vec::new();
        let scope = account_scope(account_id, providers, &mut args);
        let sql = format!(
            "SELECT
            count(*) FILTER (WHERE m.folder='inbox'),
            count(*) FILTER (WHERE m.folder='inbox' AND m.is_read_local=0),
            count(*) FILTER (WHERE m.folder='junk'),
            count(*) FILTER (WHERE m.folder='junk' AND m.is_read_local=0),
            count(*) FILTER (WHERE m.folder='sent'),
            count(*) FILTER (WHERE m.folder='drafts'),
            count(*) FILTER (WHERE m.folder='trash'),
            count(*) FILTER (WHERE m.folder='trash' AND m.is_read_local=0),
            count(*) FILTER (WHERE m.is_read_local=0),
            count(*) FILTER (WHERE m.is_starred=1)
            FROM messages m JOIN accounts a ON a.id=m.account_id WHERE 1 {scope}"
        );
        Ok(self
            .lock()?
            .query_row(&sql, params_from_iter(args), |row| {
                Ok(FolderCounts {
                    inbox: row.get(0)?,
                    inbox_unread: row.get(1)?,
                    junk: row.get(2)?,
                    junk_unread: row.get(3)?,
                    sent: row.get(4)?,
                    drafts: row.get(5)?,
                    trash: row.get(6)?,
                    trash_unread: row.get(7)?,
                    all_unread: row.get(8)?,
                    starred: row.get(9)?,
                })
            })?)
    }

    pub fn try_mark_notified(
        &self,
        account_id: &str,
        dedup_key: &str,
        now_ts: i64,
    ) -> AppResult<bool> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM notified_events WHERE notified_at < ?1",
            [now_ts.saturating_sub(7 * 86400)],
        )?;
        let inserted = tx.execute(
            "INSERT OR IGNORE INTO notified_events(account_id,dedup_key,notified_at) VALUES(?1,?2,?3)",
            params![account_id, dedup_key, now_ts],
        )?;
        tx.commit()?;
        Ok(inserted == 1)
    }

    pub fn local_push_account_id(&self, remote: &str) -> AppResult<String> {
        Ok(self
            .lock()?
            .query_row(
                "SELECT local_id FROM paired_accounts WHERE remote_id=?1",
                [remote],
                |row| row.get(0),
            )
            .optional()?
            .unwrap_or_else(|| remote.to_owned()))
    }

    fn push_secrets(&self, conn: &Connection) -> AppResult<PushSecrets> {
        let blob: Option<String> = conn.query_row(
            "SELECT push_secrets_sealed FROM settings WHERE id=1",
            [],
            |row| row.get(0),
        )?;
        match blob {
            Some(s) => unseal_json(self.vault.as_ref(), &s),
            None => Ok(PushSecrets::default()),
        }
    }

    fn save_push_secrets(
        &self,
        conn: &Connection,
        view: &mut AppSettingsView,
        secrets: &PushSecrets,
    ) -> AppResult<()> {
        view.push_relay_has_token = secrets.relay_token.is_some();
        view.push_e2ee_has_key = secrets.e2ee_key_b64.is_some();
        let blob = if view.push_relay_has_token || view.push_e2ee_has_key {
            Some(seal_json(self.vault.as_ref(), secrets)?)
        } else {
            None
        };
        conn.execute(
            "UPDATE settings SET push_secrets_sealed=?1 WHERE id=1",
            [blob],
        )?;
        Ok(())
    }

    pub fn get_push_runtime_config(&self) -> AppResult<PushRelayRuntimeConfig> {
        let conn = self.lock()?;
        let view = settings(&conn)?.0;
        let secrets = self.push_secrets(&conn)?;
        Ok(PushRelayRuntimeConfig {
            enabled: view.push_relay_enabled,
            mode: view.push_relay_mode,
            url: view.push_relay_url,
            token: secrets.relay_token,
            device_token: view.push_device_token,
            e2ee_enabled: view.push_e2ee_enabled,
            e2ee_key_b64: secrets.e2ee_key_b64,
        })
    }
    pub fn ensure_push_e2ee_key(&self) -> AppResult<String> {
        self.push_key(false)
    }
    pub fn regenerate_push_e2ee_key(&self) -> AppResult<String> {
        self.push_key(true)
    }
    fn push_key(&self, rotate: bool) -> AppResult<String> {
        let mut conn = self.lock()?;
        let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let mut secrets = self.push_secrets(&tx)?;
        if !rotate {
            if let Some(key) = secrets.e2ee_key_b64 {
                return Ok(key);
            }
        }
        let key = generate_e2ee_key_b64();
        secrets.e2ee_key_b64 = Some(key.clone());
        let mut view = settings(&tx)?.0;
        self.save_push_secrets(&tx, &mut view, &secrets)?;
        tx.execute(
            "UPDATE settings SET view_json=?1 WHERE id=1",
            [serde_json::to_string(&view)?],
        )?;
        tx.commit()?;
        Ok(key)
    }

    pub fn get_settings_view(&self) -> AppResult<AppSettingsView> {
        let conn = self.lock()?;
        Ok(settings(&conn)?.0)
    }

    pub fn get_proxy_config(&self) -> AppResult<ProxyConfig> {
        let conn = self.lock()?;
        let (view, secret) = settings(&conn)?;
        drop(conn);
        let password = secret
            .map(|s| {
                let bytes = Zeroizing::new(self.vault.unseal(&s)?);
                std::str::from_utf8(&bytes)
                    .map(str::to_owned)
                    .map_err(|_| AppError::Crypto("Invalid proxy password encoding".into()))
            })
            .transpose()?;
        Ok(ProxyConfig {
            enabled: view.proxy_enabled,
            protocol: view.proxy_protocol,
            host: view.proxy_host,
            port: view.proxy_port,
            username: view.proxy_username,
            password,
        })
    }

    pub fn update_settings(&self, input: &UpdateSettingsInput) -> AppResult<AppSettingsView> {
        self.update_settings_with(input, |_| Ok(()))
    }

    pub fn update_settings_with(
        &self,
        input: &UpdateSettingsInput,
        before_commit: impl FnOnce(&AppSettingsView) -> AppResult<()>,
    ) -> AppResult<AppSettingsView> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        let view = self.write_settings(&tx, input)?;
        before_commit(&view)?;
        tx.commit()?;
        Ok(view)
    }
    fn write_settings(
        &self,
        tx: &Connection,
        input: &UpdateSettingsInput,
    ) -> AppResult<AppSettingsView> {
        let (mut view, mut secret) = settings(tx)?;
        view.push_relay_enabled = input.push_relay_enabled.unwrap_or(view.push_relay_enabled);
        view.push_relay_mode = input.push_relay_mode.unwrap_or(view.push_relay_mode);
        view.push_e2ee_enabled = input.push_e2ee_enabled.unwrap_or(view.push_e2ee_enabled);
        if let Some(url) = &input.push_relay_url {
            view.push_relay_url = (!url.is_empty()).then(|| url.clone());
        }
        if let Some(token) = &input.push_device_token {
            view.push_device_token = (!token.is_empty()).then(|| token.clone());
        }
        if input.push_relay_token.is_some() || input.push_e2ee_key_b64.is_some() {
            let mut secrets = self.push_secrets(tx)?;
            if let Some(token) = &input.push_relay_token {
                secrets.relay_token = (!token.is_empty()).then(|| token.clone());
            }
            if let Some(key) = &input.push_e2ee_key_b64 {
                secrets.e2ee_key_b64 = if key.is_empty() {
                    None
                } else {
                    decode_key(key)?;
                    Some(key.clone())
                };
            }
            self.save_push_secrets(tx, &mut view, &secrets)?;
        }

        if let Some(value) = &input.proxy_password {
            secret = if value.is_empty() {
                None
            } else {
                Some(self.vault.seal(value.as_bytes())?)
            };
        }
        view.proxy_has_password = secret.is_some();
        if let Some(v) = &input.proxy_username {
            view.proxy_username = (!v.is_empty()).then(|| v.clone());
        }
        if let Some(v) = &input.outlook_default_client_id {
            view.outlook_default_client_id = (!v.is_empty()).then(|| v.clone());
        }
        if let Some(v) = &input.proxy_host {
            view.proxy_host.clone_from(v);
        }
        view.proxy_enabled = input.proxy_enabled.unwrap_or(view.proxy_enabled);
        view.proxy_protocol = input.proxy_protocol.unwrap_or(view.proxy_protocol);
        view.proxy_port = input.proxy_port.unwrap_or(view.proxy_port);
        view.poll_interval_sec = input
            .poll_interval_sec
            .unwrap_or(view.poll_interval_sec)
            .clamp(15, 3600);
        view.max_messages_per_account = input
            .max_messages_per_account
            .unwrap_or(view.max_messages_per_account)
            .clamp(10, 200);
        view.theme = input.theme.unwrap_or(view.theme);
        if let Some(accent) = &input.accent_color {
            view.accent_color = normalize_accent_color(accent)?;
        }
        if let Some(domains) = &input.alias_domains {
            view.alias_domains = normalize_alias_domains(domains)?;
        }
        view.notify_on_otp = input.notify_on_otp.unwrap_or(view.notify_on_otp);
        if let Some(mode) = input.notification_mode {
            view.notification_mode = mode;
            view.notify_on_new_mail = mode != NotificationMode::OtpOnly;
        } else if let Some(enabled) = input.notify_on_new_mail {
            view.notify_on_new_mail = enabled;
            if !enabled {
                view.notification_mode = NotificationMode::OtpOnly;
            } else if view.notification_mode == NotificationMode::OtpOnly {
                view.notification_mode = NotificationMode::SmartImportant;
            }
        } else {
            view.notify_on_new_mail = view.notification_mode != NotificationMode::OtpOnly;
        }
        if let Some(vips) = &input.vip_senders {
            view.vip_senders = normalize_sender_rules(vips)?;
        }
        if let Some(muted) = &input.muted_senders {
            view.muted_senders = normalize_sender_rules(muted)?;
        }
        view.auto_copy_otp = input.auto_copy_otp.unwrap_or(view.auto_copy_otp);
        view.auto_load_remote_images = input
            .auto_load_remote_images
            .unwrap_or(view.auto_load_remote_images);
        view.launch_on_startup = input.launch_on_startup.unwrap_or(view.launch_on_startup);
        view.start_minimized = input.start_minimized.unwrap_or(view.start_minimized);
        view.close_to_tray = input.close_to_tray.unwrap_or(view.close_to_tray);
        tx.execute(
            "UPDATE settings SET view_json=?1,proxy_password_dpapi_b64=?2 WHERE id=1",
            params![serde_json::to_string(&view)?, secret],
        )?;
        Ok(view)
    }
}

fn migrate_settings_view_json(tx: &Connection) -> AppResult<()> {
    let raw: String =
        tx.query_row("SELECT view_json FROM settings WHERE id=1", [], |row| {
            row.get(0)
        })?;
    let Ok(mut val) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return Ok(());
    };
    let Some(obj) = val.as_object_mut() else {
        return Ok(());
    };
    if obj.contains_key("notificationMode") {
        return Ok(());
    }
    let notify_disabled = obj
        .get("notifyOnNewMail")
        .and_then(|v| v.as_bool())
        == Some(false);
    let mode = if notify_disabled {
        NotificationMode::OtpOnly
    } else {
        NotificationMode::SmartImportant
    };
    obj.insert(
        "notificationMode".to_string(),
        serde_json::Value::String(mode.as_str().to_string()),
    );
    obj.insert(
        "notifyOnNewMail".to_string(),
        serde_json::Value::Bool(mode != NotificationMode::OtpOnly),
    );
    if obj.get("pollIntervalSec").and_then(|v| v.as_u64()) == Some(60) {
        obj.insert("pollIntervalSec".to_string(), serde_json::json!(30));
    }
    tx.execute(
        "UPDATE settings SET view_json=?1 WHERE id=1",
        [serde_json::to_string(&val)?],
    )?;
    Ok(())
}

fn settings(conn: &Connection) -> AppResult<(AppSettingsView, Option<String>)> {
    let (json, secret): (String, Option<String>) = conn.query_row(
        "SELECT view_json,proxy_password_dpapi_b64 FROM settings WHERE id=1",
        [],
        |row| Ok((row.get(0)?, row.get(1)?)),
    )?;
    let mut view: AppSettingsView = serde_json::from_str(&json)?;
    view.proxy_has_password = secret.is_some();
    Ok((view, secret))
}

const SUMMARY:&str = "m.id,m.account_id,m.folder,m.category,m.has_action_link,a.label,a.color,a.email,a.provider,m.uid,m.subject,m.from_name,
    m.from_email,m.to_raw,m.date_ts,m.snippet,m.otp_code,m.otp_confidence,m.is_read_local,m.is_starred,m.html_body IS NOT NULL AS has_html,m.fetched_at";

fn summary(row: &Row<'_>) -> rusqlite::Result<MessageSummary> {
    Ok(MessageSummary {
        folder: FolderKind::from_db(row.get_ref("folder")?.as_str()?),
        category: MailCategory::from_db(row.get_ref("category")?.as_str()?),
        has_action_link: row.get("has_action_link")?,
        id: row.get("id")?,
        account_id: row.get("account_id")?,
        account_label: row.get("label")?,
        account_color: row.get("color")?,
        account_email: row.get("email")?,
        provider: ProviderKind::from_db(row.get_ref("provider")?.as_str()?),
        uid: row.get("uid")?,
        subject: row.get("subject")?,
        from_name: row.get("from_name")?,
        from_email: row.get("from_email")?,
        to_raw: row.get("to_raw")?,
        date_ts: row.get("date_ts")?,
        snippet: row.get("snippet")?,
        otp_code: row.get("otp_code")?,
        otp_confidence: row.get("otp_confidence")?,
        is_read_local: row.get("is_read_local")?,
        is_starred: row.get("is_starred")?,
        has_html: row.get("has_html")?,
        fetched_at: row.get("fetched_at")?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::vault::MemoryVault;

    fn record(id: &str) -> AccountRecord {
        AccountRecord {
            id: id.into(),
            provider: ProviderKind::Gmail,
            label: id.into(),
            color: "#000".into(),
            email: format!("{id}@example.org"),
            imap_host: "imap.gmail.com".into(),
            imap_port: 993,
            smtp_host: None,
            smtp_port: None,
            use_tls: true,
            auth_type: AuthType::Password,
            secret_dpapi_b64: String::new(),
            oauth_client_id: None,
            use_proxy: false,
            uid_validity: None,
            last_uid: None,
            last_sync_at: None,
            last_error: None,
            enabled: true,
            notify_enabled: true,
            created_at: 1,
        }
    }

    fn message(account: &str, uid: u32) -> NewMessageRecord {
        NewMessageRecord {
            attachments: vec![],
            folder: FolderKind::Inbox,
            category: MailCategory::General,
            has_action_link: false,
            id: format!("{account}{uid}"),
            account_id: account.into(),
            uid,
            uid_validity: 1,
            message_id: Some("mid".into()),
            subject: "Hello".into(),
            from_name: "Sender".into(),
            from_email: "addr@example.org".into(),
            to_raw: "me".into(),
            date_ts: uid.into(),
            snippet: "Preview".into(),
            text_body: Some(r"Body 50%_\sale".into()),
            html_body: Some("<b>hello</b>".into()),
            otp_code: None,
            otp_confidence: 0,
            fetched_at: 100,
        }
    }

    fn database() -> AppResult<Database> {
        let db = Database::open_in_memory(Arc::new(MemoryVault))?;
        for id in ["a", "b"] {
            db.insert_account(&record(id))?;
        }
        Ok(db)
    }

    #[test]
    fn migrates_v1_and_reopens_without_overwriting_cursors() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("mail.db");
        let sealed = seal_json(
            &MemoryVault,
            &AccountSecret::Password {
                password: "v1-app-password".into(),
            },
        )?;
        {
            let db = Database::open(&path, Arc::new(MemoryVault))?;
            let mut a = record("a");
            a.secret_dpapi_b64 = sealed.clone();
            a.uid_validity = Some(8);
            a.last_uid = Some(42);
            a.last_sync_at = Some(99);
            db.insert_account(&a)?;
            db.lock()?.execute_batch("
                ALTER TABLE accounts DROP COLUMN notify_enabled;
                ALTER TABLE settings DROP COLUMN push_secrets_sealed;
                DROP TABLE account_folders;
                DROP TABLE messages;
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY NOT NULL, account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
                    uid INTEGER NOT NULL, uid_validity INTEGER NOT NULL, message_id TEXT, subject TEXT NOT NULL,
                    from_name TEXT NOT NULL, from_email TEXT NOT NULL, to_raw TEXT NOT NULL, date_ts INTEGER NOT NULL,
                    snippet TEXT NOT NULL, text_body TEXT, html_body TEXT, otp_code TEXT, otp_confidence INTEGER NOT NULL,
                    fetched_at INTEGER NOT NULL, is_read_local INTEGER NOT NULL DEFAULT 0,
                    UNIQUE(account_id,uid_validity,uid));
                CREATE INDEX messages_date ON messages(date_ts DESC,id DESC);
                INSERT INTO messages VALUES
                    ('old','a',42,8,'mid','Login','n','e','to',10,'s','body','<b>hi</b>','012345',98,99,1),
                    ('other','a',41,8,NULL,'Hi','n','e','to',9,'s',NULL,NULL,NULL,0,99,0);")?;
        }
        let db = Database::open(&path, Arc::new(MemoryVault))?;
        let migrated_account = db.get_account("a")?.unwrap();
        assert_eq!(migrated_account.secret_dpapi_b64, sealed);
        assert!(migrated_account.notify_enabled);
        let state = db
            .get_account_folder_state("a", FolderKind::Inbox)?
            .unwrap();
        assert_eq!(
            (state.uid_validity, state.last_uid, state.last_sync_at),
            (Some(8), Some(42), Some(99))
        );
        let old = db.get_message_detail("old")?.unwrap();
        assert_eq!(old.summary.folder, FolderKind::Inbox);
        assert_eq!(old.summary.category, MailCategory::Otp);
        assert!(
            old.summary.is_read_local && !old.summary.is_starred && !old.summary.has_action_link
        );
        assert_eq!(old.summary.otp_code.as_deref(), Some("012345"));
        assert_eq!(old.text_body.as_deref(), Some("body"));
        assert_eq!(old.html_body.as_deref(), Some("<b>hi</b>"));
        assert_eq!(
            db.get_message_detail("other")?.unwrap().summary.category,
            MailCategory::General
        );
        db.upsert_messages(&[NewMessageRecord {
            folder: FolderKind::Junk,
            uid_validity: 8,
            ..message("a", 42)
        }])?;
        db.update_account_folder_state(
            "a",
            FolderKind::Junk,
            Some("Spam"),
            Some(8),
            Some(50),
            123,
        )?;
        db.update_account_sync_state("a", 8, 45, 111)?;
        drop(db);
        let db = Database::open(&path, Arc::new(MemoryVault))?;
        assert_eq!(
            db.list_messages(&MessageFilter {
                folder: Some(FolderKind::Inbox),
                ..Default::default()
            })?
            .len(),
            2
        );
        assert_eq!(db.list_messages(&MessageFilter::default())?.len(), 3);
        assert_eq!(
            db.get_account_folder_state("a", FolderKind::Inbox)?
                .unwrap()
                .last_uid,
            Some(45)
        );
        let junk = db.get_account_folder_state("a", FolderKind::Junk)?.unwrap();
        assert_eq!(
            (junk.last_uid, junk.remote_mailbox.as_deref()),
            (Some(50), Some("Spam"))
        );
        Ok(())
    }

    #[test]
    fn provider_group_and_folder_isolation() -> AppResult<()> {
        let db = Database::open_in_memory(Arc::new(MemoryVault))?;
        let group = [ProviderKind::Netease163, ProviderKind::Netease126];
        for provider in [group[0], group[1], ProviderKind::Qq] {
            let id = provider.as_str();
            db.insert_account(&AccountRecord {
                provider,
                ..record(id)
            })?;
            for folder in [
                FolderKind::Inbox,
                FolderKind::Junk,
                FolderKind::Sent,
                FolderKind::Drafts,
            ] {
                let mut m = message(id, 1);
                m.id = format!("{id}:{}", folder.as_str());
                m.folder = folder;
                if folder == FolderKind::Junk {
                    m.category = MailCategory::Otp;
                    m.otp_code = Some("999999".into());
                    m.has_action_link = true;
                }
                assert_eq!(db.upsert_messages(&[m])?.len(), 1);
            }
        }
        let mut filter = MessageFilter {
            providers: Some(group.to_vec()),
            folder: Some(FolderKind::Inbox),
            ..Default::default()
        };
        let inbox = db.list_messages(&filter)?;
        assert_eq!(inbox.len(), 2);
        assert!(inbox
            .iter()
            .all(|m| group.contains(&m.provider) && m.folder == FolderKind::Inbox));
        assert!(db.list_account_summaries()?.iter().all(|a| (
            a.message_count,
            a.unread_count,
            a.otp_count
        ) == (1, 1, 0)));
        filter.folder = Some(FolderKind::Junk);
        filter.otp_only = Some(true);
        filter.category = Some(MailCategory::Otp);
        filter.search = Some("999".into());
        filter.account_id = Some("126".into());
        assert!(db.list_messages(&filter)?[0].has_action_link);
        filter.category = Some(MailCategory::General);
        assert!(db.list_messages(&filter)?.is_empty());
        db.mark_all_read_scoped(None, Some(&group), Some(FolderKind::Junk))?;
        let counts = db.get_folder_counts(None, Some(&group))?;
        assert_eq!(
            (
                counts.inbox,
                counts.inbox_unread,
                counts.junk,
                counts.junk_unread,
                counts.sent,
                counts.drafts
            ),
            (2, 2, 2, 0, 2, 2)
        );
        assert_eq!(db.get_folder_counts(Some("qq"), None)?.junk_unread, 1);
        assert_eq!(db.get_folder_counts(Some("qq"), Some(&group))?.inbox, 0);
        assert_eq!(db.get_folder_counts(None, Some(&[]))?.inbox, 3);
        assert_eq!(
            db.prune_account_folder_messages("126", FolderKind::Sent, 0)?,
            1
        );
        assert_eq!(
            db.clear_account_folder_messages("126", FolderKind::Drafts)?,
            1
        );
        assert_eq!(db.clear_account_messages("126")?, 2);
        Ok(())
    }

    #[test]
    fn legacy_settings_default_and_persist_v2_fields() -> AppResult<()> {
        let db = database()?;
        let mut json = serde_json::to_value(AppSettingsView::default())?;
        for key in [
            "autoCopyOtp",
            "launchOnStartup",
            "startMinimized",
            "pushRelayEnabled",
            "pushRelayMode",
            "pushRelayUrl",
            "pushRelayHasToken",
            "pushDeviceToken",
            "pushE2eeEnabled",
            "pushE2eeHasKey",
        ] {
            json.as_object_mut().unwrap().remove(key);
        }
        db.lock()?
            .execute("UPDATE settings SET view_json=?1", [json.to_string()])?;
        let old = db.get_settings_view()?;
        assert!(old.push_e2ee_enabled && !old.push_relay_enabled);
        assert_eq!(old.push_relay_mode, PushRelayMode::Disabled);
        assert!(!old.auto_copy_otp && !old.launch_on_startup && old.start_minimized);
        db.update_settings(&serde_json::from_value(serde_json::json!({
            "autoCopyOtp":true, "launchOnStartup":true, "startMinimized":false
        }))?)?;
        let new = db.get_settings_view()?;
        assert!(new.auto_copy_otp && new.launch_on_startup && !new.start_minimized);
        Ok(())
    }

    #[test]
    fn failed_startup_change_rolls_back_settings() -> AppResult<()> {
        let db = database()?;
        let input = UpdateSettingsInput {
            launch_on_startup: Some(true),
            start_minimized: Some(false),
            ..Default::default()
        };
        let result = db.update_settings_with(&input, |settings| {
            assert!(settings.launch_on_startup && !settings.start_minimized);
            Err(AppError::Internal("Registry unavailable".into()))
        });
        assert!(result.is_err());
        let settings = db.get_settings_view()?;
        assert!(!settings.launch_on_startup && settings.start_minimized);
        Ok(())
    }

    #[test]
    fn migration_adds_vault_and_attachments_without_data_loss() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("legacy.db");
        {
            let db = Database::open(&path, Arc::new(MemoryVault))?;
            db.insert_account(&record("a"))?;
            db.upsert_messages(&[message("a", 7)])?;
            db.mark_message_read("a7", true)?;
            db.mark_message_starred("a7", true)?;
            db.lock()?
                .execute_batch("DROP TABLE attachments; DROP TABLE account_vault_entries;")?;
        }
        for _ in 0..2 {
            let db = Database::open(&path, Arc::new(MemoryVault))?;
            let summary = db.list_account_summaries()?.pop().unwrap();
            assert_eq!((summary.message_count, summary.vault_entry_count), (1, 0));
            let detail = db.get_message_detail("a7")?.unwrap();
            assert!(detail.summary.is_starred && detail.summary.is_read_local);
            assert_eq!(detail.text_body, message("a", 7).text_body);
            assert!(db.list_message_attachments("a7")?.is_empty());
            assert!(db.list_vault_entries(None, None)?.is_empty());
        }
        Ok(())
    }

    #[test]
    fn vault_rejects_plaintext_callback_before_write() -> AppResult<()> {
        struct BrokenVault;
        impl SecretVault for BrokenVault {
            fn seal(&self, bytes: &[u8]) -> AppResult<String> {
                Ok(String::from_utf8(bytes.to_owned()).unwrap())
            }
            fn unseal(&self, value: &str) -> AppResult<Vec<u8>> {
                Ok(value.as_bytes().to_vec())
            }
        }
        let db = Database::open_in_memory(Arc::new(BrokenVault))?;
        db.insert_account(&record("a"))?;
        let result = db.create_vault_entry(CreateVaultEntryInput {
            account_id: "a".into(),
            entry_kind: VaultEntryKind::Note,
            title: "Memo".into(),
            username: None,
            password: None,
            url: None,
            note: "sensitive".into(),
        });
        assert!(matches!(result, Err(AppError::Crypto(_))));
        assert_eq!(db.list_account_summaries()?[0].vault_entry_count, 0);
        Ok(())
    }

    #[test]
    fn vault_entries_are_sealed_searchable_and_account_scoped() -> AppResult<()> {
        let db = database()?;
        let mut input = CreateVaultEntryInput {
            account_id: "a".into(),
            entry_kind: VaultEntryKind::Credential,
            title: "    ".into(),
            username: Some("PrivateUser".into()),
            password: Some("NeverSearch".into()),
            url: Some("https://private.test".into()),
            note: "Recovery 1234".into(),
        };
        assert!(db.create_vault_entry(input.clone()).is_err());
        input.title = "  Store  ".into();
        let entry = db.create_vault_entry(input.clone())?;
        assert_eq!(entry.title, "Store");
        let sealed: String = db.lock()?.query_row(
            "SELECT secret_sealed_b64 FROM account_vault_entries",
            [],
            |r| r.get(0),
        )?;
        for secret in [
            "PrivateUser",
            "NeverSearch",
            "private.test",
            "Recovery 1234",
        ] {
            assert!(!sealed.contains(secret));
        }
        let secret: VaultEntrySecret = unseal_json(db.vault.as_ref(), &sealed)?;
        assert_eq!(secret.password, input.password);
        for query in [
            "store",
            "PRIVATEuser",
            "PrivaTe.Test",
            "recovery 123",
            "A@EXAMPLE.ORG",
        ] {
            assert_eq!(db.list_vault_entries(None, Some(query))?.len(), 1);
        }
        assert!(db.list_vault_entries(None, Some("NeverSearch"))?.is_empty());
        assert!(db.list_vault_entries(Some("b"), None)?.is_empty());
        assert_eq!(db.list_account_summaries()?[0].vault_entry_count, 1);
        let updated = db.update_vault_entry(UpdateVaultEntryInput {
            id: entry.id.clone(),
            entry_kind: Some(VaultEntryKind::Note),
            note: Some("new note".into()),
            password: Some(String::new()),
            ..Default::default()
        })?;
        assert_eq!(updated.entry_kind, VaultEntryKind::Note);
        assert_eq!(updated.note, "new note");
        assert_eq!(updated.username, input.username);
        assert!(updated.password.is_none());
        assert!(db
            .update_vault_entry(UpdateVaultEntryInput {
                id: entry.id.clone(),
                title: Some(" ".into()),
                ..Default::default()
            })
            .is_err());
        db.delete_vault_entry(&entry.id)?;
        assert!(db.list_vault_entries(None, None)?.is_empty());
        db.create_vault_entry(input)?;
        db.lock()?.execute(
            "UPDATE account_vault_entries SET secret_sealed_b64='corrupt'",
            [],
        )?;
        assert!(db.list_vault_entries(None, None).is_err());
        db.delete_account("a")?;
        assert_eq!(
            db.lock()?
                .query_row("SELECT count(*) FROM account_vault_entries", [], |r| r
                    .get::<_, u32>(0))?,
            0
        );
        Ok(())
    }

    #[tokio::test]
    async fn attachments_survive_refresh_pruning_and_local_cleanup() -> AppResult<()> {
        use crate::{
            events::NoopEventSink,
            mail::parser::ParsedAttachment,
            service::*,
            sync::{SyncEngine, SyncPolicy},
        };
        let db = Arc::new(database()?);
        let service = MailService {
            db: db.clone(),
            oauth_store: Default::default(),
            sync_manager: Arc::new(SyncEngine::new(
                db.clone(),
                Arc::new(NoopEventSink),
                SyncPolicy::mobile(),
            )),
        };
        let dir = tempfile::tempdir()?;
        let mut m = message("a", 5);
        m.attachments = vec![ParsedAttachment {
            part_index: 1,
            filename: "Test.PDF".into(),
            mime_type: "application/pdf".into(),
            file_kind: AttachmentFileKind::Document,
            size_bytes: 4,
        }];
        let mut other = message("b", 5);
        other.attachments = m.attachments.clone();
        db.upsert_messages(&[m.clone(), other])?;
        let detail = get_message_detail(&service, m.id.clone(), false, None)?;
        let id = &detail.attachments[0].id;
        let file = dir.path().join("cache.pdf");
        std::fs::write(&file, b"data")?;
        db.mark_attachment_downloaded(id, file.to_str().unwrap(), 12)?;
        m.id = "ignored".into();
        m.subject = "Refreshed".into();
        db.upsert_messages(&[m])?;
        let files = db.list_message_attachments("a5")?;
        assert_eq!(files.len(), 1);
        assert_eq!(&files[0].id, id);
        assert_eq!(files[0].downloaded_at, Some(12));
        assert_eq!(files[0].local_path.as_deref(), file.to_str());
        let mut filter = AttachmentFilter {
            account_id: Some("a".into()),
            downloaded_only: Some(true),
            search: Some("test.pdf".into()),
            file_kind: Some(AttachmentFileKind::Document),
            limit: Some(1),
            offset: Some(0),
        };
        assert_eq!(db.list_attachments(&filter)?.len(), 1);
        filter.offset = Some(1);
        assert!(db.list_attachments(&filter)?.is_empty());
        filter.offset = None;
        filter.file_kind = Some(AttachmentFileKind::Video);
        assert!(db.list_attachments(&filter)?.is_empty());
        db.clear_account_messages("a")?;
        let record = db.get_attachment_record(id)?.unwrap();
        assert!(record.summary.message_id.is_none());
        assert_eq!(record.summary.message_subject.as_deref(), Some("Refreshed"));
        assert_eq!(
            (
                record.message_folder,
                record.message_uid_validity,
                record.message_uid
            ),
            (FolderKind::Inbox, 1, 5)
        );
        // This account has no usable password. Any attempt to use the network would fail.
        assert_eq!(
            download_attachment(&service, id, dir.path())
                .await?
                .downloaded_at,
            Some(12)
        );
        let stats = db.get_attachment_cache_stats(None)?;
        assert_eq!(
            (
                stats.total_count,
                stats.downloaded_count,
                stats.downloaded_bytes
            ),
            (2, 1, 4)
        );
        assert_eq!(clear_local_attachment_cache(&db, Some("b"))?, 0);
        assert_eq!(delete_local_attachment_file(&db, id)?, 4);
        assert!(!file.exists());
        assert_eq!(delete_local_attachment_file(&db, id)?, 0);
        assert!(db
            .get_attachment_record(id)?
            .unwrap()
            .summary
            .local_path
            .is_none());
        std::fs::write(&file, b"actual bytes")?;
        db.mark_attachment_downloaded(id, file.to_str().unwrap(), 13)?;
        assert_eq!(clear_local_attachment_cache(&db, None)?, 12);
        assert!(!file.exists());
        assert_eq!(db.get_attachment_cache_stats(None)?.downloaded_count, 0);
        db.delete_account("a")?;
        assert!(db.get_attachment_record(id)?.is_none());
        Ok(())
    }

    #[test]
    fn schema_and_reopen() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("mail.db");
        Database::open(&path, Arc::new(MemoryVault))?.insert_account(&record("a"))?;
        let db = Database::open(&path, Arc::new(MemoryVault))?;
        assert!(db.get_account("a")?.is_some());
        let conn = db.lock()?;
        assert_eq!(
            conn.query_row("PRAGMA journal_mode", [], |r| r.get::<_, String>(0))?,
            "wal"
        );
        for (sql,expected) in [("PRAGMA foreign_keys",1),("PRAGMA busy_timeout",5000),
            ("SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN ('accounts','messages','settings')",3)] {
            assert_eq!(conn.query_row(sql,[],|r|r.get::<_,i32>(0))?,expected);
        }
        Ok(())
    }

    #[test]
    fn account_crud_and_cascade() -> AppResult<()> {
        let db = database()?;
        assert_eq!(db.list_account_records()?.len(), 2);
        let mut a = db.get_account("a")?.unwrap();
        a.label = "Work".into();
        db.update_account(&a)?;
        db.update_account_error("a", Some("error"))?;
        assert_eq!(
            db.get_account("a")?.unwrap().last_error.as_deref(),
            Some("error")
        );
        db.update_account_sync_state("a", 2, 42, 123)?;
        let a = db.get_account("a")?.unwrap();
        assert_eq!(a.label, "Work");
        assert_eq!(
            (a.uid_validity, a.last_uid, a.last_sync_at, a.last_error),
            (Some(2), Some(42), Some(123), None)
        );
        db.upsert_messages(&[message("a", 1)])?;
        db.delete_account("a")?;
        assert!(db.get_account("a")?.is_none() && db.get_message_detail("a1")?.is_none());
        Ok(())
    }

    #[test]
    fn upsert_preserves_read_state_and_aggregates() -> AppResult<()> {
        let db = database()?;
        let mut m = message("a", 1);
        assert_eq!(db.upsert_messages(&[m.clone(), m.clone()])?, ["a1"]);
        db.mark_message_read("a1", true)?;
        m.id = "replacement".into();
        m.subject = "refreshed".into();
        m.otp_code = Some("123456".into());
        assert_eq!(db.upsert_messages(&[m.clone(), message("a", 2)])?, ["a2"]);
        let detail = db.get_message_detail("a1")?.unwrap();
        assert!(detail.summary.is_read_local && detail.summary.has_html);
        assert_eq!(detail.summary.subject, "refreshed");
        assert_eq!(detail.html_body, m.html_body);
        let accounts = db.list_account_summaries()?;
        let a = &accounts[0];
        assert_eq!((a.message_count, a.unread_count, a.otp_count), (2, 1, 1));
        assert_eq!(accounts[1].unread_count, 0);
        m.uid_validity = 2;
        assert_eq!(db.upsert_messages(&[m])?, ["replacement"]);
        Ok(())
    }

    #[test]
    fn failed_batch_is_atomic() -> AppResult<()> {
        let db = database()?;
        assert!(db
            .upsert_messages(&[message("a", 1), message("missing", 2)])
            .is_err());
        assert!(db.list_messages(&MessageFilter::default())?.is_empty());
        Ok(())
    }

    #[test]
    fn search_and_filters() -> AppResult<()> {
        let db = database()?;
        let mut m = message("a", 1);
        m.otp_code = Some("987654".into());
        db.upsert_messages(&[m, message("b", 2)])?;
        let mut filter = MessageFilter::default();
        assert_eq!(db.list_messages(&filter)?[0].id, "b2");
        filter.otp_only = Some(true);
        assert_eq!(db.list_messages(&filter)?.len(), 1);
        filter.account_id = Some("b".into());
        assert!(db.list_messages(&filter)?.is_empty());
        filter.account_id = Some("a".into());
        for term in ["HELLO", "sender", "ADDR@", "preVIEW", r"50%_\SALE", "9876"] {
            filter.search = Some(term.into());
            assert_eq!(db.list_messages(&filter)?[0].id, "a1");
        }
        for term in ["H_llo", "P%w"] {
            filter.search = Some(term.into());
            assert!(db.list_messages(&filter)?.is_empty());
        }
        Ok(())
    }

    #[test]
    fn prune_and_read_scope() -> AppResult<()> {
        let db = database()?;
        db.upsert_messages(&[message("a", 1), message("a", 3), message("b", 2)])?;
        db.mark_all_read(Some("a"))?;
        assert_eq!(db.list_account_summaries()?[1].unread_count, 1);
        db.mark_all_read(None)?;
        assert!(db
            .list_messages(&MessageFilter::default())?
            .iter()
            .all(|m| m.is_read_local));
        assert_eq!(db.prune_account_messages("a", 1)?, 1);
        assert!(db.get_message_detail("a3")?.is_some());
        assert_eq!(db.clear_account_messages("a")?, 1);
        assert!(db.get_message_detail("b2")?.is_some());
        Ok(())
    }

    #[test]
    fn settings_clamps() -> AppResult<()> {
        let db = database()?;
        assert_eq!(db.get_settings_view()?.poll_interval_sec, 30);
        for (poll, max, expected) in [(1, 999, (15, 200)), (9999, 1, (3600, 10))] {
            let input = serde_json::from_value(
                serde_json::json!({"pollIntervalSec":poll,"maxMessagesPerAccount":max}),
            )?;
            let view = db.update_settings(&input)?;
            assert_eq!(
                (view.poll_interval_sec, view.max_messages_per_account),
                expected
            );
        }
        Ok(())
    }

    #[test]
    fn secrets_never_reach_plaintext_columns() -> AppResult<()> {
        let db = database()?;
        let password = "secret-password-123!";
        assert!(db.update_account_secret("a", password).is_err());
        let sealed = seal_json(
            &MemoryVault,
            &AccountSecret::Password {
                password: password.into(),
            },
        )?;
        db.update_account_secret("a", &sealed)?;
        assert_eq!(db.get_account("a")?.unwrap().secret_dpapi_b64, sealed);
        let public = serde_json::to_string(&db.list_account_summaries()?)?;
        assert!(!public.contains(&sealed) && !public.contains(password));
        let mut input: UpdateSettingsInput =
            serde_json::from_value(serde_json::json!({"proxyPassword":password}))?;
        assert!(db.update_settings(&input)?.proxy_has_password);
        let (json, blob): (String, String) = db.lock()?.query_row(
            "SELECT view_json,proxy_password_dpapi_b64 FROM settings",
            [],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )?;
        assert!(!json.contains(password) && !blob.contains(password));
        assert_eq!(MemoryVault.unseal(&blob)?, password.as_bytes());
        input.proxy_password = None;
        db.update_settings(&input)?;
        assert_eq!(db.get_proxy_config()?.password.as_deref(), Some(password));
        input.proxy_password = Some(String::new());
        assert!(!db.update_settings(&input)?.proxy_has_password);
        assert!(db.get_proxy_config()?.password.is_none());
        Ok(())
    }

    #[test]
    fn mobile_settings_and_secret_rotation() -> AppResult<()> {
        let db = Database::open_with_options(
            Path::new(":memory:"),
            Arc::new(MemoryVault),
            DbOptions {
                mobile_low_memory: true,
            },
        )?;
        for (name, value) in [
            ("cache_size", -2000),
            ("wal_autocheckpoint", 200),
            ("temp_store", 2),
        ] {
            let actual: i64 = db.lock()?.pragma_query_value(None, name, |r| r.get(0))?;
            assert_eq!(actual, value);
        }
        let key = db.ensure_push_e2ee_key()?;
        assert_eq!(db.ensure_push_e2ee_key()?, key);
        let view = db.update_settings(&UpdateSettingsInput {
            push_relay_token: Some("secret-token".into()),
            ..Default::default()
        })?;
        assert!(view.push_relay_has_token && view.push_e2ee_has_key && view.push_e2ee_enabled);
        let json: String = db
            .lock()?
            .query_row("SELECT view_json FROM settings", [], |r| r.get(0))?;
        assert!(!json.contains(&key) && !json.contains("secret-token"));
        assert_ne!(db.regenerate_push_e2ee_key()?, key);
        assert_eq!(
            db.get_push_runtime_config()?.token.as_deref(),
            Some("secret-token")
        );
        let view = db.update_settings(&UpdateSettingsInput {
            push_relay_token: Some(String::new()),
            push_e2ee_key_b64: Some(String::new()),
            ..Default::default()
        })?;
        assert!(!view.push_relay_has_token && !view.push_e2ee_has_key);
        Ok(())
    }
    #[test]
    fn muted_push_does_not_consume_a_notification() -> AppResult<()> {
        use crate::push::{open_and_dedup_push_message, seal_push_payload, PushOtpPayload};
        let db = database()?;
        let mut account = db.get_account("a")?.unwrap();
        account.notify_enabled = false;
        db.update_account(&account)?;
        let otp = PushOtpPayload {
            event_id: "event".into(),
            account_id: "a".into(),
            account_label: "A".into(),
            account_color: "#fff".into(),
            from_name: "test".into(),
            subject: "test".into(),
            otp_code: "123456".into(),
            message_id: None,
            uid_validity: 1,
            uid: 2,
            date_ts: 3,
        };
        let raw = serde_json::to_string(&seal_push_payload(&db.ensure_push_e2ee_key()?, &otp)?)?;
        assert!(open_and_dedup_push_message(&db, &raw, 1)?.is_none());
        account.notify_enabled = true;
        db.update_account(&account)?;
        assert_eq!(open_and_dedup_push_message(&db, &raw, 2)?, Some(otp));
        Ok(())
    }

    #[test]
    fn migrates_v2_without_is_starred_and_preserves_sealed_secrets() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("mail_v2.db");
        let sealed = seal_json(
            &MemoryVault,
            &AccountSecret::Password {
                password: "app-password-v2".into(),
            },
        )?;
        {
            let db = Database::open(&path, Arc::new(MemoryVault))?;
            let mut a = record("acct_v2");
            a.secret_dpapi_b64 = sealed.clone();
            db.insert_account(&a)?;
            db.upsert_messages(&[message("acct_v2", 10)])?;
            db.mark_message_read("acct_v210", true)?;
            // Simulate a V2 database that already has folder/category/has_action_link but lacks is_starred.
            db.lock()?.execute_batch(
                "DROP INDEX IF EXISTS messages_starred;
                DROP INDEX IF EXISTS messages_unread;
                ALTER TABLE messages DROP COLUMN is_starred;",
            )?;
        }
        let db = Database::open(&path, Arc::new(MemoryVault))?;
        let acct = db.get_account("acct_v2")?.unwrap();
        assert_eq!(acct.secret_dpapi_b64, sealed);
        let detail = db.get_message_detail("acct_v210")?.unwrap();
        assert!(detail.summary.is_read_local);
        assert!(!detail.summary.is_starred);
        db.mark_message_starred("acct_v210", true)?;
        assert!(
            db.get_message_detail("acct_v210")?
                .unwrap()
                .summary
                .is_starred
        );
        Ok(())
    }

    #[test]
    fn starred_prune_protection_and_upsert_preservation() -> AppResult<()> {
        let db = database()?;
        let msgs: Vec<_> = (1..=5).map(|uid| message("a", uid)).collect();
        assert_eq!(db.upsert_messages(&msgs)?.len(), 5);

        // Star the oldest two messages (uid 1 and 2) and mark uid 1 as read.
        db.mark_message_starred("a1", true)?;
        db.mark_message_starred("a2", true)?;
        db.mark_message_read("a1", true)?;

        // Prune Inbox keeping 2 unstarred messages: uid 3 should be pruned, uid 4 & 5 + starred uid 1 & 2 remain.
        let pruned = db.prune_account_folder_messages("a", FolderKind::Inbox, 2)?;
        assert_eq!(pruned, 1);

        let remaining = db.list_messages(&MessageFilter {
            account_id: Some("a".into()),
            folder: Some(FolderKind::Inbox),
            ..Default::default()
        })?;
        let remaining_ids: Vec<_> = remaining.iter().map(|m| m.id.as_str()).collect();
        assert_eq!(remaining_ids, vec!["a5", "a4", "a2", "a1"]);

        // Re-upserting existing messages must preserve both is_read_local and is_starred.
        let mut refreshed = message("a", 1);
        refreshed.id = "different-id".into();
        refreshed.subject = "Updated Subject".into();
        assert!(db.upsert_messages(&[refreshed])?.is_empty());
        let detail = db.get_message_detail("a1")?.unwrap();
        assert_eq!(detail.summary.subject, "Updated Subject");
        assert!(detail.summary.is_read_local);
        assert!(detail.summary.is_starred);

        // UIDVALIDITY reset clear_account_folder_messages also protects starred messages.
        assert_eq!(db.clear_account_folder_messages("a", FolderKind::Inbox)?, 2);
        let after_clear = db.list_messages(&MessageFilter {
            account_id: Some("a".into()),
            folder: Some(FolderKind::Inbox),
            ..Default::default()
        })?;
        let after_clear_ids: Vec<_> = after_clear.iter().map(|m| m.id.as_str()).collect();
        assert_eq!(after_clear_ids, vec!["a2", "a1"]);
        Ok(())
    }

    #[test]
    fn cross_folder_quick_views_trash_and_scoped_counts() -> AppResult<()> {
        let db = Database::open_in_memory(Arc::new(MemoryVault))?;
        let netease = [ProviderKind::Netease163, ProviderKind::Netease126];
        for (id, provider) in [
            ("n163", ProviderKind::Netease163),
            ("n126", ProviderKind::Netease126),
            ("gmail", ProviderKind::Gmail),
            ("qq", ProviderKind::Qq),
        ] {
            db.insert_account(&AccountRecord {
                provider,
                ..record(id)
            })?;
        }

        // Same UID (42) in Inbox vs Trash on n163 must coexist without collision.
        let mut inbox_163 = message("n163", 42);
        inbox_163.id = "n163:inbox:42".into();
        inbox_163.folder = FolderKind::Inbox;
        let mut trash_163 = message("n163", 42);
        trash_163.id = "n163:trash:42".into();
        trash_163.folder = FolderKind::Trash;
        let mut junk_126 = message("n126", 10);
        junk_126.id = "n126:junk:10".into();
        junk_126.folder = FolderKind::Junk;
        let mut sent_126 = message("n126", 11);
        sent_126.id = "n126:sent:11".into();
        sent_126.folder = FolderKind::Sent;
        let mut gmail_trash = message("gmail", 7);
        gmail_trash.id = "gmail:trash:7".into();
        gmail_trash.folder = FolderKind::Trash;
        let mut qq_inbox = message("qq", 8);
        qq_inbox.id = "qq:inbox:8".into();
        qq_inbox.folder = FolderKind::Inbox;

        assert_eq!(
            db.upsert_messages(&[
                inbox_163,
                trash_163,
                junk_126,
                sent_126,
                gmail_trash,
                qq_inbox,
            ])?
            .len(),
            6
        );

        // Mark sent_126 as read, star inbox_163 + trash_163 + gmail_trash.
        db.mark_message_read("n126:sent:11", true)?;
        db.mark_message_starred("n163:inbox:42", true)?;
        db.mark_message_starred("n163:trash:42", true)?;
        db.mark_message_starred("gmail:trash:7", true)?;

        // Global counts across all accounts.
        let all_counts = db.get_folder_counts(None, None)?;
        assert_eq!(all_counts.inbox, 2);
        assert_eq!(all_counts.inbox_unread, 2);
        assert_eq!(all_counts.junk, 1);
        assert_eq!(all_counts.junk_unread, 1);
        assert_eq!(all_counts.sent, 1);
        assert_eq!(all_counts.drafts, 0);
        assert_eq!(all_counts.trash, 2);
        assert_eq!(all_counts.trash_unread, 2);
        assert_eq!(all_counts.all_unread, 5);
        assert_eq!(all_counts.starred, 3);

        // Provider group (163 + 126) counts exclude Gmail and QQ.
        let netease_counts = db.get_folder_counts(None, Some(&netease))?;
        assert_eq!(netease_counts.inbox, 1);
        assert_eq!(netease_counts.inbox_unread, 1);
        assert_eq!(netease_counts.junk, 1);
        assert_eq!(netease_counts.junk_unread, 1);
        assert_eq!(netease_counts.sent, 1);
        assert_eq!(netease_counts.trash, 1);
        assert_eq!(netease_counts.trash_unread, 1);
        assert_eq!(netease_counts.all_unread, 3);
        assert_eq!(netease_counts.starred, 2);

        // Cross-folder All Unread quick view scoped to 163+126.
        let netease_unread = db.list_messages(&MessageFilter {
            providers: Some(netease.to_vec()),
            folder: None,
            unread_only: Some(true),
            ..Default::default()
        })?;
        assert_eq!(netease_unread.len(), 3);
        assert!(netease_unread
            .iter()
            .all(|m| netease.contains(&m.provider) && !m.is_read_local));

        // Cross-folder Starred quick view scoped to 163+126.
        let netease_starred = db.list_messages(&MessageFilter {
            providers: Some(netease.to_vec()),
            folder: None,
            starred_only: Some(true),
            ..Default::default()
        })?;
        assert_eq!(netease_starred.len(), 2);
        assert!(netease_starred
            .iter()
            .all(|m| netease.contains(&m.provider) && m.is_starred));

        // Folder-scoped Trash view on n163 returns only the Trash copy of UID 42.
        let trash_list = db.list_messages(&MessageFilter {
            account_id: Some("n163".into()),
            folder: Some(FolderKind::Trash),
            ..Default::default()
        })?;
        assert_eq!(trash_list.len(), 1);
        assert_eq!(trash_list[0].id, "n163:trash:42");
        assert_eq!(trash_list[0].folder, FolderKind::Trash);
        assert!(trash_list[0].is_starred);
        Ok(())
    }

    #[test]
    fn accent_color_legacy_default_persist_and_validation() -> AppResult<()> {
        let db = database()?;

        // Existing settings.view_json without "accentColor" deserializes to "graphite".
        let mut json = serde_json::to_value(AppSettingsView::default())?;
        json.as_object_mut().unwrap().remove("accentColor");
        db.lock()?
            .execute("UPDATE settings SET view_json=?1", [json.to_string()])?;
        assert_eq!(db.get_settings_view()?.accent_color, DEFAULT_ACCENT_COLOR);

        // Updating to preset "sage" persists across reads.
        let updated = db.update_settings(&UpdateSettingsInput {
            accent_color: Some("sage".into()),
            ..Default::default()
        })?;
        assert_eq!(updated.accent_color, "sage");
        assert_eq!(db.get_settings_view()?.accent_color, "sage");

        // Updating to custom "#3A7D5C" normalizes to "#3a7d5c" and persists.
        let updated = db.update_settings(&UpdateSettingsInput {
            accent_color: Some("#3A7D5C".into()),
            ..Default::default()
        })?;
        assert_eq!(updated.accent_color, "#3a7d5c");
        assert_eq!(db.get_settings_view()?.accent_color, "#3a7d5c");

        // Invalid accent strings return AppError::Validation and leave stored settings unchanged.
        for invalid in ["#fff", "red", "#gggggg", "javascript:x"] {
            let err = db
                .update_settings(&UpdateSettingsInput {
                    theme: Some(ThemeMode::Dark),
                    accent_color: Some(invalid.into()),
                    ..Default::default()
                })
                .unwrap_err();
            assert!(matches!(err, AppError::Validation(_)));
            let current = db.get_settings_view()?;
            assert_eq!(current.accent_color, "#3a7d5c");
            assert_eq!(current.theme, ThemeMode::System);
        }

        // Updating to "" resets to "graphite" and persists.
        let reset = db.update_settings(&UpdateSettingsInput {
            accent_color: Some(String::new()),
            ..Default::default()
        })?;
        assert_eq!(reset.accent_color, DEFAULT_ACCENT_COLOR);
        assert_eq!(db.get_settings_view()?.accent_color, DEFAULT_ACCENT_COLOR);

        Ok(())
    }

    #[test]
    fn alias_domains_legacy_default_persist_and_validation() -> AppResult<()> {
        let db = database()?;

        // Existing settings.view_json without "aliasDomains" deserializes to [].
        let mut json = serde_json::to_value(AppSettingsView::default())?;
        json.as_object_mut().unwrap().remove("aliasDomains");
        db.lock()?
            .execute("UPDATE settings SET view_json=?1", [json.to_string()])?;
        assert!(db.get_settings_view()?.alias_domains.is_empty());

        // Valid domains normalize, deduplicate, and persist.
        let updated = db.update_settings(&UpdateSettingsInput {
            alias_domains: Some(vec![
                " @MyDomain.COM ".into(),
                "work.dev".into(),
                "mydomain.com".into(),
            ]),
            ..Default::default()
        })?;
        assert_eq!(updated.alias_domains, vec!["mydomain.com", "work.dev"]);
        assert_eq!(
            db.get_settings_view()?.alias_domains,
            vec!["mydomain.com", "work.dev"]
        );

        // Invalid domain returns Validation error and leaves stored settings unchanged.
        let err = db
            .update_settings(&UpdateSettingsInput {
                alias_domains: Some(vec!["bad_domain".into()]),
                ..Default::default()
            })
            .unwrap_err();
        assert!(matches!(err, AppError::Validation(_)));
        assert_eq!(
            db.get_settings_view()?.alias_domains,
            vec!["mydomain.com", "work.dev"]
        );

        // Clearing to empty vec persists.
        let cleared = db.update_settings(&UpdateSettingsInput {
            alias_domains: Some(vec![]),
            ..Default::default()
        })?;
        assert!(cleared.alias_domains.is_empty());
        assert!(db.get_settings_view()?.alias_domains.is_empty());
        Ok(())
    }

    #[test]
    fn list_messages_returns_and_searches_to_raw() -> AppResult<()> {
        let db = database()?;
        let mut alias_msg = message("a", 1);
        alias_msg.to_raw = "openai@mydomain.com".into();
        let mut plain_msg = message("b", 2);
        plain_msg.to_raw = "b@example.org".into();
        db.upsert_messages(&[alias_msg, plain_msg])?;

        let all = db.list_messages(&MessageFilter::default())?;
        assert_eq!(all.len(), 2);
        let found_alias = all.iter().find(|m| m.id == "a1").unwrap();
        assert_eq!(found_alias.to_raw, "openai@mydomain.com");

        for term in ["openai@mydomain.com", "MYDOMAIN.COM", "openai@"] {
            let matches = db.list_messages(&MessageFilter {
                search: Some(term.into()),
                ..Default::default()
            })?;
            assert_eq!(matches.len(), 1, "expected 1 match for {term:?}");
            assert_eq!(matches[0].id, "a1");
            assert_eq!(matches[0].to_raw, "openai@mydomain.com");
        }
        Ok(())
    }

    #[test]
    fn remote_images_and_new_mail_notification_legacy_defaults_and_persistence() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("settings_v3.db");
        {
            let db = Database::open(&path, Arc::new(MemoryVault))?;
            let fresh = db.get_settings_view()?;
            assert!(fresh.auto_load_remote_images);
            assert!(fresh.notify_on_new_mail);
            assert_eq!(fresh.poll_interval_sec, 30);

            // Simulate a legacy DB row missing autoLoadRemoteImages and notifyOnNewMail.
            let mut json = serde_json::to_value(AppSettingsView::default())?;
            json.as_object_mut().unwrap().remove("autoLoadRemoteImages");
            json.as_object_mut().unwrap().remove("notifyOnNewMail");
            db.lock()?
                .execute("UPDATE settings SET view_json=?1", [json.to_string()])?;

            let migrated = db.get_settings_view()?;
            assert!(migrated.auto_load_remote_images);
            assert!(migrated.notify_on_new_mail);

            // Toggle both to false and verify persistence across DB reopen.
            let updated = db.update_settings(&UpdateSettingsInput {
                auto_load_remote_images: Some(false),
                notify_on_new_mail: Some(false),
                ..Default::default()
            })?;
            assert!(!updated.auto_load_remote_images);
            assert!(!updated.notify_on_new_mail);
        }

        let reopened = Database::open(&path, Arc::new(MemoryVault))?;
        let persisted = reopened.get_settings_view()?;
        assert!(!persisted.auto_load_remote_images);
        assert!(!persisted.notify_on_new_mail);

        // Toggle back selectively: only notify_on_new_mail -> true, auto_load_remote_images stays false.
        let partial = reopened.update_settings(&UpdateSettingsInput {
            notify_on_new_mail: Some(true),
            ..Default::default()
        })?;
        assert!(!partial.auto_load_remote_images);
        assert!(partial.notify_on_new_mail);
        Ok(())
    }

    #[test]
    fn smtp_columns_and_delete_local_message_cleanup() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let db_path = dir.path().join("smtp_delete.db");
        let cached_file = dir.path().join("cached_att.pdf");
        std::fs::write(&cached_file, b"pdf-bytes")?;

        {
            let db = Database::open(&db_path, Arc::new(MemoryVault))?;
            let mut acc = record("smtp1");
            acc.smtp_host = Some("smtp.custom.org".into());
            acc.smtp_port = Some(587);
            db.insert_account(&acc)?;

            let loaded = db.get_account("smtp1")?.unwrap();
            assert_eq!(loaded.smtp_host.as_deref(), Some("smtp.custom.org"));
            assert_eq!(loaded.smtp_port, Some(587));

            let summaries = db.list_account_summaries()?;
            assert_eq!(summaries[0].smtp_host.as_deref(), Some("smtp.custom.org"));
            assert_eq!(summaries[0].smtp_port, Some(587));

            let mut msg = message("smtp1", 77);
            msg.id = "smtp1:inbox:1:77".into();
            msg.attachments = vec![crate::mail::parser::ParsedAttachment {
                part_index: 0,
                filename: "doc.pdf".into(),
                mime_type: "application/pdf".into(),
                file_kind: AttachmentFileKind::Document,
                size_bytes: 9,
            }];
            db.upsert_messages(&[msg])?;
            let atts = db.list_message_attachments("smtp1:inbox:1:77")?;
            assert_eq!(atts.len(), 1);
            db.mark_attachment_downloaded(
                &atts[0].id,
                cached_file.to_str().unwrap(),
                1_700_000_000,
            )?;

            let info = db.get_message_delete_info("smtp1:inbox:1:77")?.unwrap();
            assert_eq!(info.account_id, "smtp1");
            assert_eq!(info.folder, FolderKind::Inbox);
            assert_eq!(info.uid, 77);
            assert_eq!(info.uid_validity, 1);

            db.delete_local_message("smtp1:inbox:1:77")?;
            assert!(db.get_message_delete_info("smtp1:inbox:1:77")?.is_none());
            assert!(db.list_message_attachments("smtp1:inbox:1:77")?.is_empty());
            assert!(!cached_file.exists());
            assert!(matches!(
                db.delete_local_message("smtp1:inbox:1:77"),
                Err(AppError::NotFound(_))
            ));
        }
        Ok(())
    }

    #[test]
    fn legacy_settings_migration_upgrades_60s_poll_once_and_preserves_explicit_60s() -> AppResult<()>
    {
        let dir = tempfile::tempdir()?;

        // Case 1: Legacy DB with pollIntervalSec=60 and notifyOnNewMail=true
        let path1 = dir.path().join("legacy_true.db");
        {
            let db = Database::open(&path1, Arc::new(MemoryVault))?;
            let mut json = serde_json::to_value(AppSettingsView::default())?;
            let obj = json.as_object_mut().unwrap();
            obj.remove("notificationMode");
            obj.remove("vipSenders");
            obj.remove("mutedSenders");
            obj.insert("pollIntervalSec".into(), serde_json::json!(60));
            obj.insert("notifyOnNewMail".into(), serde_json::json!(true));
            db.lock()?
                .execute("UPDATE settings SET view_json=?1 WHERE id=1", [json.to_string()])?;
        }
        {
            let db = Database::open(&path1, Arc::new(MemoryVault))?;
            let view = db.get_settings_view()?;
            assert_eq!(view.poll_interval_sec, 30);
            assert_eq!(view.notification_mode, NotificationMode::SmartImportant);
            assert!(view.notify_on_new_mail);
            // User explicitly sets pollIntervalSec back to 60 after migration.
            let updated = db.update_settings(&UpdateSettingsInput {
                poll_interval_sec: Some(60),
                ..Default::default()
            })?;
            assert_eq!(updated.poll_interval_sec, 60);
        }
        {
            // Re-opening must preserve user's explicit 60s setting.
            let db = Database::open(&path1, Arc::new(MemoryVault))?;
            let view = db.get_settings_view()?;
            assert_eq!(view.poll_interval_sec, 60);
            assert_eq!(view.notification_mode, NotificationMode::SmartImportant);
        }

        // Case 2: Legacy DB with pollIntervalSec=60 and notifyOnNewMail=false
        let path2 = dir.path().join("legacy_false.db");
        {
            let db = Database::open(&path2, Arc::new(MemoryVault))?;
            let mut json = serde_json::to_value(AppSettingsView::default())?;
            let obj = json.as_object_mut().unwrap();
            obj.remove("notificationMode");
            obj.insert("pollIntervalSec".into(), serde_json::json!(60));
            obj.insert("notifyOnNewMail".into(), serde_json::json!(false));
            db.lock()?
                .execute("UPDATE settings SET view_json=?1 WHERE id=1", [json.to_string()])?;
        }
        {
            let db = Database::open(&path2, Arc::new(MemoryVault))?;
            let view = db.get_settings_view()?;
            assert_eq!(view.poll_interval_sec, 30);
            assert_eq!(view.notification_mode, NotificationMode::OtpOnly);
            assert!(!view.notify_on_new_mail);
        }
        Ok(())
    }

    #[test]
    fn notification_mode_syncs_with_notify_flag_and_validates_sender_rules() -> AppResult<()> {
        let db = database()?;

        let view = db.update_settings(&UpdateSettingsInput {
            notification_mode: Some(NotificationMode::OtpOnly),
            vip_senders: Some(vec!["Boss@Corp.COM".into(), "bank.com".into()]),
            muted_senders: Some(vec!["@Promo.Shop.IO".into(), "ads@example.com".into()]),
            ..Default::default()
        })?;
        assert_eq!(view.notification_mode, NotificationMode::OtpOnly);
        assert!(!view.notify_on_new_mail);
        assert_eq!(view.vip_senders, vec!["boss@corp.com", "@bank.com"]);
        assert_eq!(view.muted_senders, vec!["@promo.shop.io", "ads@example.com"]);

        // Switching to All re-enables notify_on_new_mail.
        let view = db.update_settings(&UpdateSettingsInput {
            notification_mode: Some(NotificationMode::All),
            ..Default::default()
        })?;
        assert_eq!(view.notification_mode, NotificationMode::All);
        assert!(view.notify_on_new_mail);

        // Invalid sender rule rolls back without mutating stored settings.
        assert!(matches!(
            db.update_settings(&UpdateSettingsInput {
                notification_mode: Some(NotificationMode::SmartImportant),
                vip_senders: Some(vec!["not_a_valid_rule".into()]),
                ..Default::default()
            }),
            Err(AppError::Validation(_))
        ));
        let unchanged = db.get_settings_view()?;
        assert_eq!(unchanged.notification_mode, NotificationMode::All);
        assert_eq!(unchanged.vip_senders, vec!["boss@corp.com", "@bank.com"]);
        Ok(())
    }

    #[test]
    fn trashed_origins_record_lookup_prune_and_delete() -> AppResult<()> {
        let db = database()?;
        db.insert_account(&record("a1"))?;

        let mid_key = make_trash_origin_key(
            Some("  <msg-1@example.com> "),
            "Alice@Example.com",
            "Hello",
            1_700_000_000,
        );
        assert_eq!(mid_key, "mid:<msg-1@example.com>");

        let meta_key =
            make_trash_origin_key(Some("   "), " Alice@Example.com ", "  Hello World ", 1_700_000_001);
        assert_eq!(meta_key, "meta:alice@example.com|1700000001|Hello World");

        let now = 1_700_000_000;
        // Trash folder itself must never be recorded as an origin.
        db.record_trashed_origin("a1", &mid_key, FolderKind::Trash, now)?;
        assert_eq!(db.take_trashed_origin("a1", &mid_key)?, None);

        // Record Junk origin, verify non-destructive read via take_trashed_origin.
        db.record_trashed_origin("a1", &mid_key, FolderKind::Junk, now)?;
        assert_eq!(db.take_trashed_origin("a1", &mid_key)?, Some(FolderKind::Junk));
        assert_eq!(db.take_trashed_origin("a1", &mid_key)?, Some(FolderKind::Junk));

        // Recording another entry >90 days later prunes the expired origin.
        let future = now + 91 * 86400;
        db.record_trashed_origin("a1", &meta_key, FolderKind::Sent, future)?;
        assert_eq!(db.take_trashed_origin("a1", &mid_key)?, None);
        assert_eq!(db.take_trashed_origin("a1", &meta_key)?, Some(FolderKind::Sent));

        // Explicit deletion removes the origin record.
        db.delete_trashed_origin("a1", &meta_key)?;
        assert_eq!(db.take_trashed_origin("a1", &meta_key)?, None);
        Ok(())
    }

    #[test]
    fn clear_account_trash_all_purges_starred_attachments_and_origins_without_touching_inbox(
    ) -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let db_path = dir.path().join("empty_trash.db");
        let inbox_file = dir.path().join("inbox.pdf");
        let trash_file = dir.path().join("trash.pdf");
        let starred_trash_file = dir.path().join("starred_trash.pdf");
        std::fs::write(&inbox_file, b"inbox")?;
        std::fs::write(&trash_file, b"trash")?;
        std::fs::write(&starred_trash_file, b"starred")?;

        let db = Database::open(&db_path, Arc::new(MemoryVault))?;
        db.insert_account(&record("a1"))?;
        db.insert_account(&record("a2"))?;

        let att = |name: &str| crate::mail::parser::ParsedAttachment {
            part_index: 0,
            filename: name.into(),
            mime_type: "application/pdf".into(),
            file_kind: AttachmentFileKind::Document,
            size_bytes: 5,
        };

        let mut inbox_msg = message("a1", 10);
        inbox_msg.id = "a1:inbox:1:10".into();
        inbox_msg.folder = FolderKind::Inbox;
        inbox_msg.attachments = vec![att("inbox.pdf")];

        let mut trash_msg = message("a1", 11);
        trash_msg.id = "a1:trash:1:11".into();
        trash_msg.folder = FolderKind::Trash;
        trash_msg.attachments = vec![att("trash.pdf")];

        let mut starred_trash_msg = message("a1", 12);
        starred_trash_msg.id = "a1:trash:1:12".into();
        starred_trash_msg.folder = FolderKind::Trash;
        starred_trash_msg.attachments = vec![att("starred_trash.pdf")];

        let mut other_trash_msg = message("a2", 20);
        other_trash_msg.id = "a2:trash:1:20".into();
        other_trash_msg.folder = FolderKind::Trash;

        db.upsert_messages(&[inbox_msg, trash_msg, starred_trash_msg, other_trash_msg])?;
        db.mark_message_starred("a1:trash:1:12", true)?;

        for (msg_id, file) in [
            ("a1:inbox:1:10", &inbox_file),
            ("a1:trash:1:11", &trash_file),
            ("a1:trash:1:12", &starred_trash_file),
        ] {
            let atts = db.list_message_attachments(msg_id)?;
            assert_eq!(atts.len(), 1);
            db.mark_attachment_downloaded(&atts[0].id, file.to_str().unwrap(), 1_700_000_000)?;
        }

        db.record_trashed_origin("a1", "mid:a1-trash", FolderKind::Inbox, 1_700_000_000)?;
        db.record_trashed_origin("a2", "mid:a2-trash", FolderKind::Junk, 1_700_000_000)?;

        let deleted = db.clear_account_trash_all("a1")?;
        assert_eq!(deleted, 2);

        // Starred & unstarred Trash rows, attachments, disk files, and origins for a1 are gone.
        assert!(db.get_message_delete_info("a1:trash:1:11")?.is_none());
        assert!(db.get_message_delete_info("a1:trash:1:12")?.is_none());
        assert!(db.list_message_attachments("a1:trash:1:11")?.is_empty());
        assert!(db.list_message_attachments("a1:trash:1:12")?.is_empty());
        assert!(!trash_file.exists());
        assert!(!starred_trash_file.exists());
        assert_eq!(db.take_trashed_origin("a1", "mid:a1-trash")?, None);

        // Inbox message for a1 and Trash for a2 remain intact.
        assert!(db.get_message_delete_info("a1:inbox:1:10")?.is_some());
        assert_eq!(db.list_message_attachments("a1:inbox:1:10")?.len(), 1);
        assert!(inbox_file.exists());
        assert!(db.get_message_delete_info("a2:trash:1:20")?.is_some());
        assert_eq!(
            db.take_trashed_origin("a2", "mid:a2-trash")?,
            Some(FolderKind::Junk)
        );
        Ok(())
    }
}
