use crate::{
    crypto::dpapi,
    error::{AppError, AppResult},
    models::*,
};
use rusqlite::{params, Connection, OptionalExtension, Row};
use std::{
    path::Path,
    sync::{Mutex, MutexGuard},
    time::Duration,
};
use zeroize::Zeroizing;

pub struct Database {
    conn: Mutex<Connection>,
}

#[derive(Debug, Clone)]
pub struct StoredMessageDetail {
    pub summary: MessageSummary,
    pub to_raw: String,
    pub message_id: Option<String>,
    pub text_body: Option<String>,
    pub html_body: Option<String>,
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
CREATE TABLE IF NOT EXISTS messages (
 id TEXT PRIMARY KEY NOT NULL, account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
 uid INTEGER NOT NULL, uid_validity INTEGER NOT NULL, message_id TEXT, subject TEXT NOT NULL,
 from_name TEXT NOT NULL, from_email TEXT NOT NULL, to_raw TEXT NOT NULL, date_ts INTEGER NOT NULL,
 snippet TEXT NOT NULL, text_body TEXT, html_body TEXT, otp_code TEXT, otp_confidence INTEGER NOT NULL,
 fetched_at INTEGER NOT NULL, is_read_local INTEGER NOT NULL DEFAULT 0,
 UNIQUE(account_id,uid_validity,uid)
);
CREATE INDEX IF NOT EXISTS messages_date ON messages(date_ts DESC,id DESC);
CREATE INDEX IF NOT EXISTS messages_account_date ON messages(account_id,date_ts DESC,id DESC);
CREATE INDEX IF NOT EXISTS messages_otp ON messages(date_ts DESC,id DESC) WHERE otp_code IS NOT NULL;
CREATE TABLE IF NOT EXISTS settings (
 id INTEGER PRIMARY KEY CHECK(id=1), view_json TEXT NOT NULL, proxy_password_dpapi_b64 TEXT
);";

fn account(row: &Row<'_>) -> rusqlite::Result<AccountRecord> {
    Ok(AccountRecord {
        id: row.get("id")?,
        provider: ProviderKind::from_str(row.get_ref("provider")?.as_str()?),
        label: row.get("label")?,
        color: row.get("color")?,
        email: row.get("email")?,
        imap_host: row.get("imap_host")?,
        imap_port: row.get("imap_port")?,
        use_tls: row.get("use_tls")?,
        auth_type: AuthType::from_str(row.get_ref("auth_type")?.as_str()?),
        secret_dpapi_b64: row.get("secret_dpapi_b64")?,
        oauth_client_id: row.get("oauth_client_id")?,
        use_proxy: row.get("use_proxy")?,
        uid_validity: row.get("uid_validity")?,
        last_uid: row.get("last_uid")?,
        last_sync_at: row.get("last_sync_at")?,
        last_error: row.get("last_error")?,
        enabled: row.get("enabled")?,
        created_at: row.get("created_at")?,
    })
}

// AccountRecord carries pre-encrypted credentials. Reject accidental plaintext before binding.
fn validate_secret(value: &str) -> AppResult<()> {
    if !value.is_empty() {
        let _secret = Zeroizing::new(dpapi::unprotect_from_base64(value)?);
    }
    Ok(())
}

impl Database {
    pub fn open(path: &Path) -> AppResult<Self> {
        Self::init(Connection::open(path)?)
    }
    pub fn open_in_memory() -> AppResult<Self> {
        Self::init(Connection::open_in_memory()?)
    }

