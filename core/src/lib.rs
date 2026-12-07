//! # flcore — shared Rust core of the FL (FLOP Network) toolkit
//!
//! One crate, two consumers:
//! - **Android** via JNI (`src/jni.rs`, built as `libflcore.so`). The Kotlin surface is
//!   `com.secretarrow.fl.core.rust.FlCore` in `android/app/src/main/java/.../core/rust/FlCore.kt`.
//! - **Desktop** (Tauri) links the crate directly (`crate-type = ["lib", ...]`).
//!
//! Every public JSON response uses one uniform envelope:
//! `{"ok":true, ...}` or `{"ok":false,"error":"..."}` — mirrored field-by-field by the
//! Kotlin payload classes in `FlCoreBridge.kt`. DO NOT change field names on one side
//! without the other.
//!
//! Endpoints (verified live 2026-12-07):
//! - RPC: `https://testnet.flop.network/` (Substrate JSON-RPC; chain "FLOP Testnet",
//!   ss58Format 42, 18 decimals, symbol FLOP)
//! - Faucet: `https://faucet.flop.network/limits` (GET, JSON), claim path
//!   `POST /v1/testnet/agent-claims` (captcha-gated; fall back to the web faucet)
//! - Stats: `https://flopmesh.com/api/miners` + `https://flopmesh.com/live`
//!   (community indexers, JSON), GPU market `https://gpus.flop.finance/api/snapshot.csv`
//!
//! System.Account storage (validated against three live accounts):
//! - key = twox128("System") ++ twox128("Account") ++ blake2_128(pubkey) ++ pubkey
//!   (Blake2_128Concat hasher — NOT the hashed 32-byte key)
//! - value = 80 bytes fixed-width little-endian (NO compact encoding):
//!   nonce u32 @0 | consumers u32 @4 | providers u32 @8 | sufficients u32 @12 |
//!   free u128 @16 | reserved u128 @32 | miscFrozen u128 @48 | feeFrozen u128 @64
//!
//! HTTP user agent: always the latest stable Chrome UA string (requirement);
//! currently `Chrome/159.0.0.0` in reduced form.

pub mod ai;
pub mod did;
pub mod faucet;
pub mod jni;
pub mod rpc;
pub mod ss58;
pub mod stats;
pub mod wallet;

/// Latest stable Chrome UA (reduced format, Android) — see module docs.
pub const UA_CHROME_ANDROID: &str =
    "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Mobile Safari/537.36";

/// Latest stable Chrome UA (reduced format, desktop Linux).
pub const UA_CHROME_DESKTOP: &str =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36";

/// Token decimals of the FLOP chain (from system_properties).
pub const FLOP_DECIMALS: u32 = 18;

/// SS58 prefix of the FLOP testnet (42).
pub const FLOP_SS58_FORMAT: u16 = 42;

/// Public RPC endpoint (HTTP; WebSocket also exists at wss://testnet.flop.network/).
pub const FLOP_RPC: &str = "https://testnet.flop.network/";

/// Faucet base URL.
pub const FAUCET_URL: &str = "https://faucet.flop.network";

/// OpenAI-compatible provider presets used by the AI client.
pub const AI_OPENROUTER_BASE: &str = "https://openrouter.ai/api/v1";
pub const AI_NIM_BASE: &str = "https://integrate.api.nvidia.com/v1";

/// Converts planck (u128, 18 decimals) to a decimal string of FLOP with up to 6 dp.
pub fn planck_to_flop_string(planck: u128) -> String {
    let unit = 10u128.pow(FLOP_DECIMALS);
    let whole = planck / unit;
    let frac = planck % unit;
    if frac == 0 {
        whole.to_string()
    } else {
        let mut frac = format!("{:018}", frac);
        frac.truncate(6);
        let frac = frac.trim_end_matches('0');
        if frac.is_empty() {
            whole.to_string()
        } else {
            format!("{}.{}", whole, frac)
        }
    }
}
