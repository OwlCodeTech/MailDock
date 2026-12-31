use super::*;
use crate::vault::{MemoryVault, SecretVault};
use std::sync::Arc;

const PASSWORD: &str = "correct horse";

fn account() -> ExportAccount {
    ExportAccount {
        vault_entries: vec![],
        id: "desktop".into(),
        provider: ProviderKind::Custom,
        label: "Primary".into(),
        color: "#fff".into(),
        email: "test@example.net".into(),
        imap_host: "imap.example.net".into(),
        imap_port: 993,
        smtp_host: None,
        smtp_port: None,
        use_tls: true,
        auth_type: AuthType::Password,
        secret: AccountSecret::Password {
            password: "mailbox-only".into(),
        },
        oauth_client_id: None,
        use_proxy: false,
        notify_enabled: false,
    }
}

#[test]
fn v1_account_without_vault_entries() -> AppResult<()> {
    let mut value = serde_json::to_value(account())?;
    let obj = value.as_object_mut().unwrap();
    obj.remove("vaultEntries");
    obj.remove("smtpHost");
    obj.remove("smtpPort");
    let parsed = serde_json::from_value::<ExportAccount>(value)?;
    assert!(parsed.vault_entries.is_empty());
    assert!(parsed.smtp_host.is_none());
    assert!(parsed.smtp_port.is_none());
    Ok(())
}

#[test]
fn authenticated_transfer() -> AppResult<()> {
    let bundle = ExportBundle {
        v: 1,
        accounts: vec![account()],
        proxy: None,
        push_pairing: None,
        alias_domains: vec![],
        notification_mode: None,
        vip_senders: vec![],
        muted_senders: vec![],
    };
    assert!(seal_transfer_bundle(&bundle, "短密码").is_err());
    let sealed = seal_transfer_bundle(&bundle, PASSWORD)?;
    assert!(!sealed.contains("mailbox-only"));
    assert_eq!(
        open_transfer_bundle(&sealed, PASSWORD)?.accounts[0].email,
        "test@example.net"
    );
    assert!(open_transfer_bundle(&sealed, "incorrect").is_err());
    let mut envelope: SealedTransferEnvelope = serde_json::from_str(&sealed)?;
    let mut ct = STANDARD.decode(&envelope.ct_b64).unwrap();
    ct[0] ^= 1;
    envelope.ct_b64 = STANDARD.encode(ct);
    assert!(open_transfer_bundle(&serde_json::to_string(&envelope)?, PASSWORD).is_err());
    envelope.m_cost = u32::MAX;
    assert!(matches!(
        open_transfer_bundle(&serde_json::to_string(&envelope)?, PASSWORD),
        Err(AppError::Validation(_))
    ));
    Ok(())
}

#[test]
fn unordered_qr_and_duplicates() -> AppResult<()> {
    let raw = "transfer".repeat(100);
    let mut chunks = encode_qr_chunks(&raw, 200)?;
    assert!(chunks.iter().all(|s| s.len() <= 200));
    assert!(chunks.len() > 1);
    chunks.reverse();
    chunks.push(chunks[0].clone());
    assert_eq!(decode_qr_chunks(&chunks)?, raw);
    let last = chunks.len() - 1;
    chunks[last].push('x');
    assert!(decode_qr_chunks(&chunks).is_err());
    chunks.pop();
    chunks.pop();
    assert!(decode_qr_chunks(&chunks).is_err());
    chunks.push(encode_qr_chunks(&"x".repeat(800), 200)?[0].clone());
    assert!(decode_qr_chunks(&chunks).is_err());
    Ok(())
}

