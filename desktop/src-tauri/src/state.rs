//! Persistent application state for the FL desktop app.
//!
//! Everything except secrets lives in `<app config dir>/fl-desktop/store.json`
//! and is written atomically (temp file + rename in the same directory).
//! Secrets — seed phrases and AI provider API keys — live in
//! `<app config dir>/fl-desktop/secrets.json` with restrictive `0600`
//! permissions on Unix. Security model (documented in `desktop/README.md`):
//! OS-level disk encryption + user account protection apply on top; OS keychain
//! integration is a future improvement. Seed phrases are returned to the UI
//! exactly once at creation and afterwards only via the explicit
//! `wallet_reveal` command. Nothing here is ever logged.

use std::collections::HashMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

pub const STORE_FILE: &str = "store.json";
pub const SECRETS_FILE: &str = "secrets.json";

/// Milliseconds since the Unix epoch (matches Android's `createdAt: Long`).
pub fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Last-known balance of a wallet (decimal strings, no float loss — the core
/// formats planck → FLOP strings for us).
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct BalanceCache {
    pub free_flop: String,
    pub reserved_flop: String,
    pub nonce: u64,
    pub updated_at: u64,
}

/// A stored wallet (metadata only — the mnemonic lives in `secrets.json`).
/// Mirrors Android `WalletAccount` minus the in-memory vault handling.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct WalletEntry {
    pub id: String,
    pub name: String,
    pub address: String,
    pub public_key_hex: String,
    pub created_at: u64,
    pub balance: Option<BalanceCache>,
}

/// One chat message. `role` is "user" | "assistant" | "system".
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct ChatMessage {
    pub role: String,
    pub content: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct ChatSession {
    pub id: String,
    pub title: String,
    pub created_at: u64,
    pub updated_at: u64,
    pub messages: Vec<ChatMessage>,
}

/// Saved AI provider settings. The API key is deliberately NOT here — it is
/// stored in `secrets.json` keyed by `id` (mirrors Android `AiProviderConfig`
/// wire fields: `type` for `provider_type`).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct AiProviderSettings {
    pub id: String,
    #[serde(rename = "type")]
    pub provider_type: String, // "OpenRouter" | "NvidiaNim" | "Custom"
    pub base_url: String,
    pub model: String,
    pub temperature: f64,
    pub max_tokens: u64,
}

impl Default for AiProviderSettings {
    fn default() -> Self {
        Self {
            id: String::new(),
            provider_type: "OpenRouter".to_string(),
            base_url: String::new(),
            model: String::new(),
            temperature: 0.4,
            max_tokens: 2048,
        }
    }
}

/// Mirrors Android `NotificationPrefs` (defaults identical: everything on, 09:00).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct NotificationPrefs {
    pub daily_reminder_enabled: bool,
    pub reminder_hour: u32,
    pub reminder_minute: u32,
    pub faucet_reminder_enabled: bool,
    pub snapshot_alerts_enabled: bool,
}

impl Default for NotificationPrefs {
    fn default() -> Self {
        Self {
            daily_reminder_enabled: true,
            reminder_hour: 9,
            reminder_minute: 0,
            faucet_reminder_enabled: true,
            snapshot_alerts_enabled: true,
        }
    }
}

/// Mirrors Android `AppSettings` (+ the provider list, kept key-free here).
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct Settings {
    pub first_run_done: bool,
    pub app_lock_enabled: bool,
    pub notifications: NotificationPrefs,
    pub active_ai_config_id: Option<String>,
    pub ai_providers: Vec<AiProviderSettings>,
}

/// Mirrors Android `TaskState`.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct TaskStateEntry {
    pub task_id: String,
    pub done: bool,
    pub done_at_epoch_ms: Option<u64>,
}

/// Everything persisted in `store.json`.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct Store {
    pub wallets: Vec<WalletEntry>,
    pub active_id: Option<String>,
    pub sessions: Vec<ChatSession>,
    pub settings: Settings,
    pub tasks_state: Vec<TaskStateEntry>,
}

/// Secrets at rest — never sent to the frontend wholesale, never logged.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct Secrets {
    /// wallet id → BIP39 mnemonic
    pub mnemonics: HashMap<String, String>,
    /// AI provider config id → API key
    pub ai_api_keys: HashMap<String, String>,
}

/// Managed Tauri state. Locks are scoped short in the commands: clone what is
/// needed, drop the guard, then do slow work, then re-lock to mutate + save.
pub struct AppState {
    store: Mutex<Store>,
    secrets: Mutex<Secrets>,
    config_dir: PathBuf,
}

