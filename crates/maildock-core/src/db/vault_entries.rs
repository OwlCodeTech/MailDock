use super::*;
use crate::transfer::ExportVaultEntry;
use chrono::Utc;
use uuid::Uuid;

pub(super) const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS account_vault_entries (
    id TEXT PRIMARY KEY NOT NULL,
    account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    entry_kind TEXT NOT NULL DEFAULT 'credential',
    title TEXT NOT NULL,
    secret_sealed_b64 TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS vault_entries_account_updated
    ON account_vault_entries(account_id, updated_at DESC, id DESC);";

const SELECT: &str = "SELECT v.*, a.label, a.color, a.email FROM account_vault_entries v
    JOIN accounts a ON a.id=v.account_id";

fn title(value: &str) -> AppResult<&str> {
    let value = value.trim();
    if value.is_empty() {
        return Err(AppError::Validation("标题不能为空".into()));
    }
    Ok(value)
}

impl Database {
    fn unseal_entry(&self, row: &Row<'_>) -> AppResult<AccountVaultEntry> {
        let secret: VaultEntrySecret = unseal_json(
            self.vault.as_ref(),
            &row.get::<_, String>("secret_sealed_b64")?,
        )?;
        Ok(Self::entry_with_secret(row, secret)?)
    }

    fn entry_with_secret(
        row: &Row<'_>,
        secret: VaultEntrySecret,
    ) -> rusqlite::Result<AccountVaultEntry> {
        Ok(AccountVaultEntry {
            id: row.get("id")?,
            account_id: row.get("account_id")?,
            account_label: row.get("label")?,
            account_color: row.get("color")?,
            account_email: row.get("email")?,
            entry_kind: VaultEntryKind::from_str(row.get_ref("entry_kind")?.as_str()?),
            title: row.get("title")?,
            username: secret.username,
            password: secret.password,
            url: secret.url,
            note: secret.note,
            created_at: row.get("created_at")?,
            updated_at: row.get("updated_at")?,
        })
    }

    fn vault_entry(&self, conn: &Connection, id: &str) -> AppResult<AccountVaultEntry> {
        let mut stmt = conn.prepare(&format!("{SELECT} WHERE v.id=?1"))?;
        let mut rows = stmt.query([id])?;
        self.unseal_entry(
            rows.next()?
                .ok_or_else(|| AppError::NotFound("条目不存在".into()))?,
        )
    }

    pub fn list_vault_entries(
        &self,
        account_id: Option<&str>,
        search: Option<&str>,
    ) -> AppResult<Vec<AccountVaultEntry>> {
        let needle = search.unwrap_or_default().trim().to_lowercase();
        let conn = self.lock()?;
        let mut stmt = conn.prepare(&format!(
            "{SELECT} WHERE (?1 IS NULL OR v.account_id=?1)
            ORDER BY v.updated_at DESC,v.id DESC"
        ))?;
        let mut rows = stmt.query([account_id])?;
        let mut entries = Vec::new();
        while let Some(row) = rows.next()? {
            let v = self.unseal_entry(row)?;
            if needle.is_empty()
                || [
                    v.title.as_str(),
                    v.username.as_deref().unwrap_or_default(),
                    v.url.as_deref().unwrap_or_default(),
                    &v.note,
                    &v.account_label,
                    &v.account_email,
                ]
                .iter()
                .any(|s| s.to_lowercase().contains(&needle))
            {
                entries.push(v);
            }
        }
        Ok(entries)
    }

    // Only the device vault's ciphertext is ever bound to a SQLite statement.
    fn save_vault_entry(
        &self,
        conn: &Connection,
        id: Option<&str>,
        input: CreateVaultEntryInput,
    ) -> AppResult<AccountVaultEntry> {
        let title = title(&input.title)?;
        let secret = VaultEntrySecret {
            username: input.username,
            password: input.password,
            url: input.url,
            note: input.note,
        };
        // Reject broken callbacks before even binding data to SQLite (including the WAL).
        let sealed = {
            let bytes = Zeroizing::new(serde_json::to_vec(&secret)?);
            let sealed = self.vault.seal(&bytes)?;
            if sealed.as_bytes() == bytes.as_slice()
                || Zeroizing::new(self.vault.unseal(&sealed)?).as_slice() != bytes.as_slice()
            {
                return Err(AppError::Crypto("无法验证加密条目".into()));
            }
            sealed
        };
        let now = Utc::now().timestamp();
        let kind = input.entry_kind.as_str();
        let id = if let Some(id) = id {
            conn.execute(
                "UPDATE account_vault_entries SET entry_kind=?1,title=?2,secret_sealed_b64=?3,updated_at=?4
                 WHERE id=?5 AND account_id=?6",
                params![kind, title, sealed, now, id, input.account_id],
            )?;
            id.to_owned()
        } else {
            let id = Uuid::new_v4().to_string();
            conn.execute(
                "INSERT INTO account_vault_entries
                    (id,account_id,entry_kind,title,secret_sealed_b64,created_at,updated_at)
                 VALUES(?1,?2,?3,?4,?5,?6,?6)",
                params![id, input.account_id, kind, title, sealed, now],
            )?;
            id
        };
        Ok(
            conn.query_row(&format!("{SELECT} WHERE v.id=?1"), [id], |row| {
                Self::entry_with_secret(row, secret)
            })?,
        )
    }

    pub fn create_vault_entry(&self, input: CreateVaultEntryInput) -> AppResult<AccountVaultEntry> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        let entry = self.save_vault_entry(&tx, None, input)?;
        tx.commit()?;
        Ok(entry)
    }

    pub fn update_vault_entry(&self, input: UpdateVaultEntryInput) -> AppResult<AccountVaultEntry> {
        let mut conn = self.lock()?;
        let tx = conn.transaction()?;
        let old = self.vault_entry(&tx, &input.id)?;
        // Omitted fields are unchanged. An explicit empty string clears an optional value.
        let patch =
            |new: Option<String>, old: Option<String>| new.or(old).filter(|s| !s.is_empty());
        let entry = self.save_vault_entry(
            &tx,
            Some(&input.id),
            CreateVaultEntryInput {
                account_id: old.account_id,
                entry_kind: input.entry_kind.unwrap_or(old.entry_kind),
                title: input.title.unwrap_or(old.title),
                username: patch(input.username, old.username),
                password: patch(input.password, old.password),
                url: patch(input.url, old.url),
                note: input.note.unwrap_or(old.note),
            },
        )?;
        tx.commit()?;
        Ok(entry)
    }

    pub fn delete_vault_entry(&self, id: &str) -> AppResult<()> {
        self.modify("DELETE FROM account_vault_entries WHERE id=?1", [id])
    }

    pub(super) fn import_vault_entry(
        &self,
        conn: &Connection,
        account_id: &str,
        v: ExportVaultEntry,
        update: bool,
    ) -> AppResult<()> {
        let existing: Option<String> = if update {
            conn.query_row(
                "SELECT id FROM account_vault_entries WHERE account_id=?1 AND entry_kind=?2 AND title=?3
                 ORDER BY updated_at DESC,id DESC LIMIT 1",
                params![account_id, v.entry_kind.as_str(), title(&v.title)?],
                |r| r.get(0),
            ).optional()?
        } else {
            None
        };
        self.save_vault_entry(
            conn,
            existing.as_deref(),
            CreateVaultEntryInput {
                account_id: account_id.to_owned(),
                entry_kind: v.entry_kind,
                title: v.title,
                username: v.username,
                password: v.password,
                url: v.url,
                note: v.note,
            },
        )?;
        Ok(())
    }
}
