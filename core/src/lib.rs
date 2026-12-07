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
pub mod http;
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

#[cfg(test)]
mod tests {
    use super::*;

    /// Table-driven planck formatting checks. Every expected value was
    /// recomputed with python3 (decimal truncation to 6 dp, see scripts/).
    #[test]
    fn planck_to_flop_string_table() {
        let cases: &[(u128, &str)] = &[
            (0, "0"),
            // Dust below the 6th decimal collapses onto the whole part.
            (1, "0"),
            (10u128.pow(18), "1"),
            (15 * 10u128.pow(17), "1.5"),
            // 1.5 FLOP + 0.123456789012345678 FLOP -> 1.623456789... truncated.
            (15 * 10u128.pow(17) + 123_456_789_012_345_678, "1.623456"),
            (123_456_789_012_345_678, "0.123456"),
            (10u128.pow(17), "0.1"),
            (5 * 10u128.pow(17), "0.5"),
            (1_000_500_000_000_000_000, "1.0005"),
            (1_234_567_890_000_000_000, "1.234567"),
            (123_456_789_000_000_000_000, "123.456789"),
            // 1 planck above a whole number still shows the whole part.
            (10u128.pow(18) + 1, "1"),
            (2_700_000_000_000_000_000, "2.7"),
            // Live faucet balance fixture (block ~981k), python-verified.
            (75_907_110_919_971_123_336_661_901, "75907110.919971"),
        ];
        for (planck, expected) in cases {
            assert_eq!(&planck_to_flop_string(*planck), expected, "planck {planck}");
        }
    }

    /// Both UA constants must name the same stable Chrome major and stay
    /// non-empty — bump both together when a new stable ships.
    #[test]
    fn ua_constants_name_the_same_chrome_major() {
        for ua in [UA_CHROME_ANDROID, UA_CHROME_DESKTOP] {
            assert!(!ua.is_empty());
            let chrome = ua
                .split("Chrome/")
                .nth(1)
                .and_then(|rest| rest.split('.').next())
                .expect("Chrome/<major> segment in UA");
            assert!(!chrome.is_empty());
            assert!(
                chrome.chars().all(|c| c.is_ascii_digit()),
                "Chrome major is numeric: {chrome}"
            );
        }
        let android_major = UA_CHROME_ANDROID
            .split("Chrome/")
            .nth(1)
            .and_then(|r| r.split('.').next())
            .unwrap_or_default();
        let desktop_major = UA_CHROME_DESKTOP
            .split("Chrome/")
            .nth(1)
            .and_then(|r| r.split('.').next())
            .unwrap_or_default();
        assert_eq!(android_major, desktop_major, "UA majors must move together");
    }

    /// Chain constants the JNI layer bakes into `version` responses.
    #[test]
    fn chain_constants() {
        assert_eq!(FLOP_DECIMALS, 18);
        assert_eq!(FLOP_SS58_FORMAT, 42);
        assert!(FLOP_RPC.starts_with("https://"));
        assert!(FAUCET_URL.starts_with("https://"));
    }
}
