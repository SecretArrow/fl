//! All IPC commands for the FL desktop frontend.
//!
//! Every command returns `Result<Value, String>` where the value is the uniform
//! JSON envelope `{ok:true, ...}` or `{ok:false, error:"..."}` — the frontend
//! checks `.ok` (mirrors the Android `FlCoreBridge` wire format, camelCase).
//! The flcore crate is linked directly (`crate::flcore` == the `flcore` path
//! dependency). While the Rust core agent finishes the implementation its
//! functions are `todo!()` stubs — [`core`] therefore also converts panics
//! into `{ok:false,error}` so the UI degrades gracefully instead of hanging.
//!
//! SECURITY: secrets (mnemonics, API keys) are never logged and never sent to
//! the frontend except: the mnemonic in the `wallet_create` response (once)
//! and in `wallet_reveal` (explicit user action).

use serde_json::{json, Value};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};
use tauri::path::BaseDirectory;
use tauri::{AppHandle, Manager, State};

use crate::ai_context;
use crate::state::{now_ms, AppState, BalanceCache, ChatMessage, ChatSession, WalletEntry};

// Compile-time fallbacks; the runtime copies are read from the bundled
// resources (see read_resource) so a docs agent can enrich the data files.
const TASKS_FALLBACK: &str = include_str!("../../src/data/tasks.json");
const GUIDE_FALLBACK: &str = include_str!("../../src/data/guide.json");

static ID_COUNTER: AtomicU64 = AtomicU64::new(0);

fn new_id() -> String {
    let n = ID_COUNTER.fetch_add(1, Ordering::Relaxed);
    format!("{}-{:04x}", now_ms(), n & 0xffff)
}

fn fail(error: String) -> Result<Value, String> {
    Ok(json!({ "ok": false, "error": error }))
}

/// Calls an flcore function, converting both `Err(String)` results and panics
/// (the stubs are `todo!()`) into an error string. Shared helper for every
/// core call so the frontend always gets `{ok:false,error}` JSON.
fn core<T>(label: &str, f: impl FnOnce() -> Result<T, String>) -> Result<T, String> {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(value)) => Ok(value),
        Ok(Err(e)) => Err(format!("{label}: {e}")),
        Err(panic) => Err(format!("{label}: {}", panic_message(&panic))),
    }
}

fn panic_message(panic: &Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = panic.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = panic.downcast_ref::<String>() {
        s.clone()
    } else {
        "core panicked".to_string()
    }
}

/// Reads a bundled data file (bundle.resources copies `../src/data/*` into the
/// resource dir) and falls back to the copy embedded at compile time.
fn read_resource(app: &AppHandle, rel: &str, fallback: &str) -> String {
    if let Ok(path) = app.path().resolve(rel, BaseDirectory::Resource) {
        if let Ok(content) = std::fs::read_to_string(path) {
            return content;
        }
    }
    fallback.to_string()
}

// ---------------------------------------------------------------------------
// Wire-format mappers (camelCase, mirrors FlCoreBridge.kt / Models.kt)
// ---------------------------------------------------------------------------

fn wallet_json(w: &WalletEntry) -> Value {
    json!({
        "id": w.id,
        "name": w.name,
        "address": w.address,
        "publicKeyHex": w.public_key_hex,
        "createdAt": w.created_at,
        "balance": w.balance.as_ref().map(|b| json!({
            "address": w.address,
            "freeFlop": b.free_flop,
            "reservedFlop": b.reserved_flop,
            "nonce": b.nonce,
            "updatedAt": b.updated_at,
        })),
    })
}

fn session_json(s: &ChatSession) -> Value {
    json!({
        "id": s.id,
        "title": s.title,
        "createdAt": s.created_at,
        "updatedAt": s.updated_at,
        "messages": s.messages
            .iter()
            .map(|m| json!({ "role": m.role, "content": m.content }))
            .collect::<Vec<_>>(),
    })
}

fn faucet_status_json(s: &flcore::faucet::FaucetStatus) -> Value {
    json!({
        "ok": true,
        "status": s.status,
        "balanceFlop": s.balance_flop,
        "dailyCapUsedFlop": s.daily_cap_used_flop,
        "dailyCapLimitFlop": s.daily_cap_limit_flop,
        "dailyCapRemainingFlop": s.daily_cap_remaining_flop,
        "grantFlop": s.grant_flop,
        "refillFlop": s.refill_flop,
        "rolling24hCapFlop": s.rolling24h_cap_flop,
        "minimumRefillSpendFlop": s.minimum_refill_spend_flop,
        "chatStarterAvailable": s.chat_starter_available,
        "chatStarterUrl": s.chat_starter_url,
        "cooldownSeconds": s.cooldown_seconds,
        "faucetUrl": s.faucet_url,
    })
}

