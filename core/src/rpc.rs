//! Substrate JSON-RPC client for the FLOP testnet (`https://testnet.flop.network/`).
//!
//! System.Account storage (validated against three live accounts, 2026-12-07):
//! - key = `twox128("System") ++ twox128("Account") ++ blake2_128(pubkey) ++ pubkey`
//!   (Twox128 prefix + **Blake2_128Concat** map hasher — NOT the 32-byte hashed key)
//! - value = 80 bytes fixed-width little-endian, NO compact encoding:
//!   `nonce u32 @0 | consumers u32 @4 | providers u32 @8 | sufficients u32 @12 |
//!    free u128 @16 | reserved u128 @32 | miscFrozen u128 @48 | feeFrozen u128 @64`

use blake2::digest::{Update, VariableOutput};
use serde_json::{json, Value};

/// Chain balance of one System.Account entry. Serialized camelCase to match
/// the Kotlin `BalancePayload` wire contract exactly.
#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountInfo {
    pub address: String,
    pub free_flop: String,
    pub reserved_flop: String,
    pub free_planck: String,
    pub nonce: u64,
}

/// Fixed-width System.Account value (little-endian, no compact encoding).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct AccountData {
    pub nonce: u32,
    pub consumers: u32,
    pub providers: u32,
    pub sufficients: u32,
    pub free: u128,
    pub reserved: u128,
    pub misc_frozen: u128,
    pub fee_frozen: u128,
}

/// twox128 = xxhash64(data, seed 0) ++ xxhash64(data, seed 1), little-endian.
pub fn twox128(data: &[u8]) -> [u8; 16] {
    let mut out = [0u8; 16];
    out[..8].copy_from_slice(&twox_hash::XxHash64::oneshot(0, data).to_le_bytes());
    out[8..].copy_from_slice(&twox_hash::XxHash64::oneshot(1, data).to_le_bytes());
    out
}

/// blake2b with a 16-byte digest (Substrate `Blake2_128` hasher).
pub fn blake2_128(data: &[u8]) -> Result<[u8; 16], String> {
    let mut out = [0u8; 16];
    let mut hasher =
        blake2::Blake2bVar::new(16).map_err(|e| format!("invalid blake2b digest size: {e}"))?;
    hasher.update(data);
    hasher
        .finalize_variable(&mut out)
        .map_err(|e| format!("blake2b finalize failed: {e}"))?;
    Ok(out)
}

/// System.Account storage key for a 32-byte public key (Blake2_128Concat).
pub fn system_account_storage_key(public: &[u8; 32]) -> Result<[u8; 80], String> {
    let mut key = [0u8; 80];
    key[..16].copy_from_slice(&twox128(b"System"));
    key[16..32].copy_from_slice(&twox128(b"Account"));
    key[32..48].copy_from_slice(&blake2_128(public)?);
    key[48..].copy_from_slice(public);
    Ok(key)
}

/// Decodes an 80-byte fixed-width System.Account value (little-endian).
/// Extra trailing bytes (if a future runtime ever appends some) are ignored.
pub fn decode_account_value(bytes: &[u8]) -> Result<AccountData, String> {
    if bytes.len() < 80 {
        return Err(format!(
            "System.Account value must be at least 80 bytes, got {}",
            bytes.len()
        ));
    }
    Ok(AccountData {
        nonce: le_u32(&bytes[0..4]),
        consumers: le_u32(&bytes[4..8]),
        providers: le_u32(&bytes[8..12]),
        sufficients: le_u32(&bytes[12..16]),
        free: le_u128(&bytes[16..32]),
        reserved: le_u128(&bytes[32..48]),
        misc_frozen: le_u128(&bytes[48..64]),
        fee_frozen: le_u128(&bytes[64..80]),
    })
}

