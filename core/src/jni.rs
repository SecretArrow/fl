//! JNI exports for Android. Every method returns the uniform JSON envelope and
//! matches com.secretarrow.fl.core.rust.FlCore exactly. Panics must be caught and
//! converted to {"ok":false,"error":...}.
//!
//! Contract (mirrors FlCoreBridge.kt):
//! - success: `{"ok":true, ...payload}` — field names below match the Kotlin
//!   payload classes field-for-field;
//! - failure: `{"ok":false,"error":"message"}`;
//! - every export is synchronous and panic-guarded; no tokio, no tasks.
//!
//! The payload builders are plain functions so the envelope logic is unit
//! testable without a JVM; only the thin `Java_com_secretarrow_fl_core_rust_FlCore_*`
//! shims touch `JNIEnv`.

use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use serde_json::{json, Value};

use crate::{ai, did, faucet, rpc, stats, wallet};

/// Wraps `std::panic::catch_unwind` so a core panic can never unwind into the
/// JVM (that aborts the process on Android); it becomes an error envelope.
fn catch_panics<F: FnOnce() -> String>(build: F) -> String {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(build))
        .unwrap_or_else(|_| error_envelope("internal error: Rust core panicked"))
}

/// Uniform failure envelope: {"ok":false,"error":...}.
pub(crate) fn error_envelope(message: &str) -> String {
    json!({ "ok": false, "error": message }).to_string()
}

/// Uniform success envelope: payload fields + `"ok": true`.
pub(crate) fn envelope(result: Result<Value, String>) -> String {
    match result {
        Ok(mut payload) => {
            let Some(map) = payload.as_object_mut() else {
                return error_envelope("payload was not a JSON object");
            };
            map.insert("ok".to_string(), Value::Bool(true));
            payload.to_string()
        }
        Err(e) => error_envelope(&e),
    }
}

/// Serializes a payload struct (already camelCase) into a JSON object value.
fn to_object<T: serde::Serialize>(payload: &T) -> Result<Value, String> {
    serde_json::to_value(payload).map_err(|e| format!("serialization failed: {e}"))
}

/// Reads a Java string argument into a Rust String.
fn read_string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s)
        .map(|j| String::from(j))
        .map_err(|e| format!("invalid Java string argument: {e}"))
}