fn stats_json(s: &flcore::stats::NetworkStats) -> Value {
    json!({
        "ok": true,
        "headBlock": s.head_block,
        "feeMultiplier": s.fee_multiplier,
        "readyMiners": s.ready_miners,
        "minEscrowFlop": s.min_escrow_flop,
        "recommendedDailyGrantFlop": s.recommended_daily_grant_flop,
        "updatedAt": s.updated_at,
        "gpusH100e": s.gpus_h100e,
        "gpuProviders": s.gpu_providers,
    })
}

fn miner_json(m: &flcore::stats::MinerInfo) -> Value {
    json!({
        "name": m.name,
        "operator": m.operator,
        "address": m.miner,
        "model": m.model,
        "ready": m.ready,
        "inProgress": m.in_progress,
        "latencyMs": m.latency_ms,
        "minEscrowFlop": m.min_escrow_flop,
    })
}

fn title_from_message(message: &str) -> String {
    let joined = message.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut out: String = joined.chars().take(48).collect();
    if joined.chars().count() > 48 {
        out.push('…');
    }
    out
}

/// Recursively merges `patch` over `base` (objects merged, scalars/arrays replaced).
fn json_merge(base: Value, patch: &Value) -> Value {
    match (base, patch) {
        (Value::Object(mut map), Value::Object(p)) => {
            for (k, v) in p {
                let old = map.remove(k).unwrap_or(Value::Null);
                map.insert(k.clone(), json_merge(old, v));
            }
            Value::Object(map)
        }
        (_, patch) => patch.clone(),
    }
}

// ---------------------------------------------------------------------------
// Wallet
// ---------------------------------------------------------------------------

/// Shared tail of wallet_create / wallet_import: derive the address, persist
/// the wallet + mnemonic, never return the mnemonic.
fn derive_and_store_wallet(
    state: &AppState,
    name: String,
    mnemonic: String,
) -> Result<WalletEntry, String> {
    let (address, public_key_hex) =
        match core("import_wallet", || flcore::wallet::import_wallet(&mnemonic)) {
            Ok(pair) => pair,
            Err(e) => return Err(e),
        };
    let wallet = WalletEntry {
        id: new_id(),
        name,
        address,
        public_key_hex,
        created_at: now_ms(),
        balance: None,
    };
    {
        let mut store = state.lock_store();
        if store.wallets.iter().any(|w| w.address == wallet.address) {
            return Err("This wallet is already in your list.".into());
        }
        if store.active_id.is_none() {
            store.active_id = Some(wallet.id.clone());
        }
        store.wallets.push(wallet.clone());
    }
    {
        let mut secrets = state.lock_secrets();
        secrets.mnemonics.insert(wallet.id.clone(), mnemonic);
    }
    state
        .save()
        .map_err(|e| format!("could not persist the wallet store: {e}"))?;
    Ok(wallet)
}

#[tauri::command]
pub fn wallet_list(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.lock_store();
    Ok(json!({
        "ok": true,
        "wallets": store.wallets.iter().map(wallet_json).collect::<Vec<_>>(),
        "activeId": store.active_id,
    }))
}

#[tauri::command]
pub fn wallet_create(
    state: State<'_, AppState>,
    words: u32,
    name: String,
) -> Result<Value, String> {
    let words = if words == 24 { 24 } else { 12 };
    let name = name.trim().to_string();
    let name = if name.is_empty() {
        let count = state.lock_store().wallets.len();
        format!("Account {}", count + 1)
    } else {
        name
    };
    let mnemonic = match core("generate_mnemonic", move || flcore::wallet::generate_mnemonic(words)) {
        Ok(m) => m,
        Err(e) => return fail(e),
    };
    let wallet = match derive_and_store_wallet(state.inner(), name, mnemonic.clone()) {
        Ok(w) => w,
        Err(e) => return fail(e),
    };
    // The mnemonic is returned to the UI exactly ONCE — the user writes it
    // down; afterwards only wallet_reveal exposes it again.
    Ok(json!({ "ok": true, "wallet": wallet_json(&wallet), "mnemonic": mnemonic }))
}