/// Reads System.Account via state_getStorage (Blake2_128Concat key,
/// fixed-width decode). An account with no on-chain state reads as zero.
pub fn get_balance(address: &str) -> Result<AccountInfo, String> {
    let (_format, public) = crate::ss58::ss58_decode(address)?;
    let key = system_account_storage_key(&public)?;
    let result = rpc_call(
        "state_getStorage",
        json!([format!("0x{}", hex::encode(key))]),
    )?;
    let data = match result.as_str() {
        Some(hex_value) => {
            let raw = hex_value.strip_prefix("0x").unwrap_or(hex_value);
            let bytes = hex::decode(raw).map_err(|e| format!("invalid storage value hex: {e}"))?;
            decode_account_value(&bytes)?
        }
        None => AccountData::default(), // storage absent: account not on-chain yet
    };
    Ok(AccountInfo {
        address: address.to_string(),
        free_flop: crate::planck_to_flop_string(data.free),
        reserved_flop: crate::planck_to_flop_string(data.reserved),
        free_planck: data.free.to_string(),
        nonce: u64::from(data.nonce),
    })
}

/// Returns chain metadata (name, ss58 format, symbol, decimals) via
/// `system_chain` + `system_properties`. `tokenSymbol`/`tokenDecimals` may be
/// scalar or array depending on the runtime; both are handled.
pub fn chain_info() -> Result<serde_json::Value, String> {
    let chain = rpc_call("system_chain", json!([]))?
        .as_str()
        .map(str::to_string)
        .unwrap_or_else(|| "unknown".to_string());
    let props = rpc_call("system_properties", json!([]))?;
    Ok(json!({
        "chain": chain,
        "ss58Format": first_u64(&props, "ss58Format").unwrap_or(u64::from(crate::FLOP_SS58_FORMAT)),
        "tokenSymbol": first_string(&props, "tokenSymbol").unwrap_or_else(|| "FLOP".to_string()),
        "tokenDecimals": first_u64(&props, "tokenDecimals").unwrap_or(u64::from(crate::FLOP_DECIMALS)),
    }))
}

/// POSTs one JSON-RPC method (retrying once on transport errors).
fn rpc_call(method: &str, params: Value) -> Result<Value, String> {
    let body = json!({"jsonrpc": "2.0", "id": 1, "method": method, "params": params});
    let resp = crate::http::request(|c| c.post(crate::FLOP_RPC).json(&body))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("RPC {method} returned HTTP {status}"));
    }
    let v: Value = resp
        .json()
        .map_err(|e| format!("RPC {method} returned invalid JSON: {e}"))?;
    if let Some(err) = v.get("error").filter(|e| !e.is_null()) {
        return Err(format!("RPC {method} failed: {err}"));
    }
    Ok(v.get("result").cloned().unwrap_or(Value::Null))
}

fn le_u32(b: &[u8]) -> u32 {
    u32::from_le_bytes([b[0], b[1], b[2], b[3]])
}

fn le_u128(b: &[u8]) -> u128 {
    let mut a = [0u8; 16];
    a.copy_from_slice(&b[..16]);
    u128::from_le_bytes(a)
}

fn first_string(v: &Value, key: &str) -> Option<String> {
    match v.get(key) {
        Some(Value::String(s)) => Some(s.clone()),
        Some(Value::Array(a)) => a.first().and_then(|x| x.as_str()).map(str::to_string),
        _ => None,
    }
}

