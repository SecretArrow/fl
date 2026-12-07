//! Ed25519 did:key identity for the technocore.chat signed lane.
//!
//! - `did:key:z` + base58btc(multicodec `0xed 0x01` ++ 32-byte public key)
//!   (Bitcoin alphabet, no extra checksum), so Ed25519 DIDs always start with
//!   `did:key:z6Mk…`.
//! - Signatures are standard Ed25519 (RFC 8032), returned as base64.
//! - Signed technocore say-URL:
//!   `https://technocore.chat/r/<room>/say-signed/<did>/<sig>/<nonce>/<text>`
//!   where the signed payload is `"<nonce>:<nick>:<text>"` (nonce = unix
//!   seconds at call time; the server checks nonce freshness to block
//!   replay). Path components are percent-encoded. The payload format is an
//!   in-repo assumption — no server spec was available to validate against.

use std::time::{SystemTime, UNIX_EPOCH};

use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};

/// The `did:key` scheme prefix (base58btc multibase).
pub const DID_KEY_PREFIX: &str = "did:key:z";

/// multicodec code prefix for `ed25519-pub`.
const ED25519_MULTICODEC: [u8; 2] = [0xed, 0x01];

#[derive(Debug, Clone)]
pub struct DidKeyPair {
    pub did: String,
    pub secret_hex: String,
}

/// Generates a fresh Ed25519 did:key (did:key:z6Mk...).
pub fn did_create() -> Result<DidKeyPair, String> {
    let mut rng = rand::thread_rng();
    let signing = SigningKey::generate(&mut rng);
    let secret_hex = hex::encode(signing.to_bytes());
    let did = did_from_public(&signing.verifying_key().to_bytes())?;
    Ok(DidKeyPair { did, secret_hex })
}

/// Builds the did:key string for a 32-byte Ed25519 public key.
pub fn did_from_public(public: &[u8; 32]) -> Result<String, String> {
    let mut data = Vec::with_capacity(ED25519_MULTICODEC.len() + public.len());
    data.extend_from_slice(&ED25519_MULTICODEC);
    data.extend_from_slice(public);
    Ok(format!(
        "{DID_KEY_PREFIX}{}",
        bs58::encode(&data).into_string()
    ))
}

/// Validates a did:key string and returns the Ed25519 public key it encodes.
pub fn public_from_did(did: &str) -> Result<[u8; 32], String> {
    let encoded = did
        .strip_prefix(DID_KEY_PREFIX)
        .ok_or_else(|| format!("not a did:key string: {did}"))?;
    let data = bs58::decode(encoded)
        .into_vec()
        .map_err(|e| format!("invalid did:key base58: {e}"))?;
    if data.len() != ED25519_MULTICODEC.len() + 32 {
        return Err(format!(
            "did:key must encode {} bytes, got {}",
            ED25519_MULTICODEC.len() + 32,
            data.len()
        ));
    }
    if data[..2] != ED25519_MULTICODEC[..] {
        return Err("did:key does not encode an Ed25519 public key".to_string());
    }
    let mut public = [0u8; 32];
    public.copy_from_slice(&data[2..]);
    Ok(public)
}

/// Signs a message with the Ed25519 key given as hex; returns base64 signature.
pub fn did_sign(secret_hex: &str, message: &str) -> Result<String, String> {
    let signing = signing_key_from_hex(secret_hex)?;
    Ok(base64_encode(&signing.sign(message.as_bytes()).to_bytes()))
}

/// Verifies a base64 Ed25519 signature against a did:key (or public key hex).
pub fn did_verify(did_or_hex: &str, message: &str, signature_b64: &str) -> Result<bool, String> {
    let public = if did_or_hex.starts_with(DID_KEY_PREFIX) {
        public_from_did(did_or_hex)?
    } else {
        let bytes = hex::decode(did_or_hex).map_err(|e| format!("invalid public key hex: {e}"))?;
        let mut public = [0u8; 32];
        if bytes.len() != 32 {
            return Err(format!("public key must be 32 bytes, got {}", bytes.len()));
        }
        public.copy_from_slice(&bytes);
        public
    };
    let verifying =
        VerifyingKey::from_bytes(&public).map_err(|e| format!("invalid public key: {e}"))?;
    let signature = base64_decode(signature_b64)?;
    if signature.len() != 64 {
        return Err(format!(
            "signature must be 64 bytes, got {}",
            signature.len()
        ));
    }
    let signature = Signature::from_bytes(&{
        let mut sig = [0u8; 64];
        sig.copy_from_slice(&signature);
        sig
    });
    Ok(verifying.verify(message.as_bytes(), &signature).is_ok())
}