#[tauri::command]
pub fn wallet_import(
    state: State<'_, AppState>,
    mnemonic: String,
    name: String,
) -> Result<Value, String> {
    let mnemonic = mnemonic.trim().to_string();
    let word_count = mnemonic.split_whitespace().count();
    if word_count != 12 && word_count != 24 {
        return fail("A recovery phrase has 12 or 24 words.".into());
    }
    let valid = match core(
        "verify_mnemonic",
        || Ok::<bool, String>(flcore::wallet::verify_mnemonic(&mnemonic)),
    ) {
        Ok(v) => v,
        Err(e) => return fail(e),
    };
    if !valid {
        return fail("Invalid recovery phrase. Check every word against the BIP39 wordlist and try again.".into());
    }
    let name = name.trim().to_string();
    let name = if name.is_empty() {
        let count = state.lock_store().wallets.len();
        format!("Account {}", count + 1)
    } else {
        name
    };
    let wallet = match derive_and_store_wallet(state.inner(), name, mnemonic) {
        Ok(w) => w,
        Err(e) => return fail(e),
    };
    Ok(json!({ "ok": true, "wallet": wallet_json(&wallet) }))
}

#[tauri::command]
pub fn wallet_active(state: State<'_, AppState>) -> Result<Value, String> {
    let wallet = state.active_wallet();
    Ok(json!({ "ok": true, "wallet": wallet.as_ref().map(wallet_json) }))
}

#[tauri::command]
pub fn wallet_set_active(state: State<'_, AppState>, id: String) -> Result<Value, String> {
    {
        let mut store = state.lock_store();
        if !store.wallets.iter().any(|w| w.id == id) {
            return fail("Wallet not found.".into());
        }
        store.active_id = Some(id);
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist the wallet store: {e}"));
    }
    Ok(json!({ "ok": true }))
}

#[tauri::command]
pub fn wallet_reveal(state: State<'_, AppState>, id: String) -> Result<Value, String> {
    let mnemonic = state.lock_secrets().mnemonics.get(&id).cloned();
    match mnemonic {
        // Explicit reveal only — the UI gates this behind a confirmation step.
        Some(m) => Ok(json!({ "ok": true, "mnemonic": m })),
        None => fail("Wallet not found (or its seed phrase was not stored).".into()),
    }
}

#[tauri::command]
pub fn wallet_delete(state: State<'_, AppState>, id: String) -> Result<Value, String> {
    let active_id = {
        let mut store = state.lock_store();
        if !store.wallets.iter().any(|w| w.id == id) {
            return fail("Wallet not found.".into());
        }
        store.wallets.retain(|w| w.id != id);
        if store.active_id.as_deref() == Some(id.as_str()) {
            store.active_id = store.wallets.first().map(|w| w.id.clone());
        }
        store.active_id.clone()
    };
    {
        let mut secrets = state.lock_secrets();
        secrets.mnemonics.remove(&id);
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist the wallet store: {e}"));
    }
    Ok(json!({ "ok": true, "activeId": active_id }))
}

#[tauri::command]
pub async fn balance_refresh(state: State<'_, AppState>, id: String) -> Result<Value, String> {
    let address = {
        let store = state.lock_store();
        match store.wallets.iter().find(|w| w.id == id) {
            Some(w) => w.address.clone(),
            None => return fail("Wallet not found.".into()),
        }
    };
    let info = match tauri::async_runtime::spawn_blocking(move || {
        core("get_balance", move || flcore::rpc::get_balance(&address))
    })
    .await
    {
        Ok(Ok(info)) => info,
        Ok(Err(e)) => return fail(e),
        Err(e) => return fail(format!("balance refresh failed: {e}")),
    };
    let updated_at = now_ms();
    {
        let mut store = state.lock_store();
        match store.wallets.iter_mut().find(|w| w.id == id) {
            Some(w) => {
                w.balance = Some(BalanceCache {
                    free_flop: info.free_flop.clone(),
                    reserved_flop: info.reserved_flop.clone(),
                    nonce: info.nonce,
                    updated_at,
                });
            }
            None => return fail("Wallet not found.".into()),
        }
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist the wallet store: {e}"));
    }
    Ok(json!({
        "ok": true,
        "balance": {
            "address": info.address,
            "freeFlop": info.free_flop,
            "reservedFlop": info.reserved_flop,
            "freePlanck": info.free_planck,
            "nonce": info.nonce,
        },
        "updatedAt": updated_at,
    }))
}

// ---------------------------------------------------------------------------
// Faucet & stats
// ---------------------------------------------------------------------------

#[tauri::command]
pub async fn faucet_status() -> Result<Value, String> {
    match tauri::async_runtime::spawn_blocking(|| core("faucet_status", flcore::faucet::faucet_status))
        .await
    {
        Ok(Ok(s)) => Ok(faucet_status_json(&s)),
        Ok(Err(e)) => fail(e),
        Err(e) => fail(format!("faucet status failed: {e}")),
    }
}