impl AppState {
    /// Loads `store.json` / `secrets.json` when present; corrupt or partial
    /// files fall back to defaults (missing keys are tolerated everywhere via
    /// `#[serde(default)]`).
    pub fn new(config_dir: PathBuf) -> Self {
        let _ = fs::create_dir_all(&config_dir);
        let store = load_json::<Store>(&config_dir.join(STORE_FILE)).unwrap_or_default();
        let secrets = load_json::<Secrets>(&config_dir.join(SECRETS_FILE)).unwrap_or_default();
        Self {
            store: Mutex::new(store),
            secrets: Mutex::new(secrets),
            config_dir,
        }
    }

    pub fn config_dir(&self) -> &Path {
        &self.config_dir
    }

    pub fn store_path(&self) -> PathBuf {
        self.config_dir.join(STORE_FILE)
    }

    pub fn secrets_path(&self) -> PathBuf {
        self.config_dir.join(SECRETS_FILE)
    }

    /// Poisoning-tolerant lock access (a panicking flcore stub must not brick
    /// the app — the data is still consistent because we only mutate+save in
    /// one scope).
    pub fn lock_store(&self) -> MutexGuard<'_, Store> {
        self.store.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn lock_secrets(&self) -> MutexGuard<'_, Secrets> {
        self.secrets.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Persists store + secrets. Never call while holding a guard (deadlock).
    pub fn save(&self) -> io::Result<()> {
        {
            let store = self.lock_store();
            let bytes = json_bytes(&*store)?;
            atomic_write(&self.store_path(), &bytes)?;
        }
        {
            let secrets = self.lock_secrets();
            if secrets.mnemonics.is_empty() && secrets.ai_api_keys.is_empty() {
                // hygiene: no secrets → no secrets file
                let _ = fs::remove_file(self.secrets_path());
            } else {
                let bytes = json_bytes(&*secrets)?;
                let path = self.secrets_path();
                atomic_write(&path, &bytes)?;
                restrict_permissions(&path);
            }
        }
        Ok(())
    }

    pub fn find_wallet(&self, id: &str) -> Option<WalletEntry> {
        self.lock_store().wallets.iter().find(|w| w.id == id).cloned()
    }

    pub fn active_wallet(&self) -> Option<WalletEntry> {
        let store = self.lock_store();
        let id = store.active_id.clone()?;
        store.wallets.iter().find(|w| w.id == id).cloned()
    }

    /// Upserts one task's done state; returns (entry, doneCount) without saving.
    pub fn set_task_state(&self, task_id: &str, done: bool) -> (TaskStateEntry, u64) {
        let mut store = self.lock_store();
        let now = now_ms();
        let entry = match store.tasks_state.iter_mut().find(|t| t.task_id == task_id) {
            Some(t) => {
                t.done = done;
                t.done_at_epoch_ms = if done { Some(now) } else { None };
                t.clone()
            }
            None => {
                let t = TaskStateEntry {
                    task_id: task_id.to_string(),
                    done,
                    done_at_epoch_ms: if done { Some(now) } else { None },
                };
                store.tasks_state.push(t.clone());
                t
            }
        };
        let done_count = store.tasks_state.iter().filter(|t| t.done).count() as u64;
        (entry, done_count)
    }
}

fn load_json<T: for<'de> Deserialize<'de>>(path: &Path) -> Option<T> {
    let bytes = fs::read(path).ok()?;
    serde_json::from_slice(&bytes).ok() // tolerate corruption/partial data
}

fn json_bytes<T: Serialize>(value: &T) -> io::Result<Vec<u8>> {
    serde_json::to_vec_pretty(value).map_err(io::Error::other)
}

/// Writes `bytes` to `path` atomically: hidden temp file in the same
/// directory, then rename over the target.
pub fn atomic_write(path: &Path, bytes: &[u8]) -> io::Result<()> {
    let file_name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("fl-desktop-state");
    let tmp = path.with_file_name(format!(".{file_name}.tmp"));
    fs::write(&tmp, bytes)?;
    restrict_permissions(&tmp);
    fs::rename(&tmp, path)
}

/// `chmod 0600` on Unix (secrets never readable by other users); no-op on
/// Windows, where per-user ACLs on %APPDATA% apply instead.
#[cfg(unix)]
pub fn restrict_permissions(path: &Path) {
    use std::os::unix::fs::PermissionsExt;
    let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
}

