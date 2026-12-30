pub mod scheduler;
use crate::models::{NewMailEvent, NewOtpEvent, SyncStatusEvent};
use rand::Rng;
pub use scheduler::SyncEngine;
use std::time::Duration;

#[derive(Debug, Clone)]
pub struct SyncPolicy {
    pub max_concurrent_accounts: usize,
    pub jitter_ratio: f32,
    pub stagger_min_ms: u64,
    pub stagger_max_ms: u64,
    pub max_cid_expand_bytes: usize,
}

impl SyncPolicy {
    pub fn desktop() -> Self {
        Self {
            max_concurrent_accounts: 4,
            jitter_ratio: 0.10,
            stagger_min_ms: 0,
            stagger_max_ms: 0,
            max_cid_expand_bytes: 16 * 1024 * 1024,
        }
    }
    pub fn mobile() -> Self {
        Self {
            max_concurrent_accounts: 2,
            jitter_ratio: 0.20,
            stagger_min_ms: 300,
            stagger_max_ms: 1200,
            max_cid_expand_bytes: 4 * 1024 * 1024,
        }
    }
}
pub fn compute_jittered_interval(base_sec: u64, jitter_ratio: f32) -> Duration {
    if !jitter_ratio.is_finite() || jitter_ratio <= 0.0 {
        return Duration::from_secs(base_sec);
    }
    let ratio = f64::from(jitter_ratio).min(1.0);
    let factor = rand::thread_rng().gen_range(1.0 - ratio..=1.0 + ratio);
    Duration::try_from_secs_f64(base_sec as f64 * factor).unwrap_or(Duration::MAX)
}

#[derive(Debug, Clone)]
pub struct SyncAccountOutcome {
    pub status: SyncStatusEvent,
    pub new_otps: Vec<NewOtpEvent>,
    pub new_mails: Vec<NewMailEvent>,
}
#[derive(Debug, Clone, Default)]
pub struct SyncBatchOutcome {
    pub statuses: Vec<SyncStatusEvent>,
    pub new_otps: Vec<NewOtpEvent>,
    pub new_mails: Vec<NewMailEvent>,
}