/// Writes a Rust String back as a new Java string (null only on OOM).
fn write_string(env: &mut JNIEnv, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(j) => j.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

// --- pure payload builders (unit-testable, no JNIEnv) ----------------------

/// Version/chain metadata. Constants only — a version call must stay cheap
/// and offline-safe; the Kotlin `CoreVersionPayload.toModel()` defaults match.
pub(crate) fn version_payload() -> Result<Value, String> {
    Ok(json!({
        "version": env!("CARGO_PKG_VERSION"),
        "network": "flop_testnet",
        "chain": "FLOP Testnet",
        "ss58Format": crate::FLOP_SS58_FORMAT,
        "tokenSymbol": "FLOP",
        "tokenDecimals": crate::FLOP_DECIMALS,
    }))
}

/// MnemonicPayload: {"ok":true,"mnemonic":"..."}.
pub(crate) fn generate_mnemonic_payload(words: jint) -> Result<Value, String> {
    let words = u32::try_from(words)
        .map_err(|_| format!("mnemonic word count must be 12 or 24, got {words}"))?;
    let mnemonic = wallet::generate_mnemonic(words)?;
    Ok(json!({ "mnemonic": mnemonic }))
}

/// VerifyPayload: {"ok":true,"valid":true|false}.
pub(crate) fn verify_mnemonic_payload(mnemonic: &str) -> Result<Value, String> {
    Ok(json!({ "valid": wallet::verify_mnemonic(mnemonic) }))
}

/// WalletPayload: {"ok":true,"address":"5...","publicKey":"<hex>"}.
pub(crate) fn import_wallet_payload(mnemonic: &str) -> Result<Value, String> {
    let (address, public_key) = wallet::import_wallet(mnemonic)?;
    Ok(json!({ "address": address, "publicKey": public_key }))
}

/// BalancePayload fields (address/freeFlop/reservedFlop/freePlanck/nonce) —
/// `AccountInfo` is already serialized camelCase to match.
pub(crate) fn balance_payload(address: &str) -> Result<Value, String> {
    to_object(&rpc::get_balance(address)?)
}

/// FaucetStatusPayload fields — `FaucetStatus` is already camelCase.
pub(crate) fn faucet_status_payload() -> Result<Value, String> {
    to_object(&faucet::faucet_status()?)
}

/// FaucetClaimPayload fields — `FaucetClaim` is already camelCase.
pub(crate) fn faucet_claim_payload(address: &str) -> Result<Value, String> {
    to_object(&faucet::faucet_claim(address)?)
}

/// NetworkStatsPayload fields — `NetworkStats` is already camelCase.
pub(crate) fn network_stats_payload() -> Result<Value, String> {
    to_object(&stats::network_stats()?)
}

/// LeaderboardPayload: {"ok":true,"miners":[MinerPayload...]}.
pub(crate) fn leaderboard_payload() -> Result<Value, String> {
    let miners = to_object(&stats::leaderboard()?)?;
    Ok(json!({ "miners": miners }))
}

/// AiChatPayload fields (content/model/promptTokens/completionTokens) —
/// `AiChatResult` is already camelCase.
pub(crate) fn ai_chat_payload(config_json: &str, messages_json: &str) -> Result<Value, String> {
    let config: ai::AiProviderConfig = serde_json::from_str(config_json)
        .map_err(|e| format!("invalid AI provider config: {e}"))?;
    let messages: Vec<ai::AiMessage> =
        serde_json::from_str(messages_json).map_err(|e| format!("invalid AI messages: {e}"))?;
    to_object(&ai::ai_chat(&config, &messages)?)
}

/// AiModelsPayload: {"ok":true,"models":[...]}.
pub(crate) fn ai_models_payload(config_json: &str) -> Result<Value, String> {
    let config: ai::AiProviderConfig = serde_json::from_str(config_json)
        .map_err(|e| format!("invalid AI provider config: {e}"))?;
    let models = ai::ai_models(&config)?;
    Ok(json!({ "models": models }))
}

/// DidPayload: {"ok":true,"did":"did:key:z6Mk...","secret":"<hex>"}.
pub(crate) fn did_create_payload() -> Result<Value, String> {
    let pair = did::did_create()?;
    Ok(json!({ "did": pair.did, "secret": pair.secret_hex }))
}

/// SignaturePayload: {"ok":true,"signature":"<base64>"}.
pub(crate) fn did_sign_payload(secret_hex: &str, message: &str) -> Result<Value, String> {
    Ok(json!({ "signature": did::did_sign(secret_hex, message)? }))
}

/// UrlPayload: {"ok":true,"url":"https://technocore.chat/..."}.
pub(crate) fn technocore_url_payload(
    secret_hex: &str,
    room: &str,
    nick: &str,
    text: &str,
) -> Result<Value, String> {
    Ok(json!({ "url": did::technocore_signed_url(secret_hex, room, nick, text)? }))
}

// --- JNI exports (exact FlCore.kt surface) ---------------------------------

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_panics(|| envelope(version_payload()));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeGenerateMnemonic(
    mut env: JNIEnv,
    _class: JClass,
    words: jint,
) -> jstring {
    let response = catch_panics(|| envelope(generate_mnemonic_payload(words)));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeVerifyMnemonic(
    mut env: JNIEnv,
    _class: JClass,
    mnemonic: JString,
) -> jstring {
    let response = catch_panics(|| match read_string(&mut env, &mnemonic) {
        Ok(m) => envelope(verify_mnemonic_payload(&m)),
        Err(e) => error_envelope(&e),
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeImportWallet(
    mut env: JNIEnv,
    _class: JClass,
    mnemonic: JString,
) -> jstring {
    let response = catch_panics(|| match read_string(&mut env, &mnemonic) {
        Ok(m) => envelope(import_wallet_payload(&m)),
        Err(e) => error_envelope(&e),
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeBalance(
    mut env: JNIEnv,
    _class: JClass,
    address: JString,
) -> jstring {
    let response = catch_panics(|| match read_string(&mut env, &address) {
        Ok(a) => envelope(balance_payload(&a)),
        Err(e) => error_envelope(&e),
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeFaucetStatus(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_panics(|| envelope(faucet_status_payload()));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeFaucetClaim(
    mut env: JNIEnv,
    _class: JClass,
    address: JString,
) -> jstring {
    let response = catch_panics(|| match read_string(&mut env, &address) {
        Ok(a) => envelope(faucet_claim_payload(&a)),
        Err(e) => error_envelope(&e),
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeNetworkStats(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_panics(|| envelope(network_stats_payload()));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeLeaderboard(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_panics(|| envelope(leaderboard_payload()));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeAiChat(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
    messages_json: JString,
) -> jstring {
    let response = catch_panics(|| {
        let config = read_string(&mut env, &config_json);
        let messages = read_string(&mut env, &messages_json);
        match (config, messages) {
            (Ok(c), Ok(m)) => envelope(ai_chat_payload(&c, &m)),
            (Err(e), _) | (_, Err(e)) => error_envelope(&e),
        }
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeAiModels(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
) -> jstring {
    let response = catch_panics(|| match read_string(&mut env, &config_json) {
        Ok(c) => envelope(ai_models_payload(&c)),
        Err(e) => error_envelope(&e),
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeDidCreate(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let response = catch_panics(|| envelope(did_create_payload()));
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeDidSign(
    mut env: JNIEnv,
    _class: JClass,
    secret_hex: JString,
    message: JString,
) -> jstring {
    let response = catch_panics(|| {
        let secret = read_string(&mut env, &secret_hex);
        let message = read_string(&mut env, &message);
        match (secret, message) {
            (Ok(s), Ok(m)) => envelope(did_sign_payload(&s, &m)),
            (Err(e), _) | (_, Err(e)) => error_envelope(&e),
        }
    });
    write_string(&mut env, &response)
}

#[no_mangle]
pub extern "system" fn Java_com_secretarrow_fl_core_rust_FlCore_nativeTechnocoreSignedUrl(
    mut env: JNIEnv,
    _class: JClass,
    secret_hex: JString,
    room: JString,
    nick: JString,
    text: JString,
) -> jstring {
    let response = catch_panics(|| {
        let secret = read_string(&mut env, &secret_hex);
        let room = read_string(&mut env, &room);
        let nick = read_string(&mut env, &nick);
        let text = read_string(&mut env, &text);
        match (secret, room, nick, text) {
            (Ok(s), Ok(r), Ok(n), Ok(t)) => envelope(technocore_url_payload(&s, &r, &n, &t)),
            (Err(e), _, _, _) | (_, Err(e), _, _) | (_, _, Err(e), _) | (_, _, _, Err(e)) => {
                error_envelope(&e)
            }
        }
    });
    write_string(&mut env, &response)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// RFC 8032 §7.1 TEST 1 secret + message "".
    const T1_SECRET: &str = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60";
    const T1_SIG_B64: &str =
        "5VZDAMNgrHKQhuLMgG6CioSHfx645dl02HPgZSJJAVVfuIIVkKM7rMYeOXAc+bRr0lv18FlbviRlUUFDjnoQCw==";

    fn parse(s: &str) -> Value {
        serde_json::from_str(s).expect("envelope JSON parses")
    }

    #[test]
    fn error_envelope_matches_kotlin_shape() {
        let v = parse(&error_envelope("boom"));
        assert_eq!(v["ok"], json!(false));
        assert_eq!(v["error"], json!("boom"));
    }

    #[test]
    fn envelope_merges_ok_into_payload_objects() {
        let v = parse(&envelope(Ok(json!({ "signature": "abc" }))));
        assert_eq!(v["ok"], json!(true));
        assert_eq!(v["signature"], json!("abc"));
        // A non-object payload degrades to an error envelope, never a panic.
        assert_eq!(parse(&envelope(Ok(json!(1))))["ok"], json!(false));
    }

    #[test]
    fn version_payload_matches_core_version_payload_fields() {
        let v = parse(&envelope(version_payload()));
        for key in [
            "ok",
            "version",
            "network",
            "chain",
            "ss58Format",
            "tokenSymbol",
            "tokenDecimals",
        ] {
            assert!(v.get(key).is_some(), "missing field {key}");
        }
        assert_eq!(v["ok"], json!(true));
        assert_eq!(v["network"], json!("flop_testnet"));
        assert_eq!(v["chain"], json!("FLOP Testnet"));
        assert_eq!(v["ss58Format"], json!(crate::FLOP_SS58_FORMAT));
        assert_eq!(v["tokenSymbol"], json!("FLOP"));
        assert_eq!(v["tokenDecimals"], json!(crate::FLOP_DECIMALS));
        assert!(!v["version"].as_str().unwrap_or("").is_empty());
    }

    #[test]
    fn mnemonic_payload_roundtrip() {
        let v = parse(&envelope(generate_mnemonic_payload(12)));
        let mnemonic = v["mnemonic"].as_str().expect("mnemonic");
        assert_eq!(mnemonic.split_whitespace().count(), 12);
        let verify = parse(&envelope(verify_mnemonic_payload(mnemonic)));
        assert_eq!(verify["valid"], json!(true));
        let wallet = parse(&envelope(import_wallet_payload(mnemonic)));
        assert!(wallet["address"].as_str().unwrap_or("").starts_with('5'));
        assert_eq!(wallet["publicKey"].as_str().unwrap_or("").len(), 64);
    }

    #[test]
    fn mnemonic_payload_rejects_bad_word_counts() {
        for words in [11, 15, 24 + 1, -1] {
            let v = parse(&envelope(generate_mnemonic_payload(words)));
            assert_eq!(v["ok"], json!(false), "words {words}");
            assert!(v["error"].as_str().is_some(), "words {words}");
        }
    }

    #[test]
    fn verify_mnemonic_payload_rejects_garbage() {
        let v = parse(&envelope(verify_mnemonic_payload("not a mnemonic")));
        assert_eq!(v["ok"], json!(true)); // the call succeeded
        assert_eq!(v["valid"], json!(false)); // the phrase is invalid
        let v = parse(&envelope(import_wallet_payload("not a mnemonic")));
        assert_eq!(v["ok"], json!(false));
    }

    #[test]
    fn did_payloads_are_self_consistent() {
        let created = parse(&envelope(did_create_payload()));
        let did = created["did"].as_str().expect("did");
        let secret = created["secret"].as_str().expect("secret");
        assert!(did.starts_with("did:key:z6Mk"));
        assert_eq!(secret.len(), 64);
        // did_sign matches the RFC 8032 vector through the payload builder.
        let signed = parse(&envelope(did_sign_payload(T1_SECRET, "")));
        assert_eq!(signed["signature"], json!(T1_SIG_B64));
    }

    #[test]
    fn technocore_url_payload_builds_signed_urls() {
        let v = parse(&envelope(technocore_url_payload(
            T1_SECRET,
            "flop-agents",
            "alice",
            "gm FLOP holders",
        )));
        let url = v["url"].as_str().expect("url");
        assert!(url.starts_with("https://technocore.chat/r/flop-agents/say-signed/"));
        let v = parse(&envelope(technocore_url_payload("zz", "r", "n", "t")));
        assert_eq!(v["ok"], json!(false));
    }

    #[test]
    fn ai_payloads_reject_malformed_json() {
        let v = parse(&envelope(ai_chat_payload("{", "[]")));
        assert_eq!(v["ok"], json!(false));
        let v = parse(&envelope(ai_models_payload("not json")));
        assert_eq!(v["ok"], json!(false));
    }
}