struct DeviceVault(&'static str);
impl SecretVault for DeviceVault {
    fn seal(&self, bytes: &[u8]) -> AppResult<String> {
        Ok(format!("{}{}", self.0, MemoryVault.seal(bytes)?))
    }
    fn unseal(&self, s: &str) -> AppResult<Vec<u8>> {
        MemoryVault.unseal(s.strip_prefix(self.0).ok_or_else(crypto_error)?)
    }
}

#[test]
fn transfer_reseals_for_an_independent_vault() -> AppResult<()> {
    let source = Database::open_in_memory(Arc::new(DeviceVault("VaultA:")))?;
    let dest = Database::open_in_memory(Arc::new(DeviceVault("VaultB:")))?;
    source.import_accounts(
        vec![account()],
        UpdateSettingsInput::default(),
        ImportConflictStrategy::UpdateExisting,
    )?;
    source.create_vault_entry(CreateVaultEntryInput {
        account_id: "desktop".into(),
        entry_kind: VaultEntryKind::Credential,
        title: "Example".into(),
        username: Some("user-only".into()),
        password: Some("vault-only".into()),
        url: Some("https://example.net".into()),
        note: "recovery-only".into(),
    })?;
    let key = source.ensure_push_e2ee_key()?;
    source.update_settings(&UpdateSettingsInput {
        proxy_password: Some("proxy-only".into()),
        push_relay_token: Some("relay-only".into()),
        ..Default::default()
    })?;
    let sealed = export_from_database(
        &source,
        &ExportConfigInput {
            account_ids: None,
            include_proxy: true,
            include_push_pairing: true,
            passphrase: PASSWORD.into(),
        },
    )?;
    let report = import_into_database(
        &dest,
        &sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    for value in ["user-only", "vault-only", "recovery-only"] {
        assert!(!sealed.contains(value));
    }
    let entry = dest
        .list_vault_entries(Some("desktop"), None)?
        .pop()
        .unwrap();
    assert_eq!(entry.password.as_deref(), Some("vault-only"));
    assert_eq!(entry.note, "recovery-only");
    dest.update_vault_entry(UpdateVaultEntryInput {
        id: entry.id.clone(),
        note: Some("changed".into()),
        ..Default::default()
    })?;
    import_into_database(
        &dest,
        &sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    let entries = dest.list_vault_entries(None, None)?;
    assert_eq!(entries.len(), 1);
    assert_eq!(entries[0].id, entry.id);
    assert_eq!(entries[0].note, "recovery-only");
    assert!(report.proxy_imported && report.push_pairing_imported);
    assert_eq!(report.added, 1);
    let remote = source.get_account("desktop")?.unwrap();
    assert!(dest.vault.unseal(&remote.secret_dpapi_b64).is_err());
    let local = dest.get_account("desktop")?.unwrap();
    assert!(!local.notify_enabled);
    assert_ne!(local.secret_dpapi_b64, remote.secret_dpapi_b64);
    let secret: AccountSecret = unseal_json(dest.vault.as_ref(), &local.secret_dpapi_b64)?;
    assert!(matches!(secret,AccountSecret::Password{password} if password=="mailbox-only"));
    assert_eq!(
        dest.get_proxy_config()?.password.as_deref(),
        Some("proxy-only")
    );
    assert_eq!(
        dest.get_push_runtime_config()?.token.as_deref(),
        Some("relay-only")
    );
    assert_eq!(dest.ensure_push_e2ee_key()?, key);
    Ok(())
}

#[test]
fn conflicts_preserve_local_identity_and_failures_roll_back() -> AppResult<()> {
    let dest = Database::open_in_memory(Arc::new(MemoryVault))?;
    let mut local = account();
    local.id = "phone".into();
    local.email.make_ascii_uppercase();
    local.imap_host.make_ascii_uppercase();
    local.notify_enabled = true;
    dest.import_accounts(
        vec![local],
        Default::default(),
        ImportConflictStrategy::UpdateExisting,
    )?;
    assert_eq!(
        dest.import_accounts(
            vec![account()],
            Default::default(),
            ImportConflictStrategy::SkipExisting
        )?
        .skipped,
        1
    );
    assert!(dest.get_account("phone")?.unwrap().notify_enabled);
    let invalid = UpdateSettingsInput {
        push_relay_mode: Some(PushRelayMode::Webhook),
        push_e2ee_key_b64: Some("invalid".into()),
        ..Default::default()
    };
    assert!(dest
        .import_accounts(
            vec![account()],
            invalid,
            ImportConflictStrategy::UpdateExisting
        )
        .is_err());
    assert!(dest.get_account("phone")?.unwrap().notify_enabled);
    assert_eq!(
        dest.import_accounts(
            vec![account()],
            Default::default(),
            ImportConflictStrategy::UpdateExisting
        )?
        .updated,
        1
    );
    assert_eq!(dest.local_push_account_id("desktop")?, "phone");
    assert!(!dest.get_account("phone")?.unwrap().notify_enabled);
    Ok(())
}

#[test]
fn alias_domains_export_merges_and_legacy_bundle_imports() -> AppResult<()> {
    // Legacy v1 ExportBundle JSON without aliasDomains deserializes cleanly.
    let legacy_json = serde_json::json!({
        "v": 1,
        "accounts": [account()],
        "proxy": null,
        "pushPairing": null
    });
    let parsed_legacy: ExportBundle = serde_json::from_value(legacy_json)?;
    assert!(parsed_legacy.alias_domains.is_empty());

    let source = Database::open_in_memory(Arc::new(MemoryVault))?;
    let dest = Database::open_in_memory(Arc::new(MemoryVault))?;
    source.import_accounts(
        vec![account()],
        UpdateSettingsInput::default(),
        ImportConflictStrategy::UpdateExisting,
    )?;
    source.update_settings(&UpdateSettingsInput {
        alias_domains: Some(vec!["work.dev".into(), "personal.io".into()]),
        ..Default::default()
    })?;
    dest.update_settings(&UpdateSettingsInput {
        alias_domains: Some(vec!["local.me".into(), "work.dev".into()]),
        ..Default::default()
    })?;

    // Even when include_proxy and include_push_pairing are false, alias_domains still transfer and merge.
    let sealed = export_from_database(
        &source,
        &ExportConfigInput {
            account_ids: None,
            include_proxy: false,
            include_push_pairing: false,
            passphrase: PASSWORD.into(),
        },
    )?;
    let report = import_into_database(
        &dest,
        &sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    assert_eq!(report.added, 1);
    assert!(!report.proxy_imported && !report.push_pairing_imported);
    assert_eq!(
        dest.get_settings_view()?.alias_domains,
        vec!["local.me", "work.dev", "personal.io"]
    );

    // Importing a legacy bundle without aliasDomains preserves existing local alias_domains.
    let legacy_sealed = seal_transfer_bundle(&parsed_legacy, PASSWORD)?;
    import_into_database(
        &dest,
        &legacy_sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    assert_eq!(
        dest.get_settings_view()?.alias_domains,
        vec!["local.me", "work.dev", "personal.io"]
    );
    Ok(())
}

#[test]
fn smart_notification_settings_export_merge_and_legacy_bundle_compat() -> AppResult<()> {
    let legacy_json = serde_json::json!({
        "v": 1,
        "accounts": [account()],
        "proxy": null,
        "pushPairing": null
    });
    let parsed_legacy: ExportBundle = serde_json::from_value(legacy_json)?;
    assert!(parsed_legacy.notification_mode.is_none());
    assert!(parsed_legacy.vip_senders.is_empty());
    assert!(parsed_legacy.muted_senders.is_empty());

    let source = Database::open_in_memory(Arc::new(MemoryVault))?;
    let dest = Database::open_in_memory(Arc::new(MemoryVault))?;
    source.import_accounts(
        vec![account()],
        UpdateSettingsInput::default(),
        ImportConflictStrategy::UpdateExisting,
    )?;
    source.update_settings(&UpdateSettingsInput {
        notification_mode: Some(NotificationMode::OtpOnly),
        vip_senders: Some(vec!["boss@corp.com".into(), "@bank.com".into()]),
        muted_senders: Some(vec!["@ads.shop.com".into(), "promo@brand.io".into()]),
        ..Default::default()
    })?;
    dest.update_settings(&UpdateSettingsInput {
        notification_mode: Some(NotificationMode::All),
        vip_senders: Some(vec!["local@vip.org".into(), "boss@corp.com".into()]),
        muted_senders: Some(vec!["@local-spam.net".into(), "@ads.shop.com".into()]),
        ..Default::default()
    })?;

    // Export without proxy, push_pairing, or alias_domains — smart notification settings still persist.
    let sealed = export_from_database(
        &source,
        &ExportConfigInput {
            account_ids: None,
            include_proxy: false,
            include_push_pairing: false,
            passphrase: PASSWORD.into(),
        },
    )?;
    let report = import_into_database(
        &dest,
        &sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    assert_eq!(report.added, 1);
    assert!(!report.proxy_imported && !report.push_pairing_imported);

    let merged = dest.get_settings_view()?;
    assert_eq!(merged.notification_mode, NotificationMode::OtpOnly);
    assert!(!merged.notify_on_new_mail);
    assert_eq!(
        merged.vip_senders,
        vec!["local@vip.org", "boss@corp.com", "@bank.com"]
    );
    assert_eq!(
        merged.muted_senders,
        vec!["@local-spam.net", "@ads.shop.com", "promo@brand.io"]
    );

    // Importing a legacy bundle without notification fields preserves existing values.
    let legacy_sealed = seal_transfer_bundle(&parsed_legacy, PASSWORD)?;
    import_into_database(
        &dest,
        &legacy_sealed,
        PASSWORD,
        ImportConflictStrategy::UpdateExisting,
    )?;
    let after_legacy = dest.get_settings_view()?;
    assert_eq!(after_legacy.notification_mode, NotificationMode::OtpOnly);
    assert_eq!(
        after_legacy.vip_senders,
        vec!["local@vip.org", "boss@corp.com", "@bank.com"]
    );
    assert_eq!(
        after_legacy.muted_senders,
        vec!["@local-spam.net", "@ads.shop.com", "promo@brand.io"]
    );
    Ok(())
}
