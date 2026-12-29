use super::*;
use crate::{
    db::{make_dedup_key, Database},
    models::UpdateSettingsInput,
    vault::MemoryVault,
};
use std::sync::Arc;
use tokio::{
    io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader},
    net::TcpListener,
};

fn payload() -> PushOtpPayload {
    PushOtpPayload {
        event_id: "event".into(),
        account_id: "account".into(),
        account_label: "Personal".into(),
        account_color: "#abc".into(),
        from_name: "Example".into(),
        subject: "Sensitive subject".into(),
        otp_code: "587314".into(),
        message_id: Some(" id@example.net ".into()),
        uid_validity: 100,
        uid: 9,
        date_ts: 1234,
    }
}

#[test]
fn e2ee_roundtrip_and_tampering() -> AppResult<()> {
    let key = generate_e2ee_key_b64();
    let mut envelope = seal_push_payload(&key, &payload())?;
    assert_eq!(open_push_payload(&key, &envelope)?, payload());
    assert!(open_push_payload(&generate_e2ee_key_b64(), &envelope).is_err());
    let mut ct = STANDARD.decode(envelope.ct_b64).unwrap();
    ct[0] ^= 1;
    envelope.ct_b64 = STANDARD.encode(ct);
    assert!(open_push_payload(&key, &envelope).is_err());
    envelope.nonce_b64.clear();
    assert!(open_push_payload(&key, &envelope).is_err());
    Ok(())
}

#[test]
fn push_and_imap_share_notification_claims() -> AppResult<()> {
    let db = Database::open_in_memory(Arc::new(MemoryVault))?;
    let key = db.ensure_push_e2ee_key()?;
    let mut otp = payload();
    let raw = serde_json::to_string(&seal_push_payload(&key, &otp)?)?;
    assert_eq!(
        open_and_dedup_push_message(&db, &raw, 1)?,
        Some(otp.clone())
    );
    assert!(!db.try_mark_notified("account", "mid:id@example.net", 2)?);
    otp.uid += 1;
    let wrapped =
        serde_json::json!({"encrypted":true,"envelope":seal_push_payload(&key,&otp)?}).to_string();
    assert!(open_and_dedup_push_message(&db, &wrapped, 3)?.is_none());
    otp.message_id = None;
    let fallback = make_dedup_key(Some("   "), 100, 10);
    assert_eq!(fallback, "uid:100:10");
    assert!(db.try_mark_notified("account", &fallback, 4)?);
    let raw = serde_json::to_string(&seal_push_payload(&key, &otp)?)?;
    assert!(open_and_dedup_push_message(&db, &raw, 5)?.is_none());
    assert!(db.try_mark_notified("another", &fallback, 5)?);
    assert_eq!(
        open_and_dedup_push_message(&db, &raw, 7 * 86400 + 6)?,
        Some(otp.clone())
    );
    otp.uid += 1;
    let plaintext = serde_json::json!({"encrypted":false,"payload":otp}).to_string();
    assert!(open_and_dedup_push_message(&db, &plaintext, 7 * 86400 + 7).is_err());
    db.update_settings(&UpdateSettingsInput {
        push_e2ee_enabled: Some(false),
        ..Default::default()
    })?;
    assert_eq!(
        open_and_dedup_push_message(&db, &plaintext, 7 * 86400 + 8)?,
        Some(otp)
    );
    Ok(())
}

#[tokio::test]
async fn relay_requests_expose_only_the_envelope() -> AppResult<()> {
    for mode in [
        PushRelayMode::Webhook,
        PushRelayMode::Ntfy,
        PushRelayMode::FcmRelay,
    ] {
        let socket = TcpListener::bind("127.0.0.1:0").await?;
        let key = generate_e2ee_key_b64();
        let cfg = PushRelayRuntimeConfig {
            enabled: true,
            mode,
            url: Some(format!("http://{}/topic", socket.local_addr()?)),
            token: Some("relay-token".into()),
            device_token: Some("device".into()),
            e2ee_enabled: true,
            e2ee_key_b64: Some(key.clone()),
        };
        let server = tokio::spawn(async move {
            let (stream, _) = socket.accept().await.unwrap();
            let mut reader = BufReader::new(stream);
            let mut headers = String::new();
            loop {
                let n = reader.read_line(&mut headers).await.unwrap();
                assert!(n > 0);
                if n == 2 {
                    break;
                }
            }
            let headers = headers.to_ascii_lowercase();
            let len = headers
                .lines()
                .find_map(|s| s.strip_prefix("content-length: "))
                .unwrap()
                .parse::<usize>()
                .unwrap();
            let mut data = vec![0; len];
            reader.read_exact(&mut data).await.unwrap();
            reader
                .get_mut()
                .write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n")
                .await
                .unwrap();
            (headers, String::from_utf8(data).unwrap())
        });
        dispatch_push_notification(&cfg, &payload(), None).await?;
        let (headers, body) = server.await.unwrap();
        assert!(headers.starts_with("post /topic "));
        assert!(headers.contains("authorization: bearer relay-token"));
        if mode == PushRelayMode::Ntfy {
            assert!(headers.contains("title: maildock") && headers.contains("tags: key"));
        }
        let json: serde_json::Value = serde_json::from_str(&body)?;
        assert_eq!(json.as_object().unwrap().len(), 5);
        assert_eq!(json["encrypted"], true);
        assert_eq!(json["deviceToken"], "device");
        assert_eq!(
            json["channel"],
            match mode {
                PushRelayMode::Ntfy => "ntfy",
                PushRelayMode::FcmRelay => "fcm",
                _ => "webhook",
            }
        );
        for text in [
            "payload",
            "password",
            "access_token",
            "refresh_token",
            "relay-token",
            "Sensitive subject",
            "587314",
            key.as_str(),
        ] {
            assert!(!body.contains(text))
        }
        assert_eq!(
            open_push_payload(&key, &serde_json::from_value(json["envelope"].clone())?)?,
            payload()
        );
    }
    for raw in [
        "http://localhost.evil.org",
        "http://example.com",
        "https://user:pass@host",
        "file:///tmp",
    ] {
        assert!(relay_url(raw).is_err());
    }
    Ok(())
}