/// Builds a technocore signed-say URL:
/// https://technocore.chat/r/<room>/say-signed/<did>/<sig>/<nonce>/<text>
pub fn technocore_signed_url(
    secret_hex: &str,
    room: &str,
    nick: &str,
    text: &str,
) -> Result<String, String> {
    let signing = signing_key_from_hex(secret_hex)?;
    let did = did_from_public(&signing.verifying_key().to_bytes())?;
    let nonce = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_err(|e| format!("system clock before the unix epoch: {e}"))?
        .as_secs();
    let payload = format!("{nonce}:{nick}:{text}");
    let signature = base64_encode(&signing.sign(payload.as_bytes()).to_bytes());
    Ok(format!(
        "https://technocore.chat/r/{}/say-signed/{}/{}/{}/{}",
        url_encode(room),
        url_encode(&did),
        url_encode(&signature),
        nonce,
        url_encode(text),
    ))
}

/// Parses the hex secret into an Ed25519 signing key.
fn signing_key_from_hex(secret_hex: &str) -> Result<SigningKey, String> {
    let bytes = hex::decode(secret_hex).map_err(|e| format!("invalid secret key hex: {e}"))?;
    if bytes.len() != 32 {
        return Err(format!("secret key must be 32 bytes, got {}", bytes.len()));
    }
    let mut secret = [0u8; 32];
    secret.copy_from_slice(&bytes);
    Ok(SigningKey::from_bytes(&secret))
}

/// Percent-encodes a URL path component (RFC 3986 unreserved chars + `:`,
/// which is safe inside a path segment, stay literal).
fn url_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for byte in s.as_bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' | b':' => {
                out.push(*byte as char);
            }
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

/// Standard base64 (RFC 4648, with padding).
fn base64_encode(data: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(data.len().div_ceil(3) * 4);
    for chunk in data.chunks(3) {
        let n = u32::from(chunk[0]) << 16
            | u32::from(*chunk.get(1).unwrap_or(&0)) << 8
            | u32::from(*chunk.get(2).unwrap_or(&0));
        out.push(ALPHABET[(n >> 18) as usize & 0x3f] as char);
        out.push(ALPHABET[(n >> 12) as usize & 0x3f] as char);
        out.push(if chunk.len() > 1 {
            ALPHABET[(n >> 6) as usize & 0x3f] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            ALPHABET[n as usize & 0x3f] as char
        } else {
            '='
        });
    }
    out
}