#[tauri::command]
pub async fn faucet_claim(address: String) -> Result<Value, String> {
    let address = address.trim().to_string();
    if address.is_empty() {
        return fail("No wallet address to claim for. Create or import a wallet first.".into());
    }
    match tauri::async_runtime::spawn_blocking(move || {
        core("faucet_claim", move || flcore::faucet::faucet_claim(&address))
    })
    .await
    {
        Ok(Ok(c)) => Ok(json!({
            "ok": true,
            "granted": c.granted,
            "amountFlop": c.amount_flop,
            // When the server requires a captcha the UI shows a button that
            // opens the web faucet (open_external → opener plugin).
            "requiresWeb": c.requires_web,
            "url": c.url,
            "message": c.message,
        })),
        Ok(Err(e)) => fail(e),
        Err(e) => fail(format!("faucet claim failed: {e}")),
    }
}

#[tauri::command]
pub async fn stats_refresh() -> Result<Value, String> {
    match tauri::async_runtime::spawn_blocking(|| core("network_stats", flcore::stats::network_stats))
        .await
    {
        Ok(Ok(s)) => Ok(stats_json(&s)),
        Ok(Err(e)) => fail(e),
        Err(e) => fail(format!("stats refresh failed: {e}")),
    }
}

#[tauri::command]
pub async fn leaderboard() -> Result<Value, String> {
    match tauri::async_runtime::spawn_blocking(|| core("leaderboard", flcore::stats::leaderboard))
        .await
    {
        Ok(Ok(miners)) => Ok(json!({
            "ok": true,
            "miners": miners.iter().map(miner_json).collect::<Vec<_>>(),
        })),
        Ok(Err(e)) => fail(e),
        Err(e) => fail(format!("leaderboard failed: {e}")),
    }
}

// ---------------------------------------------------------------------------
// Airdrop tasks & guide (bundled data files)
// ---------------------------------------------------------------------------

#[tauri::command]
pub fn tasks_load(app: AppHandle) -> Result<Value, String> {
    Ok(tasks_load_impl(&read_resource(&app, "data/tasks.json", TASKS_FALLBACK)))
}

pub fn tasks_load_impl(content: &str) -> Value {
    let parsed: Value = match serde_json::from_str(content) {
        Ok(v) => v,
        Err(e) => return json!({ "ok": false, "error": format!("tasks.json is not valid JSON: {e}") }),
    };
    json!({
        "ok": true,
        "updatedAt": parsed.get("updatedAt").and_then(Value::as_str).unwrap_or(""),
        "tasks": parsed.get("tasks").and_then(Value::as_array).cloned().unwrap_or_default(),
    })
}

#[tauri::command]
pub fn guide_load(app: AppHandle) -> Result<Value, String> {
    Ok(guide_load_impl(&read_resource(&app, "data/guide.json", GUIDE_FALLBACK)))
}

pub fn guide_load_impl(content: &str) -> Value {
    let parsed: Value = match serde_json::from_str(content) {
        Ok(v) => v,
        Err(e) => return json!({ "ok": false, "error": format!("guide.json is not valid JSON: {e}") }),
    };
    json!({
        "ok": true,
        "updatedAt": parsed.get("updatedAt").and_then(Value::as_str).unwrap_or(""),
        "sections": parsed.get("sections").and_then(Value::as_array).cloned().unwrap_or_default(),
    })
}

#[tauri::command]
pub fn tasks_state_get(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.lock_store();
    let states = serde_json::to_value(&store.tasks_state).unwrap_or_else(|_| json!([]));
    Ok(json!({ "ok": true, "states": states }))
}

#[tauri::command]
pub fn tasks_state_set(
    state: State<'_, AppState>,
    task_id: String,
    done: bool,
) -> Result<Value, String> {
    let task_id = task_id.trim().to_string();
    if task_id.is_empty() {
        return fail("Missing task id.".into());
    }
    let (entry, done_count) = state.set_task_state(&task_id, done);
    if let Err(e) = state.save() {
        return fail(format!("could not persist task state: {e}"));
    }
    Ok(json!({ "ok": true, "state": entry, "doneCount": done_count }))
}

// ---------------------------------------------------------------------------
// AI chat (context-aware system prompt built in ai_context.rs)
// ---------------------------------------------------------------------------

