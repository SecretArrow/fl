//! SS58 encoding for Substrate addresses (prefix 42 on FLOP testnet).
//!
//! Algorithm (live-validated 2026-12-07 against the FLOP testnet):
//! - `body  = [format byte(s)] ++ pubkey(32)`
//! - `checksum = blake2b-512("SS58PRE" ++ body)[0..2]` — the first two bytes
//!   of a **64-byte** digest, NOT a 2-byte blake2b digest (they differ!)
//! - `address = base58btc(body ++ checksum)` (plain base58, no extra checksum)
//!
//! Validated vectors (format 42):
//! - `d43593c715fdd31c61141abd04a99fd6822c8558854ccde39a5684e7a56da27d`
//!   → `5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY` (Substrate //Alice)
//! - `18098fdc62cf4e1b65ec830307180bad84e10561e853183f9d48c24c088da625`
//!   → `5CcDr5BcVWGqdyk7EK3S43PPd4E1yTFHPMGjtjqvRLttgXtw` (faucet signer)

use blake2::{Blake2b512, Digest};

/// Prefix hashed before the body when computing the SS58 checksum.
const SS58_PRE: &[u8] = b"SS58PRE";

/// Encodes a 32-byte public key into an SS58 address with the given format.
///
/// Formats 0..=63 use one prefix byte, 64..=16383 the two-byte form from the
/// SS58 registry spec. Formats above 16383 are outside the SS58 format space;
/// this function stays total (it cannot panic) and simply produces the
/// two-byte encoding of the low 14 bits for them.
pub fn ss58_encode(public: &[u8; 32], format: u16) -> String {
    let mut body = Vec::with_capacity(2 + 32);
    let prefix = format_prefix(format);
    if format < 64 {
        // One-byte prefix form (formats 0..=63) — e.g. format 42 body is
        // `[42] ++ pubkey`, NOT `[42, 0] ++ pubkey`.
        body.push(prefix[0]);
    } else {
        body.extend_from_slice(&prefix);
    }
    body.extend_from_slice(public);
    let checksum = ss58_checksum(&body);
    body.extend_from_slice(&checksum);
    bs58::encode(&body).into_string()
}

/// Decodes an SS58 address into (format, 32-byte public key), verifying the
/// blake2b-512 checksum. Returns `Err` on bad base58, bad length, an
/// unsupported prefix or a checksum mismatch (tamper rejection).
pub fn ss58_decode(address: &str) -> Result<(u16, [u8; 32]), String> {
    let decoded = bs58::decode(address)
        .into_vec()
        .map_err(|e| format!("invalid SS58 address: {e}"))?;
    if decoded.len() < 5 {
        return Err(format!("SS58 address too short: {} bytes", decoded.len()));
    }
    let prefix_len = prefix_len(decoded[0]).ok_or_else(|| {
        format!(
            "unsupported SS58 prefix byte 0x{:02x} (reserved)",
            decoded[0]
        )
    })?;
    if decoded.len() != prefix_len + 32 + 2 {
        return Err(format!(
            "unexpected SS58 address length: {} bytes (want {})",
            decoded.len(),
            prefix_len + 32 + 2
        ));
    }
    let format = decode_format(&decoded[..prefix_len]);
    let body_end = prefix_len + 32;
    let checksum = &decoded[body_end..body_end + 2];
    let expected = ss58_checksum(&decoded[..body_end]);
    if checksum != expected {
        return Err("SS58 checksum mismatch".to_string());
    }
    let mut public = [0u8; 32];
    public.copy_from_slice(&decoded[prefix_len..body_end]);
    Ok((format, public))
}

/// First two bytes of blake2b-512 over `"SS58PRE" ++ body`.
fn ss58_checksum(body: &[u8]) -> [u8; 2] {
    let mut hasher = Blake2b512::new(); // 64-byte digest
    hasher.update(SS58_PRE);
    hasher.update(body);
    let digest = hasher.finalize();
    [digest[0], digest[1]]
}

/// SS58 format prefix bytes (1 byte for 0..=63, 2 bytes for 64..=16383).
/// Two-byte form per the SS58 registry spec: first byte is
/// `0b0100_0000 | (format >> 8)`, second byte `format & 0xff` — i.e. the
/// format is the 14 low bits of the big-endian 2-byte value.
fn format_prefix(format: u16) -> [u8; 2] {
    if format < 64 {
        [format as u8, 0]
    } else {
        [((format >> 8) as u8) | 0x40, (format & 0xff) as u8]
    }
}