/// Standard base64 decode (padding optional, rejects other characters).
fn base64_decode(s: &str) -> Result<Vec<u8>, String> {
    const REVERSE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let value = |c: u8| REVERSE.iter().position(|&x| x == c).map(|i| i as u32);
    let mut out = Vec::new();
    let mut acc: u32 = 0;
    let mut bits: u32 = 0;
    for &c in s.as_bytes() {
        if c == b'=' {
            break;
        }
        let v = value(c).ok_or_else(|| format!("invalid base64 byte 0x{c:02x}"))?;
        acc = (acc << 6) | v;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// RFC 8032 §7.1 TEST 1 (secret, public, message "", signature).
    const T1_SECRET: &str = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60";
    const T1_PUBLIC: &str = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    /// base64(e5564300…100b), python3-verified.
    const T1_SIG_B64: &str =
        "5VZDAMNgrHKQhuLMgG6CioSHfx645dl02HPgZSJJAVVfuIIVkKM7rMYeOXAc+bRr0lv18FlbviRlUUFDjnoQCw==";
    /// did:key of the RFC 8032 TEST 1 public key, base58btc cross-checked.
    const T1_DID: &str = "did:key:z6MktwupdmLXVVqTzCw4i46r4uGyosGXRnR3XjN4Zq7oMMsw";

    /// RFC 8032 §7.1 TEST 2 (secret, message 0x72, signature), openssl-verified.
    const T2_SECRET: &str = "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb";
    const T2_SIG_B64: &str =
        "kqAJqfDUyrhyDoILX2QlQKKye1QWUD+Ps3YiI+vbadoIWsHkPhWZbkWPNhPQ8R2MOHsurrQwKu6wDSkWErsMAA==";

    #[test]
    fn did_from_public_matches_reference_vector() {
        let mut public = [0u8; 32];
        public.copy_from_slice(&hex::decode(T1_PUBLIC).expect("hex"));
        assert_eq!(did_from_public(&public).expect("did"), T1_DID);
        // Every Ed25519 did:key starts with z6Mk (multicodec 0xed 0x01).
        assert!(T1_DID.starts_with("did:key:z6Mk"));
    }

    #[test]
    fn did_roundtrips_through_public_from_did() {
        let mut public = [0u8; 32];
        public.copy_from_slice(&hex::decode(T1_PUBLIC).expect("hex"));
        let did = did_from_public(&public).expect("did");
        assert_eq!(public_from_did(&did).expect("roundtrip"), public);
        // Wrong scheme, bad base58, wrong length and non-Ed25519 keys fail.
        assert!(public_from_did("did:web:example.com").is_err());
        assert!(public_from_did("did:key:z0O0I0l").is_err());
        let mut short = did_from_public(&public).expect("did");
        short.pop();
        assert!(public_from_did(&short).is_err());
        // secp256k1 multicodec (0xe7 0x01) is rejected.
        assert!(public_from_did("did:key:zQ3s").is_err());
    }

    #[test]
    fn did_sign_matches_rfc8032_vectors() {
        assert_eq!(did_sign(T1_SECRET, "").expect("sign"), T1_SIG_B64);
        // RFC 8032 TEST 2 message is the single byte 0x72 = 'r'.
        assert_eq!(did_sign(T2_SECRET, "r").expect("sign"), T2_SIG_B64);
        // Bad secret hex and wrong lengths are rejected.
        assert!(did_sign("zz", "m").is_err());
        assert!(did_sign("abcd", "m").is_err());
    }

    #[test]
    fn did_verify_roundtrips() {
        assert!(did_verify(
            T1_DID,
            "hello",
            &did_sign(T1_SECRET, "hello").expect("sign")
        )
        .expect("verify"));
        assert!(!did_verify(
            T1_DID,
            "tampered",
            &did_sign(T1_SECRET, "hello").expect("sign")
        )
        .expect("verify"));
        // The RFC 8032 vector also verifies through the hex public key.
        assert!(did_verify(T1_PUBLIC, "", T1_SIG_B64).expect("verify"));
        assert!(did_verify(T1_DID, "", T1_SIG_B64).expect("verify"));
        assert!(!did_verify(T1_DID, "x", T1_SIG_B64).expect("verify"));
    }

    #[test]
    fn did_create_makes_valid_did_keys() {
        let a = did_create().expect("create");
        let b = did_create().expect("create");
        assert!(a.did.starts_with("did:key:z6Mk"));
        assert_ne!(a.did, b.did, "fresh keys must differ");
        assert_ne!(a.secret_hex, b.secret_hex);
        assert_eq!(a.secret_hex.len(), 64);
        // The secret matches the DID's public key (roundtrip through sign).
        assert!(did_verify(
            &a.did,
            "ping",
            &did_sign(&a.secret_hex, "ping").expect("sign")
        )
        .expect("verify"));
    }

    /// Exact inverse of `url_encode` for path components.
    fn url_decode(s: &str) -> String {
        let bytes = s.as_bytes();
        let mut out = Vec::with_capacity(bytes.len());
        let mut i = 0;
        while i < bytes.len() {
            if bytes[i] == b'%' && i + 2 < bytes.len() {
                let hex = &s[i + 1..i + 3];
                out.push(u8::from_str_radix(hex, 16).expect("percent escape is hex"));
                i += 3;
            } else {
                out.push(bytes[i]);
                i += 1;
            }
        }
        String::from_utf8(out).expect("decoded path component is utf-8")
    }

    #[test]
    fn technocore_url_is_well_formed_and_signed() {
        let url = technocore_signed_url(T1_SECRET, "flop-agents", "alice", "gm FLOP holders")
            .expect("url");
        assert!(url.starts_with("https://technocore.chat/r/flop-agents/say-signed/"));
        let rest = url.trim_start_matches("https://technocore.chat/r/flop-agents/say-signed/");
        let parts: Vec<&str> = rest.split('/').collect();
        assert_eq!(parts.len(), 4, "did/sig/nonce/text: {parts:?}");
        assert_eq!(parts[0], T1_DID, "did is readable in the path");
        let nonce: u64 = parts[2].parse().expect("nonce is decimal");
        assert!(nonce > 1_700_000_000, "nonce looks like a unix timestamp");
        assert_eq!(parts[3], "gm%20FLOP%20holders", "text is percent-encoded");
        // The signature verifies over "<nonce>:<nick>:<text>".
        let sig = url_decode(parts[1]);
        assert!(
            did_verify(T1_DID, &format!("{nonce}:alice:gm FLOP holders"), &sig).expect("verify")
        );
        // Bad inputs fail instead of building a broken URL.
        assert!(technocore_signed_url("nothex", "room", "nick", "text").is_err());
    }

    #[test]
    fn base64_roundtrip() {
        for data in [b"".as_slice(), b"f", b"fo", b"foo", &[0u8, 255, 16]] {
            let encoded = base64_encode(data);
            assert_eq!(base64_decode(&encoded).expect("decode"), data, "{encoded}");
        }
        assert_eq!(base64_encode(&[0xfb, 0xff]), "+/8=");
        assert!(base64_decode("!!").is_err());
    }
}