fn first_u64(v: &Value, key: &str) -> Option<u64> {
    match v.get(key) {
        Some(Value::Number(n)) => n.as_u64(),
        Some(Value::Array(a)) => a.first().and_then(|x| x.as_u64()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// FLOP faucet signer public key (live-validated).
    const FAUCET_PUB: [u8; 32] = [
        0x18, 0x09, 0x8f, 0xdc, 0x62, 0xcf, 0x4e, 0x1b, 0x65, 0xec, 0x83, 0x03, 0x07, 0x18, 0x0b,
        0xad, 0x84, 0xe1, 0x05, 0x61, 0xe8, 0x53, 0x18, 0x3f, 0x9d, 0x48, 0xc2, 0x4c, 0x08, 0x8d,
        0xa6, 0x25,
    ];

    /// Live System.Account storage key for the faucet signer (block ~981k).
    const STORAGE_KEY_FIXTURE: &str = "26aa394eea5630e07c48ae0c9558cef7b99d880ec681799c\
        0cf30e8886371da91c8b50ff941008b0d046b07c7ab6237918098fdc62cf4e1b65ec830307180bad84e\
        10561e853183f9d48c24c088da625";

    /// Live System.Account value for the faucet signer (80 bytes, ~block 981k):
    /// nonce=119948, providers=1, free=0x00003ec9f4ba739bb8a2f14b8d planck,
    /// reserved/miscFrozen/feeFrozen=0 (fixed-width little-endian, no compact).
    const STORAGE_VALUE_FIXTURE: &str = "8cd401000000000001000000000000008d4bf1a2b89b73ba\
        f4c93e00000000000000000000000000000000000000000000000000000000000000000000000000\
        00000000000000000000000000000000";

    #[test]
    fn twox128_matches_known_substrate_prefixes() {
        assert_eq!(
            hex::encode(twox128(b"System")),
            "26aa394eea5630e07c48ae0c9558cef7"
        );
        assert_eq!(
            hex::encode(twox128(b"Account")),
            "b99d880ec681799c0cf30e8886371da9"
        );
    }

    #[test]
    fn builds_live_validated_storage_key() {
        let key = system_account_storage_key(&FAUCET_PUB).expect("key");
        let expected: String = STORAGE_KEY_FIXTURE
            .chars()
            .filter(|c| !c.is_whitespace())
            .collect();
        assert_eq!(hex::encode(key), expected);
    }

    #[test]
    fn decodes_live_validated_storage_value() {
        let hex_str: String = STORAGE_VALUE_FIXTURE
            .chars()
            .filter(|c| !c.is_whitespace())
            .collect();
        let bytes = hex::decode(hex_str).expect("fixture hex");
        assert_eq!(bytes.len(), 80);
        let data = decode_account_value(&bytes).expect("decode");
        assert_eq!(data.nonce, 119948);
        assert_eq!(data.consumers, 0);
        assert_eq!(data.providers, 1);
        assert_eq!(data.sufficients, 0);
        // free is computed from bytes[16..32], little-endian:
        // 0x00003ec9f4ba739bb8a2f14b8d = 75,907,110.919971… FLOP.
        assert_eq!(data.free, 0x0000_3ec9_f4ba_739b_b8a2_f14b_8d);
        assert_eq!(data.reserved, 0);
        assert_eq!(data.misc_frozen, 0);
        assert_eq!(data.fee_frozen, 0);
        assert_eq!(crate::planck_to_flop_string(data.free), "75907110.919971");
        assert!(crate::planck_to_flop_string(data.free).starts_with("75907"));
    }

    #[test]
    fn rejects_short_storage_values() {
        assert!(decode_account_value(&[0u8; 79]).is_err());
        assert!(decode_account_value(&[]).is_err());
    }

    #[test]
    fn account_info_envelope_matches_kotlin_balance_payload() {
        // Field names are the wire contract with FlCoreBridge.kt
        // (BalancePayload); the JNI layer wraps this object in "ok": true.
        let info = AccountInfo {
            address: "5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY".to_string(),
            free_flop: "75907110.919971".to_string(),
            reserved_flop: "0".to_string(),
            free_planck: "75907110919971123336661901".to_string(),
            nonce: 119948,
        };
        let v = serde_json::to_value(&info).expect("serialize");
        assert_eq!(
            v["address"],
            json!("5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY")
        );
        assert_eq!(v["freeFlop"], json!("75907110.919971"));
        assert_eq!(v["reservedFlop"], json!("0"));
        assert_eq!(v["freePlanck"], json!("75907110919971123336661901"));
        assert_eq!(v["nonce"], json!(119948));
        assert_eq!(v.as_object().map(|m| m.len()), Some(5));
        // Roundtrip: the exact Kotlin wire JSON deserializes back.
        let wire = r#"{"address":"5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY",
            "freeFlop":"1.5","reservedFlop":"0","freePlanck":"1500000000000000000","nonce":3}"#;
        let back: AccountInfo = serde_json::from_str(wire).expect("deserialize");
        assert_eq!(back.free_flop, "1.5");
        assert_eq!(back.free_planck, "1500000000000000000");
        assert_eq!(back.nonce, 3);
    }
}
