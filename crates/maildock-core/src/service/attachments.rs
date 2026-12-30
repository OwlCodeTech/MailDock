use super::*;
use crate::mail::{
    imap_client::{fetch_raw_message_by_uid, ImapAttachmentFetchParams},
    parser::{extract_attachment_bytes, MAX_ATTACHMENT_BYTES},
};
use std::{
    fs,
    io::{ErrorKind, Write},
    path::Path,
};

pub fn sanitize_attachment_filename(raw: &str) -> String {
    let mut name = String::new();
    for c in raw
        .chars()
        .filter(|c| !c.is_control() && !r#"\/:*?"<>|"#.contains(*c))
        .skip_while(|c| *c == '.' || c.is_whitespace())
        .take(120)
    {
        // Leave room for the generated prefix on filesystems with a 255-byte limit.
        if name.len() + c.len_utf8() > 220 {
            break;
        }
        name.push(c);
    }
    let name = name.trim_end_matches(|c: char| c == '.' || c.is_whitespace());
    if name.is_empty() {
        "attachment".into()
    } else {
        name.to_owned()
    }
}

fn write_file(
    account: &str,
    id: &str,
    dest_dir: &Path,
    filename: &str,
    bytes: &[u8],
) -> AppResult<String> {
    // Imported account identifiers and MIME filenames are untrusted path components.
    if account.is_empty()
        || !account
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"-_".contains(&b))
        || id.is_empty()
        || !id.bytes().all(|b| b.is_ascii_hexdigit())
    {
        return Err(AppError::Validation("无效的附件路径".into()));
    }
    fs::create_dir_all(dest_dir)?;
    let root = dest_dir.canonicalize()?;
    let dir = root.join(account);
    match fs::create_dir(&dir) {
        Ok(()) => {}
        Err(e) if e.kind() == ErrorKind::AlreadyExists => {}
        Err(e) => return Err(e.into()),
    }
    if dir.canonicalize()? != dir || !dir.symlink_metadata()?.is_dir() {
        return Err(AppError::Validation("无效的附件目录".into()));
    }
    let name = format!("{id}_{}", sanitize_attachment_filename(filename));
    let path = dir.join(name);
    let local_path = path
        .to_str()
        .ok_or_else(|| AppError::Validation("无效的附件路径".into()))?;
    let tmp = dir.join(format!(".{}.tmp", Uuid::new_v4()));
    let mut file = fs::File::create_new(&tmp)?;
    let written = file.write_all(bytes);
    drop(file);
    if let Err(e) = written.and_then(|()| fs::rename(&tmp, &path)) {
        let _ = fs::remove_file(&tmp);
        return Err(e.into());
    }
    Ok(local_path.to_owned())
}

pub async fn download_attachment(
    service: &MailService,
    attachment_id: &str,
    dest_dir: &Path,
) -> AppResult<AttachmentSummary> {
    let db = &service.db;
    let lookup = || {
        db.get_attachment_record(attachment_id)?
            .ok_or_else(|| AppError::NotFound("附件不存在".into()))
    };
    let account_id = lookup()?.summary.account_id;
    let manager = &service.sync_manager;
    let _guard = manager.lock_account(&account_id).await;
    // Recheck after acquiring the account lock in case another download finished first.
    let record = lookup()?;
    let att = record.summary;
    if att
        .local_path
        .as_deref()
        .is_some_and(|p| Path::new(p).is_file())
    {
        return Ok(att);
    }
    if att.size_bytes > MAX_ATTACHMENT_BYTES {
        return Err(AppError::Validation("附件超过 50 MB".into()));
    }
    let _permit = manager.connection_permit().await?;
    let account = manager.account(&account_id)?;
    let proxy = manager.proxy(account.use_proxy)?;
    let auth = manager
        .stored_secret(&account, proxy.as_ref())
        .await?
        .into();
    let cached_remote_mailbox = db
        .get_account_folder_state(&account_id, record.message_folder)?
        .and_then(|s| s.remote_mailbox);
    let raw = fetch_raw_message_by_uid(&ImapAttachmentFetchParams {
        folder: record.message_folder,
        cached_remote_mailbox,
        uid_validity: record.message_uid_validity,
        uid: record.message_uid,
        provider: account.provider,
        email: account.email,
        host: account.imap_host,
        port: account.imap_port,
        use_tls: account.use_tls,
        auth,
        proxy,
    })
    .await?;
    let db = service.db.clone();
    let dest_dir = dest_dir.to_owned();
    tokio::task::spawn_blocking(move || {
        let (filename, _, bytes) = extract_attachment_bytes(&raw, att.part_index)?;
        drop(raw);
        let path = write_file(&att.account_id, &att.id, &dest_dir, &filename, &bytes)?;
        db.mark_attachment_downloaded(&att.id, &path, Utc::now().timestamp())
            .inspect_err(|_| {
                let _ = fs::remove_file(&path);
            })
    })
    .await
    .map_err(|_| AppError::Internal("附件处理失败".into()))?
}

pub fn delete_local_attachment_file(db: &Database, attachment_id: &str) -> AppResult<u64> {
    db.clear_attachment_with(attachment_id, |path| {
        let Some(path) = path else { return Ok(0) };
        let meta = match fs::symlink_metadata(path) {
            Ok(meta) => meta,
            Err(e) if e.kind() == ErrorKind::NotFound => return Ok(0),
            Err(e) => return Err(e.into()),
        };
        match fs::remove_file(path) {
            Ok(()) => Ok(if meta.is_file() { meta.len() } else { 0 }),
            Err(e) if e.kind() == ErrorKind::NotFound => Ok(0),
            Err(e) => Err(e.into()),
        }
    })
}

pub fn clear_local_attachment_cache(db: &Database, account_id: Option<&str>) -> AppResult<u64> {
    let mut freed = 0;
    for (id, _) in db.list_downloaded_attachment_paths(account_id)? {
        freed += delete_local_attachment_file(db, &id)?;
    }
    Ok(freed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn atomic_write_stays_in_account_directory() -> AppResult<()> {
        let dir = tempfile::tempdir()?;
        for (account, id) in [("../escape", "ab"), ("..", "ab"), ("ok", "../../escape")] {
            assert!(write_file(account, id, dir.path(), "file", b"data").is_err());
        }
        let saved = write_file(
            "abc-1",
            "deadbeef",
            dir.path(),
            "../../image\0.jpg",
            b"data",
        )?;
        let account = dir.path().canonicalize()?.join("abc-1");
        assert_eq!(Path::new(&saved), account.join("deadbeef_image.jpg"));
        assert_eq!(fs::read(saved)?, b"data");
        assert_eq!(fs::read_dir(account)?.count(), 1);
        Ok(())
    }

    #[test]
    fn filenames_are_bounded_single_components() {
        assert_eq!(
            sanitize_attachment_filename("../..\\\0\x1f/file?.pdf"),
            "file.pdf"
        );
        assert_eq!(sanitize_attachment_filename("..\\../\0 "), "attachment");
        assert_eq!(sanitize_attachment_filename(&"x".repeat(300)).len(), 120);
        assert!(sanitize_attachment_filename(&"测".repeat(300)).len() <= 220);
        assert!(!sanitize_attachment_filename("C:\\directory\\file:stream").contains([':', '\\']));
    }
}