#[tauri::command]
pub async fn ai_models(
    state: State<'_, AppState>,
    mut config: flcore::ai::AiProviderConfig,
) -> Result<Value, String> {
    // Saved API keys are never sent back to the UI — fall back to the stored
    // key when the frontend omitted it (e.g. after re-opening settings).
    if config.api_key.trim().is_empty() {
        config.api_key = state
            .lock_secrets()
            .ai_api_keys
            .get(&config.id)
            .cloned()
            .unwrap_or_default();
    }
    let provider_id = config.id.clone();
    match tauri::async_runtime::spawn_blocking(move || {
        core("ai_models", move || flcore::ai::ai_models(&config))
    })
    .await
    {
        Ok(Ok(models)) => Ok(json!({ "ok": true, "models": models, "providerId": provider_id })),
        Ok(Err(e)) => fail(e),
        Err(e) => fail(format!("model list failed: {e}")),
    }
}

/// Gathers the system-prompt context from the same data files + state the UI
/// uses: task progress, guide titles, active wallet + cached balance, and the
/// faucet/safety rules (tasks.json Safety category, defaulting to
/// ai_context::DEFAULT_RULES).
fn ai_context_inputs(app: &AppHandle, state: &AppState) -> (usize, usize, Vec<String>, Vec<String>) {
    let tasks: Value =
        serde_json::from_str(&read_resource(app, "data/tasks.json", TASKS_FALLBACK))
            .unwrap_or(Value::Null);
    let guide: Value =
        serde_json::from_str(&read_resource(app, "data/guide.json", GUIDE_FALLBACK))
            .unwrap_or(Value::Null);

    let tasks_done = state.lock_store().tasks_state.iter().filter(|t| t.done).count();
    let tasks_total = tasks
        .get("tasks")
        .and_then(Value::as_array)
        .map(|a| a.len())
        .unwrap_or(0);

    let mut guide_titles = Vec::new();
    if let Some(sections) = guide.get("sections").and_then(Value::as_array) {
        for s in sections {
            if let Some(t) = s.get("title").and_then(Value::as_str) {
                guide_titles.push(t.to_string());
            }
        }
    }

    let mut rules = Vec::new();
    if let Some(arr) = tasks.get("tasks").and_then(Value::as_array) {
        for t in arr {
            let cat = t.get("category").and_then(Value::as_str).unwrap_or("");
            if !cat.eq_ignore_ascii_case("safety") {
                continue;
            }
            let title = t.get("title").and_then(Value::as_str).unwrap_or("");
            let desc = t.get("description").and_then(Value::as_str).unwrap_or("");
            let rule = if desc.is_empty() {
                title.to_string()
            } else {
                format!("{title} — {desc}")
            };
            if !rule.trim().is_empty() {
                rules.push(rule);
            }
        }
    }
    (tasks_done, tasks_total, guide_titles, rules)
}