    fn init(mut conn: Connection) -> AppResult<Self> {
        conn.busy_timeout(Duration::from_millis(5000))?;
        conn.execute_batch("PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON;")?;
        let tx = conn.transaction()?;
        tx.execute_batch(SCHEMA)?;
        tx.execute(
            "INSERT OR IGNORE INTO settings(id,view_json) VALUES(1,?1)",
            [serde_json::to_string(&AppSettingsView::default())?],
        )?;
        tx.commit()?;
        Ok(Self {
            conn: Mutex::new(conn),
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
        validate_secret(&a.secret_dpapi_b64)?;
        let sql = if insert {
            "INSERT INTO accounts(id,provider,label,color,email,imap_host,imap_port,use_tls,auth_type,
            secret_dpapi_b64,oauth_client_id,use_proxy,uid_validity,last_uid,last_sync_at,last_error,enabled,created_at)
            VALUES (?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18)"
        } else {
            "UPDATE accounts SET provider=?2,label=?3,color=?4,email=?5,imap_host=?6,imap_port=?7,
            use_tls=?8,auth_type=?9,secret_dpapi_b64=?10,oauth_client_id=?11,use_proxy=?12,uid_validity=?13,
            last_uid=?14,last_sync_at=?15,last_error=?16,enabled=?17,created_at=?18 WHERE id=?1"
        };
        self.modify(
            sql,
            params![
                a.id,
                a.provider.as_str(),
                a.label,
                a.color,
                a.email,
                a.imap_host,
                a.imap_port,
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
                a.created_at
            ],
        )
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
            count(m.otp_code) AS codes FROM accounts a LEFT JOIN messages m ON m.account_id=a.id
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
                use_tls: a.use_tls,
                auth_type: a.auth_type,
                use_proxy: a.use_proxy,
                enabled: a.enabled,
                has_secret,
                oauth_connected: has_secret && a.auth_type == AuthType::OAuth2,
                oauth_client_id: a.oauth_client_id,
                last_sync_at: a.last_sync_at,
                last_error: a.last_error,
                message_count: row.get("total")?,
                unread_count: row.get("unread")?,
                otp_count: row.get("codes")?,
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
        self.modify("UPDATE accounts SET uid_validity=?2,last_uid=?3,last_sync_at=?4,last_error=NULL WHERE id=?1",
            params![id,uid_validity.into(),last_uid.into(),synced_at])
    }

    pub fn update_account_error(&self, id: &str, error: Option<&str>) -> AppResult<()> {
        self.modify(
            "UPDATE accounts SET last_error=?2 WHERE id=?1",
            params![id, error],
        )
    }

    pub fn update_account_secret(&self, id: &str, secret_dpapi_b64: &str) -> AppResult<()> {
        validate_secret(secret_dpapi_b64)?;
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
            // Refresh the existing row in place, retaining its original id and local read flag.
            let mut update = tx.prepare("UPDATE messages SET message_id=?4,subject=?5,from_name=?6,from_email=?7,
                to_raw=?8,date_ts=?9,snippet=?10,text_body=?11,html_body=?12,otp_code=?13,otp_confidence=?14,fetched_at=?15
                WHERE account_id=?1 AND uid_validity=?2 AND uid=?3")?;
            let mut insert = tx.prepare("INSERT INTO messages(account_id,uid_validity,uid,message_id,subject,from_name,
                from_email,to_raw,date_ts,snippet,text_body,html_body,otp_code,otp_confidence,fetched_at,id)
                VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16)")?;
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
                    m.id
                ];
                if update.execute(&args[..15])? == 0 {
                    insert.execute(args)?;
                    inserted.push(m.id.clone());
                }
            }
        }
        tx.commit()?;
        Ok(inserted)
    }

    pub fn prune_account_messages(&self, id: &str, keep: u32) -> AppResult<usize> {
        Ok(self.lock()?.execute(
            "DELETE FROM messages WHERE id IN (SELECT id FROM messages
            WHERE account_id=?1 ORDER BY date_ts DESC,id DESC LIMIT -1 OFFSET ?2)",
            params![id, keep],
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
        let sql = format!(
            r"SELECT {SUMMARY} FROM messages m JOIN accounts a ON a.id=m.account_id
            WHERE (?1 IS NULL OR m.account_id=?1) AND (NOT ?2 OR m.otp_code IS NOT NULL)
            AND (?3 IS NULL OR m.subject LIKE ?3 ESCAPE '\' OR m.from_name LIKE ?3 ESCAPE '\'
            OR m.from_email LIKE ?3 ESCAPE '\' OR m.snippet LIKE ?3 ESCAPE '\'
            OR m.text_body LIKE ?3 ESCAPE '\' OR m.otp_code LIKE ?3 ESCAPE '\')
            ORDER BY m.date_ts DESC,m.id DESC LIMIT ?4 OFFSET ?5"
        );
        let conn = self.lock()?;
        let mut query = conn.prepare(&sql)?;
        let rows = query.query_map(
            params![
                filter.account_id,
                filter.otp_only.unwrap_or(false),
                search,
                filter.limit.map_or(-1, i64::from),
                filter.offset.unwrap_or_default()
            ],
            summary,
        )?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn get_message_detail(&self, id: &str) -> AppResult<Option<StoredMessageDetail>> {
        let sql = format!(
            "SELECT {SUMMARY},m.to_raw,m.message_id,m.text_body,m.html_body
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

    pub fn mark_message_read(&self, id: &str, read: bool) -> AppResult<()> {
        self.modify(
            "UPDATE messages SET is_read_local=?2 WHERE id=?1",
            params![id, read],
        )
    }

    pub fn mark_all_read(&self, account_id: Option<&str>) -> AppResult<()> {
        self.lock()?.execute(
            "UPDATE messages SET is_read_local=1 WHERE ?1 IS NULL OR account_id=?1",
            [account_id],
        )?;
        Ok(())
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
                let bytes = Zeroizing::new(dpapi::unprotect_from_base64(&s)?);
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
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        let (mut view, mut secret) = settings(&tx)?;
        if let Some(value) = &input.proxy_password {
            secret = if value.is_empty() {
                None
            } else {
                Some(dpapi::protect_to_base64(value.as_bytes())?)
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
        view.notify_on_otp = input.notify_on_otp.unwrap_or(view.notify_on_otp);
        view.close_to_tray = input.close_to_tray.unwrap_or(view.close_to_tray);
        tx.execute(
            "UPDATE settings SET view_json=?1,proxy_password_dpapi_b64=?2 WHERE id=1",
            params![serde_json::to_string(&view)?, secret],
        )?;
        tx.commit()?;
        Ok(view)
    }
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

const SUMMARY:&str = "m.id,m.account_id,a.label,a.color,a.email,a.provider,m.uid,m.subject,m.from_name,
    m.from_email,m.date_ts,m.snippet,m.otp_code,m.otp_confidence,m.is_read_local,m.html_body IS NOT NULL AS has_html,m.fetched_at";

fn summary(row: &Row<'_>) -> rusqlite::Result<MessageSummary> {
    Ok(MessageSummary {
        id: row.get("id")?,
        account_id: row.get("account_id")?,
        account_label: row.get("label")?,
        account_color: row.get("color")?,
        account_email: row.get("email")?,
        provider: ProviderKind::from_str(row.get_ref("provider")?.as_str()?),
        uid: row.get("uid")?,
        subject: row.get("subject")?,
        from_name: row.get("from_name")?,
        from_email: row.get("from_email")?,
        date_ts: row.get("date_ts")?,
        snippet: row.get("snippet")?,
        otp_code: row.get("otp_code")?,
        otp_confidence: row.get("otp_confidence")?,
        is_read_local: row.get("is_read_local")?,
        has_html: row.get("has_html")?,
        fetched_at: row.get("fetched_at")?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn record(id: &str) -> AccountRecord {
        AccountRecord {
            id: id.into(),
            provider: ProviderKind::Gmail,
            label: id.into(),
            color: "#000".into(),
            email: format!("{id}@example.org"),
            imap_host: "imap.gmail.com".into(),
            imap_port: 993,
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
            created_at: 1,
        }
    }

    fn message(account: &str, uid: u32) -> NewMessageRecord {
        NewMessageRecord {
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
        let db = Database::open_in_memory()?;
        for id in ["a", "b"] {
            db.insert_account(&record(id))?;
        }
        Ok(db)
    }

    #[test]
    fn schema_and_reopen() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        let path = dir.path().join("mail.db");
        Database::open(&path)?.insert_account(&record("a"))?;
        let db = Database::open(&path)?;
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
        assert_eq!(db.get_settings_view()?.poll_interval_sec, 60);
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

    #[cfg(windows)]
    #[test]
    fn secrets_never_reach_plaintext_columns() -> AppResult<()> {
        let db = database()?;
        let password = "secret-password-123!";
        assert!(db.update_account_secret("a", password).is_err());
        let sealed = dpapi::protect_json(&AccountSecret::Password {
            password: password.into(),
        })?;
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
        assert_eq!(dpapi::unprotect_from_base64(&blob)?, password.as_bytes());
        input.proxy_password = None;
        db.update_settings(&input)?;
        assert_eq!(db.get_proxy_config()?.password.as_deref(), Some(password));
        input.proxy_password = Some(String::new());
        assert!(!db.update_settings(&input)?.proxy_has_password);
        assert!(db.get_proxy_config()?.password.is_none());
        Ok(())
    }
}