#[cfg(not(unix))]
pub fn restrict_permissions(_path: &Path) {}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_wallet() -> WalletEntry {
        WalletEntry {
            id: "w1".into(),
            name: "Main".into(),
            address: "5GrwvaFTestAddress000000000000000000000000000".into(),
            public_key_hex: "deadbeef".into(),
            created_at: 123_456,
            balance: Some(BalanceCache {
                free_flop: "12.5".into(),
                reserved_flop: "0".into(),
                nonce: 3,
                updated_at: 123_500,
            }),
        }
    }

    // NOTE: the flcore wallet functions are still todo!() stubs — these tests
    // exercise ONLY our own store/secrets logic, never flcore::wallet::*.

    #[test]
    fn store_save_load_roundtrip() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        {
            let mut store = state.lock_store();
            store.wallets.push(sample_wallet());
            store.active_id = Some("w1".into());
        }
        state.save().unwrap();

        let reloaded = AppState::new(dir.path().to_path_buf());
        let store = reloaded.lock_store();
        assert_eq!(store.wallets.len(), 1);
        assert_eq!(store.active_id.as_deref(), Some("w1"));
        let w = &store.wallets[0];
        assert_eq!(w.id, "w1");
        assert_eq!(w.name, "Main");
        assert_eq!(w.created_at, 123_456);
        let b = w.balance.as_ref().expect("balance cached");
        assert_eq!(b.free_flop, "12.5");
        assert_eq!(b.reserved_flop, "0");
        assert_eq!(b.nonce, 3);
    }

    #[test]
    fn secrets_are_persisted_separately_and_restricted() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        {
            let mut secrets = state.lock_secrets();
            secrets
                .mnemonics
                .insert("w1".into(), "test test test".into());
            secrets.ai_api_keys.insert("ai1".into(), "sk-xyz".into());
        }
        state.save().unwrap();
        assert!(state.store_path().is_file());
        assert!(state.secrets_path().is_file());
        // secrets.json must never appear inside store.json
        let store_text = fs::read_to_string(state.store_path()).unwrap();
        assert!(!store_text.contains("test test test"));
        assert!(!store_text.contains("sk-xyz"));

        let reloaded = AppState::new(dir.path().to_path_buf());
        {
            let secrets = reloaded.lock_secrets();
            assert_eq!(secrets.mnemonics.get("w1").unwrap(), "test test");
            assert_eq!(secrets.ai_api_keys.get("ai1").unwrap(), "sk-xyz");
        }

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = fs::metadata(reloaded.secrets_path())
                .unwrap()
                .permissions()
                .mode();
            assert_eq!(mode & 0o777, 0o600, "secrets.json must be 0600");
        }
    }

    #[test]
    fn empty_secrets_are_not_written() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        state.save().unwrap();
        assert!(state.store_path().is_file());
        assert!(!state.secrets_path().exists());
    }

    #[test]
    fn corrupt_store_falls_back_to_defaults() {
        let dir = tempfile::tempdir().unwrap();
        fs::write(dir.path().join(STORE_FILE), "{ not json !!").unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        assert!(state.lock_store().wallets.is_empty());
    }

    #[test]
    fn missing_fields_tolerated_with_android_defaults() {
        // A store.json with only some keys must not fail and must pick up the
        // Android default notification prefs (enabled, 09:00).
        let dir = tempfile::tempdir().unwrap();
        fs::write(
            dir.path().join(STORE_FILE),
            r#"{"wallets":[],"tasksState":[]}"#,
        )
        .unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        let n = &state.lock_store().settings.notifications;
        assert!(n.daily_reminder_enabled);
        assert!(n.faucet_reminder_enabled);
        assert!(n.snapshot_alerts_enabled);
        assert_eq!(n.reminder_hour, 9);
        assert_eq!(n.reminder_minute, 0);
    }

    #[test]
    fn no_temp_files_left_behind() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        state.save().unwrap();
        let entries: Vec<String> = fs::read_dir(dir.path())
            .unwrap()
            .map(|e| e.unwrap().file_name().to_string_lossy().to_string())
            .collect();
        assert!(entries.iter().all(|e| !e.starts_with('.')), "found: {entries:?}");
    }

    #[test]
    fn task_state_upsert_and_count() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        let (e1, c1) = state.set_task_state("setup-wallet", true);
        assert!(e1.done);
        assert_eq!(c1, 1);
        let (e2, c2) = state.set_task_state("daily-chat", true);
        assert!(e2.done);
        assert_eq!(c2, 2);
        // toggling the same task back off keeps one entry
        let (e3, c3) = state.set_task_state("setup-wallet", false);
        assert!(!e3.done);
        assert!(e3.done_at_epoch_ms.is_none());
        assert_eq!(c3, 1);
        assert_eq!(state.lock_store().tasks_state.len(), 2);
    }

    #[test]
    fn active_wallet_lookup() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        {
            let mut store = state.lock_store();
            store.wallets.push(sample_wallet());
            store.active_id = Some("w1".into());
        }
        let active = state.active_wallet().expect("active wallet");
        assert_eq!(active.name, "Main");
        assert!(state.find_wallet("nope").is_none());
    }
}
