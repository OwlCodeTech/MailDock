use super::*;

pub(super) const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS attachments (
    id TEXT PRIMARY KEY NOT NULL,
    message_id TEXT REFERENCES messages(id) ON DELETE SET NULL,
    account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    message_folder TEXT NOT NULL DEFAULT 'inbox',
    message_uid_validity INTEGER NOT NULL DEFAULT 0,
    message_uid INTEGER NOT NULL DEFAULT 0,
    message_subject TEXT,
    part_index INTEGER NOT NULL,
    filename TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    file_kind TEXT NOT NULL,
    size_bytes INTEGER NOT NULL,
    local_path TEXT,
    downloaded_at INTEGER,
    created_at INTEGER NOT NULL,
    UNIQUE(account_id, message_folder, message_uid_validity, message_uid, part_index)
);
CREATE INDEX IF NOT EXISTS attachments_account_created ON attachments(account_id, created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS attachments_message ON attachments(message_id, part_index);
CREATE INDEX IF NOT EXISTS attachments_downloaded ON attachments(downloaded_at DESC, id DESC) WHERE local_path IS NOT NULL;";

pub(super) fn upsert(conn: &Connection, m: &NewMessageRecord) -> AppResult<()> {
    if m.attachments.is_empty() {
        return Ok(());
    }
    // A refresh may have a new proposed message id. Resolve the retained local id by UID.
    let mut stmt = conn.prepare_cached(
        "INSERT INTO attachments
        (id,message_id,account_id,message_folder,message_uid_validity,message_uid,message_subject,
        part_index,filename,mime_type,file_kind,size_bytes,created_at)
        SELECT ?1,id,account_id,folder,uid_validity,uid,subject,?6,?7,?8,?9,?10,date_ts FROM messages
        WHERE account_id=?2 AND folder=?3 AND uid_validity=?4 AND uid=?5
        ON CONFLICT(account_id,message_folder,message_uid_validity,message_uid,part_index)
        DO UPDATE SET message_id=excluded.message_id,message_subject=excluded.message_subject,
        filename=excluded.filename,mime_type=excluded.mime_type,file_kind=excluded.file_kind,size_bytes=excluded.size_bytes",
    )?;
    for part in &m.attachments {
        stmt.execute(params![
            uuid::Uuid::new_v4().simple().to_string(),
            m.account_id,
            m.folder.as_str(),
            m.uid_validity,
            m.uid,
            part.part_index,
            part.filename,
            part.mime_type,
            part.file_kind.as_str(),
            part.size_bytes
        ])?;
    }
    Ok(())
}

#[derive(Debug, Clone)]
pub struct StoredAttachmentRecord {
    pub summary: AttachmentSummary,
    pub message_folder: FolderKind,
    pub message_uid_validity: u32,
    pub message_uid: u32,
}

const SELECT: &str =
    "SELECT f.*,a.label,a.color,a.email FROM attachments f JOIN accounts a ON a.id=f.account_id";

fn attachment(row: &Row<'_>) -> rusqlite::Result<AttachmentSummary> {
    Ok(AttachmentSummary {
        id: row.get("id")?,
        message_id: row.get("message_id")?,
        account_id: row.get("account_id")?,
        account_label: row.get("label")?,
        account_color: row.get("color")?,
        account_email: row.get("email")?,
        message_subject: row.get("message_subject")?,
        part_index: row.get("part_index")?,
        filename: row.get("filename")?,
        mime_type: row.get("mime_type")?,
        file_kind: AttachmentFileKind::from_str(row.get_ref("file_kind")?.as_str()?),
        size_bytes: row.get("size_bytes")?,
        local_path: row.get("local_path")?,
        downloaded_at: row.get("downloaded_at")?,
        created_at: row.get("created_at")?,
    })
}

impl Database {
    pub fn list_attachments(&self, filter: &AttachmentFilter) -> AppResult<Vec<AttachmentSummary>> {
        let mut args = vec![];
        let scope = account_scope(filter.account_id.as_deref(), None, &mut args);
        let mut sql = format!("{SELECT} WHERE 1=1 {scope}");
        if let Some(kind) = filter.file_kind {
            sql.push_str(" AND f.file_kind=?");
            args.push(kind.as_str().to_owned().into());
        }
        if filter.downloaded_only.unwrap_or(false) {
            sql.push_str(" AND f.local_path IS NOT NULL");
        }
        if let Some(search) = filter
            .search
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            sql.push_str(" AND (instr(lower(f.filename),lower(?))>0 OR instr(lower(f.message_subject),lower(?))>0
                OR instr(lower(a.label),lower(?))>0 OR instr(lower(a.email),lower(?))>0)");
            args.extend((0..4).map(|_| Value::from(search.to_owned())));
        }
        sql.push_str(" ORDER BY f.created_at DESC,f.id DESC LIMIT ? OFFSET ?");
        args.push(filter.limit.map_or(-1, i64::from).into());
        args.push(filter.offset.unwrap_or_default().into());
        let conn = self.lock()?;
        let mut query = conn.prepare(&sql)?;
        let rows = query.query_map(params_from_iter(args), attachment)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn list_message_attachments(&self, message_id: &str) -> AppResult<Vec<AttachmentSummary>> {
        let conn = self.lock()?;
        let mut query = conn.prepare(&format!(
            "{SELECT} WHERE f.message_id=?1 ORDER BY f.part_index"
        ))?;
        let rows = query.query_map([message_id], attachment)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn get_attachment_record(&self, id: &str) -> AppResult<Option<StoredAttachmentRecord>> {
        Ok(self
            .lock()?
            .query_row(&format!("{SELECT} WHERE f.id=?1"), [id], |r| {
                Ok(StoredAttachmentRecord {
                    summary: attachment(r)?,
                    message_folder: FolderKind::from_db(r.get_ref("message_folder")?.as_str()?),
                    message_uid_validity: r.get("message_uid_validity")?,
                    message_uid: r.get("message_uid")?,
                })
            })
            .optional()?)
    }

    pub fn mark_attachment_downloaded(
        &self,
        id: &str,
        path: &str,
        downloaded_at: i64,
    ) -> AppResult<AttachmentSummary> {
        let conn = self.lock()?;
        if conn.execute(
            "UPDATE attachments SET local_path=?1,downloaded_at=?2 WHERE id=?3",
            params![path, downloaded_at, id],
        )? == 0
        {
            return Err(AppError::NotFound("附件不存在".into()));
        }
        Ok(conn.query_row(&format!("{SELECT} WHERE f.id=?1"), [id], attachment)?)
    }

    pub fn clear_attachment_local_path(&self, id: &str) -> AppResult<Option<String>> {
        self.clear_attachment_with(id, |path| Ok(path.map(str::to_owned)))
    }

    // Serialize local removal with path updates and keep the path for retry if removal fails.
    pub(crate) fn clear_attachment_with<T>(
        &self,
        id: &str,
        remove: impl FnOnce(Option<&str>) -> AppResult<T>,
    ) -> AppResult<T> {
        let mut conn = self.lock()?;
        let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let path: Option<String> = tx
            .query_row(
                "SELECT local_path FROM attachments WHERE id=?1",
                [id],
                |r| r.get(0),
            )
            .optional()?
            .flatten();
        let result = remove(path.as_deref())?;
        if path.is_some() {
            tx.execute(
                "UPDATE attachments SET local_path=NULL, downloaded_at=NULL WHERE id=?1",
                [id],
            )?;
        }
        tx.commit()?;
        Ok(result)
    }

    pub fn list_downloaded_attachment_paths(
        &self,
        account_id: Option<&str>,
    ) -> AppResult<Vec<(String, String)>> {
        let conn = self.lock()?;
        let mut query = conn.prepare(
            "SELECT id,local_path FROM attachments WHERE local_path IS NOT NULL AND (?1 IS NULL OR account_id=?1)",
        )?;
        let rows = query.query_map([account_id], |r| Ok((r.get(0)?, r.get(1)?)))?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    pub fn get_attachment_cache_stats(
        &self,
        account_id: Option<&str>,
    ) -> AppResult<AttachmentCacheStats> {
        Ok(self.lock()?.query_row(
            "SELECT count(*), count(local_path),
                    coalesce(sum(size_bytes) FILTER (WHERE local_path IS NOT NULL),0)
             FROM attachments WHERE ?1 IS NULL OR account_id=?1",
            [account_id],
            |r| {
                Ok(AttachmentCacheStats {
                    total_count: r.get(0)?,
                    downloaded_count: r.get(1)?,
                    downloaded_bytes: r.get(2)?,
                })
            },
        )?)
    }
}