#[tauri::command]
pub async fn ai_chat(
    state: State<'_, AppState>,
    app: AppHandle,
    config_id: String,
    message: String,
    session_id: Option<String>,
) -> Result<Value, String> {
    let message = message.trim().to_string();
    if message.is_empty() {
        return fail("Message is empty.".into());
    }

    // 1) provider config + saved API key (never held across the flcore call)
    let (provider, api_key) = {
        let provider = {
            let store = state.lock_store();
            store
                .settings
                .ai_providers
                .iter()
                .find(|c| c.id == config_id)
                .cloned()
        };
        match provider {
            Some(p) => {
                let key = state
                    .lock_secrets()
                    .ai_api_keys
                    .get(&p.id)
                    .cloned()
                    .unwrap_or_default();
                (p, key)
            }
            None => {
                return fail("No AI provider configured. Add one in the AI tab first.".into())
            }
        }
    };
    if api_key.trim().is_empty() {
        return fail("This provider has no saved API key. Add it in the AI tab first.".into());
    }

    // 2) resolve the session (requested → latest → new)
    let now = now_ms();
    let (session_id, history) = {
        let mut store = state.lock_store();
        let known = session_id
            .as_deref()
            .filter(|id| store.sessions.iter().any(|s| s.id == *id))
            .map(|id| id.to_string());
        match known {
            Some(id) => {
                let history = store
                    .sessions
                    .iter()
                    .find(|s| s.id == id)
                    .map(|s| s.messages.clone())
                    .unwrap_or_default();
                (id, history)
            }
            None => {
                if let Some(latest) = store.sessions.first() {
                    let id = latest.id.clone();
                    let history = latest.messages.clone();
                    (id, history)
                } else {
                    let session = ChatSession {
                        id: format!("s-{}", new_id()),
                        title: "New chat".into(),
                        created_at: now,
                        updated_at: now,
                        messages: Vec::new(),
                    };
                    let id = session.id.clone();
                    store.sessions.insert(0, session);
                    (id, Vec::new())
                }
            }
        }
    };

    // 3) context-aware system prompt (same files + state as the UI)
    let (tasks_done, tasks_total, guide_titles, rules) = ai_context_inputs(&app, &state);
    let (wallet_name, wallet_addr, balance_flop) = match state.active_wallet() {
        Some(w) => (
            Some(w.name),
            Some(w.address),
            w.balance.map(|b| b.free_flop),
        ),
        None => (None, None, None),
    };
    let system = ai_context::build_system_prompt(
        tasks_done,
        tasks_total,
        &guide_titles,
        wallet_name.as_deref(),
        wallet_addr.as_deref(),
        balance_flop.as_deref(),
        &rules,
    );

    let mut messages: Vec<flcore::ai::AiMessage> = Vec::with_capacity(history.len() + 2);
    messages.push(flcore::ai::AiMessage {
        role: "system".into(),
        content: system,
    });
    for m in &history {
        messages.push(flcore::ai::AiMessage {
            role: m.role.clone(),
            content: m.content.clone(),
        });
    }
    messages.push(flcore::ai::AiMessage {
        role: "user".into(),
        content: message.clone(),
    });

    let config = flcore::ai::AiProviderConfig {
        id: provider.id.clone(),
        provider_type: provider.provider_type.clone(),
        base_url: provider.base_url.clone(),
        api_key,
        model: provider.model.clone(),
        temperature: provider.temperature,
        max_tokens: provider.max_tokens,
    };

    let result = match tauri::async_runtime::spawn_blocking(move || {
        core("ai_chat", move || flcore::ai::ai_chat(&config, &messages))
    })
    .await
    {
        Ok(Ok(r)) => r,
        Ok(Err(e)) => return fail(e),
        Err(e) => return fail(format!("AI request failed: {e}")),
    };

    // 4) append user + assistant messages to the session and persist
    let title = {
        let mut store = state.lock_store();
        let now = now_ms();
        if let Some(session) = store.sessions.iter_mut().find(|s| s.id == session_id) {
            if session.title == "New chat" {
                session.title = title_from_message(&message);
            }
            session.messages.push(ChatMessage {
                role: "user".into(),
                content: message.clone(),
            });
            session.messages.push(ChatMessage {
                role: "assistant".into(),
                content: result.content.clone(),
            });
            session.updated_at = now;
            session.title.clone()
        } else {
            String::new()
        }
    };
    if let Err(e) = state.save() {
        return fail(format!("could not persist the chat session: {e}"));
    }
    Ok(json!({
        "ok": true,
        "sessionId": session_id,
        "title": title,
        "reply": result.content,
        "model": result.model,
        "promptTokens": result.prompt_tokens,
        "completionTokens": result.completion_tokens,
    }))
}

#[tauri::command]
pub fn sessions_list(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.lock_store();
    let sessions = store.sessions.iter().map(session_json).collect::<Vec<_>>();
    Ok(json!({ "ok": true, "sessions": sessions }))
}

#[tauri::command]
pub fn session_new(state: State<'_, AppState>, title: Option<String>) -> Result<Value, String> {
    let now = now_ms();
    let session = ChatSession {
        id: format!("s-{}", new_id()),
        title: title.unwrap_or_else(|| "New chat".into()),
        created_at: now,
        updated_at: now,
        messages: Vec::new(),
    };
    {
        let mut store = state.lock_store();
        store.sessions.insert(0, session.clone());
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist chat sessions: {e}"));
    }
    Ok(json!({ "ok": true, "session": session_json(&session) }))
}