/// Number of prefix bytes implied by the first address byte.
fn prefix_len(first: u8) -> Option<usize> {
    match first {
        0x00..=0x3f => Some(1),
        0x40..=0x7f => Some(2),
        _ => None, // reserved for future multi-byte prefixes
    }
}

/// Recovers the format value from the prefix bytes.
fn decode_format(prefix: &[u8]) -> u16 {
    if prefix.len() == 1 {
        u16::from(prefix[0])
    } else {
        (u16::from(prefix[0] & 0x3f) << 8) | u16::from(prefix[1])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Substrate //Alice sr25519 public key (the DEV_PHRASE + `//Alice` hard
    /// derivation, decoded from the canonical address — NOT the 32-zero-byte
    /// mini secret, which expands differently). Note: byte 3 is `c7` — the
    /// widely-quoted `d43593a7…` variant is a typo; decoding the canonical
    /// Alice address 5GrwvaEF… yields `d43593c7…`.
    const ALICE_PUB: [u8; 32] = [
        0xd4, 0x35, 0x93, 0xc7, 0x15, 0xfd, 0xd3, 0x1c, 0x61, 0x14, 0x1a, 0xbd, 0x04, 0xa9, 0x9f,
        0xd6, 0x82, 0x2c, 0x85, 0x58, 0x85, 0x4c, 0xcd, 0xe3, 0x9a, 0x56, 0x84, 0xe7, 0xa5, 0x6d,
        0xa2, 0x7d,
    ];
    /// FLOP faucet signer public key (live-validated).
    const FAUCET_PUB: [u8; 32] = [
        0x18, 0x09, 0x8f, 0xdc, 0x62, 0xcf, 0x4e, 0x1b, 0x65, 0xec, 0x83, 0x03, 0x07, 0x18, 0x0b,
        0xad, 0x84, 0xe1, 0x05, 0x61, 0xe8, 0x53, 0x18, 0x3f, 0x9d, 0x48, 0xc2, 0x4c, 0x08, 0x8d,
        0xa6, 0x25,
    ];

    #[test]
    fn encodes_validated_vectors() {
        assert_eq!(
            ss58_encode(&ALICE_PUB, 42),
            "5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY"
        );
        assert_eq!(
            ss58_encode(&FAUCET_PUB, 42),
            "5CcDr5BcVWGqdyk7EK3S43PPd4E1yTFHPMGjtjqvRLttgXtw"
        );
    }

    #[test]
    fn decodes_validated_vectors() {
        let (format, public) =
            ss58_decode("5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY").expect("valid");
        assert_eq!(format, 42);
        assert_eq!(public, ALICE_PUB);
        let (format, public) =
            ss58_decode("5CcDr5BcVWGqdyk7EK3S43PPd4E1yTFHPMGjtjqvRLttgXtw").expect("valid");
        assert_eq!(format, 42);
        assert_eq!(public, FAUCET_PUB);
    }

    #[test]
    fn roundtrips_one_and_two_byte_formats() {
        for format in [0u16, 42, 63, 64, 1284, 16383] {
            let address = ss58_encode(&ALICE_PUB, format);
            let (decoded_format, public) = ss58_decode(&address).expect("roundtrip");
            assert_eq!(decoded_format, format);
            assert_eq!(public, ALICE_PUB);
        }
    }

    #[test]
    fn rejects_tampered_checksums() {
        let address = ss58_encode(&ALICE_PUB, 42);
        assert!(ss58_decode(&tamper_last(&address)).is_err());
        // Any single flipped payload byte must break the checksum too.
        let mut corrupted = address;
        let mut bytes = corrupted.into_bytes();
        if bytes[10] == b'a' {
            bytes[10] = b'b';
        } else {
            bytes[10] = b'a';
        }
        corrupted = String::from_utf8(bytes).expect("base58 alphabet is ASCII");
        assert!(ss58_decode(&corrupted).is_err());
    }

    #[test]
    fn rejects_malformed_input() {
        assert!(ss58_decode("").is_err());
        assert!(ss58_decode("not-an-address").is_err());
        assert!(ss58_decode("5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQ").is_err());
        // truncated
    }

    /// Deterministically changes the last character (part of the checksum).
    fn tamper_last(address: &str) -> String {
        let mut chars: Vec<char> = address.chars().collect();
        let last_idx = chars.len() - 1;
        let last = chars[last_idx];
        chars[last_idx] = if last == 'x' { 'y' } else { 'x' };
        chars.into_iter().collect()
    }
}