#[tauri::command]
pub fn session_delete(state: State<'_, AppState>, id: String) -> Result<Value, String> {
    {
        let mut store = state.lock_store();
        store.sessions.retain(|s| s.id != id);
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist chat sessions: {e}"));
    }
    Ok(json!({ "ok": true }))
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

#[tauri::command]
pub fn settings_get(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.lock_store();
    let settings = serde_json::to_value(&*store.settings).unwrap_or_else(|_| json!({}));
    Ok(json!({ "ok": true, "settings": settings }))
}

#[tauri::command]
pub fn settings_set(state: State<'_, AppState>, patch: Value) -> Result<Value, String> {
    apply_settings(state.inner(), &patch)
}

/// Pure logic, unit-testable without a Tauri app: merge the patch over the
/// current settings, lift `aiProviders[].apiKey` values into the secrets
/// store (they never live in store.json), then persist.
pub fn apply_settings(state: &AppState, patch: &Value) -> Result<Value, String> {
    let current = {
        let store = state.lock_store();
        serde_json::to_value(&*store.settings).unwrap_or_else(|_| json!({}))
    };
    let mut merged = json_merge(current, patch);

    let mut lifted: Vec<(String, String)> = Vec::new();
    if let Some(providers) = merged.get_mut("aiProviders").and_then(Value::as_array_mut) {
        for p in providers.iter_mut() {
            let id = p.get("id").and_then(Value::as_str).unwrap_or("").trim().to_string();
            if id.is_empty() {
                continue;
            }
            let key = p.get("apiKey").and_then(Value::as_str).unwrap_or("").trim().to_string();
            if let Some(obj) = p.as_object_mut() {
                obj.remove("apiKey");
            }
            lifted.push((id, key));
        }
    }
    if !lifted.is_empty() {
        let mut secrets = state.lock_secrets();
        for (id, key) in lifted {
            if key.is_empty() {
                secrets.ai_api_keys.remove(&id);
            } else {
                secrets.ai_api_keys.insert(id, key);
            }
        }
    }

    let settings: crate::state::Settings = match serde_json::from_value(merged) {
        Ok(s) => s,
        Err(e) => return fail(format!("invalid settings patch: {e}")),
    };
    {
        let mut store = state.lock_store();
        store.settings = settings.clone();
    }
    if let Err(e) = state.save() {
        return fail(format!("could not persist settings: {e}"));
    }
    Ok(json!({
        "ok": true,
        "settings": serde_json::to_value(&settings).unwrap_or_else(|_| json!({})),
    }))
}

// ---------------------------------------------------------------------------
// DID, notifications, external links
// ---------------------------------------------------------------------------

/// Generates a fresh Ed25519 did:key. The secret is shown ONCE (the user
/// saves it); it is not persisted by the desktop app.
#[tauri::command]
pub fn did_create() -> Result<Value, String> {
    match core("did_create", flcore::did::did_create) {
        Ok(k) => Ok(json!({ "ok": true, "did": k.did, "secret": k.secret_hex })),
        Err(e) => fail(e),
    }
}

fn post_notification(app: &AppHandle, title: &str, body: &str) -> Result<(), String> {
    use tauri_plugin_notification::NotificationExt;
    app.notification()
        .builder()
        .title(title)
        .body(body)
        .show()
        .map_err(|e| e.to_string())
}

#[tauri::command]
pub fn notif_test(
    app: AppHandle,
    title: Option<String>,
    body: Option<String>,
) -> Result<Value, String> {
    let title = title.unwrap_or_else(|| "FL Toolkit".into());
    let body = body.unwrap_or_else(|| "Notifications are working.".into());
    if let Err(e) = post_notification(&app, &title, &body) {
        return fail(e);
    }
    Ok(json!({ "ok": true }))
}

/// Fires the daily reminder (same copy as the Android Notifier). Driven by the
/// frontend clock while the app is running — see README for the limitation.
#[tauri::command]
pub fn notif_daily(state: State<'_, AppState>, app: AppHandle) -> Result<Value, String> {
    if !state.lock_store().settings.notifications.daily_reminder_enabled {
        return Ok(json!({ "ok": false, "error": "Daily reminder is disabled in Settings." }));
    }
    if let Err(e) = post_notification(
        &app,
        "Time for your FLOP session",
        "Run genuine inference on the testnet today to keep earning Agent vouchers.",
    ) {
        return fail(e);
    }
    Ok(json!({ "ok": true }))
}

#[tauri::command]
pub fn notif_snapshot(
    state: State<'_, AppState>,
    app: AppHandle,
    days_left: u32,
) -> Result<Value, String> {
    if !state.lock_store().settings.notifications.snapshot_alerts_enabled {
        return Ok(json!({ "ok": false, "error": "Snapshot alerts are disabled in Settings." }));
    }
    if let Err(e) = post_notification(
        &app,
        "Snapshot window approaching",
        &format!(
            "The FLOP testnet snapshot is expected in about {days_left} days. Make sure every task is done."
        ),
    ) {
        return fail(e);
    }
    Ok(json!({ "ok": true }))
}

/// Opens an external http(s) link with the opener plugin (system browser).
/// The frontend never calls plugin commands directly.
#[tauri::command]
pub fn open_external(app: AppHandle, url: String) -> Result<Value, String> {
    use tauri_plugin_opener::OpenerExt;
    let url = url.trim().to_string();
    if !(url.starts_with("https://") || url.starts_with("http://")) {
        return fail("Only http(s) links can be opened.".into());
    }
    match app.opener().open_url(url.as_str(), None::<&str>) {
        Ok(()) => Ok(json!({ "ok": true })),
        Err(e) => fail(e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // NOTE: the flcore functions are still todo!() stubs — these tests never
    // call flcore::*; they cover only this crate's own command-level logic.

    #[test]
    fn tasks_load_impl_parses_and_tolerates_missing_keys() {
        let v = tasks_load_impl(
            r#"{"updatedAt":"2026-12-07","tasks":[{"id":"setup-wallet","category":"Setup","title":"Create a dedicated FLOP testnet wallet"}]}"#,
        );
        assert!(v["ok"].as_bool().unwrap());
        assert_eq!(v["updatedAt"].as_str().unwrap(), "2026-12-07");
        assert_eq!(v["tasks"].as_array().unwrap().len(), 1);
        // missing tasks/updatedAt keys → tolerated
        let v2 = tasks_load_impl("{}");
        assert!(v2["ok"].as_bool().unwrap());
        assert_eq!(v2["tasks"].as_array().unwrap().len(), 0);
        // invalid JSON → {ok:false,error}
        let v3 = tasks_load_impl("not json");
        assert!(!v3["ok"].as_bool().unwrap());
        assert!(v3["error"].as_str().unwrap().contains("not valid JSON"));
    }

    #[test]
    fn guide_load_impl_sections_passthrough() {
        let v = guide_load_impl(
            r#"{"updatedAt":"2026-12-07","sections":[{"id":"start","title":"Getting started","intro":"...","steps":[]}]}"#,
        );
        assert!(v["ok"].as_bool().unwrap());
        let sections = v["sections"].as_array().unwrap();
        assert_eq!(sections.len(), 1);
        assert_eq!(sections[0]["title"].as_str().unwrap(), "Getting started");
    }

    #[test]
    fn fallback_data_files_are_valid_json() {
        assert!(tasks_load_impl(TASKS_FALLBACK)["ok"].as_bool().unwrap());
        assert!(guide_load_impl(GUIDE_FALLBACK)["ok"].as_bool().unwrap());
    }

    #[test]
    fn json_merge_overrides_scalars_keeps_siblings() {
        let base = json!({
            "firstRunDone": false,
            "notifications": { "dailyReminderEnabled": true, "reminderHour": 9 }
        });
        let patch = json!({ "firstRunDone": true, "notifications": { "reminderHour": 10 } });
        let merged = json_merge(base, &patch);
        assert_eq!(merged["firstRunDone"], json!(true));
        assert_eq!(merged["notifications"]["reminderHour"], json!(10));
        assert_eq!(merged["notifications"]["dailyReminderEnabled"], json!(true));
    }

    #[test]
    fn settings_patch_lifts_api_keys_into_secrets() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        let patch = json!({
            "firstRunDone": true,
            "activeAiConfigId": "ai1",
            "aiProviders": [
                { "id": "ai1", "type": "OpenRouter", "baseUrl": "https://openrouter.ai/api/v1",
                  "model": "openai/gpt-4o-mini", "temperature": 0.3, "maxTokens": 1024,
                  "apiKey": "sk-test-123" }
            ]
        });
        let r = apply_settings(&state, &patch).unwrap();
        assert!(r["ok"].as_bool().unwrap());
        // apiKey never echoed back to the frontend
        let providers = r["settings"]["aiProviders"].as_array().unwrap();
        assert_eq!(providers.len(), 1);
        assert!(providers[0].get("apiKey").is_none());
        // ...and it was lifted into the secrets store + persisted there
        assert_eq!(
            state.lock_secrets().ai_api_keys.get("ai1").unwrap(),
            "sk-test-123"
        );
        let text = std::fs::read_to_string(state.store_path()).unwrap();
        assert!(!text.contains("sk-test-123"));
        // visible after reload
        let reloaded = AppState::new(dir.path().to_path_buf());
        assert_eq!(
            reloaded.lock_store().settings.active_ai_config_id.as_deref(),
            Some("ai1")
        );
    }

    #[test]
    fn tasks_toggle_roundtrip() {
        let dir = tempfile::tempdir().unwrap();
        let state = AppState::new(dir.path().to_path_buf());
        let (entry, done_count) = state.set_task_state("setup-wallet", true);
        state.save().unwrap();
        assert!(entry.done);
        assert_eq!(done_count, 1);
        let reloaded = AppState::new(dir.path().to_path_buf());
        let t = reloaded
            .lock_store()
            .tasks_state
            .iter()
            .find(|t| t.task_id == "setup-wallet")
            .cloned()
            .unwrap();
        assert!(t.done);
    }

    #[test]
    fn chat_title_truncates_on_char_boundary() {
        let long = "word ".repeat(30);
        let title = title_from_message(&long);
        assert!(title.chars().count() <= 49);
        assert!(title.ends_with('…'));
        assert_eq!(title_from_message("hello"), "hello");
    }
}
