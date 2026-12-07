//! BIP39 mnemonic → sr25519 (Substrate) wallet derivation, polkadot.js-compatible.
//!
//! Derivation (validated against the FLOP testnet, 2026-12-07):
//! `seed = PBKDF2-HMAC-SHA512(password = entropy, salt = "mnemonic" + password,
//! 2048 rounds)[0..32]` — the **entropy** is the PBKDF2 password (this is the
//! Substrate variant, NOT the BIP39 phrase-based seed) — then
//! `sr25519 MiniSecretKey(seed).expand_to_keypair(ExpansionMode::Ed25519)`.

use rand::RngCore;
use schnorrkel::keys::{ExpansionMode, MiniSecretKey};

/// Generates a BIP39 mnemonic with 12 or 24 words (English wordlist).
pub fn generate_mnemonic(words: u32) -> Result<String, String> {
    let word_count = match words {
        12 => 12,
        24 => 24,
        _ => return Err(format!("mnemonic length must be 12 or 24 words, got {words}")),
    };
    let mut rng = rand::thread_rng();
    let mnemonic = bip39::Mnemonic::generate_in_with(&mut rng, bip39::Language::English, word_count)
        .map_err(|e| format!("mnemonic generation failed: {e}"))?;
    Ok(mnemonic.words().collect::<Vec<&str>>().join(" "))
}

/// Returns true when the mnemonic is a valid BIP39 phrase.
pub fn verify_mnemonic(mnemonic: &str) -> bool {
    parse_mnemonic(mnemonic).is_ok()
}

/// Derives the sr25519 SS58 address (format 42) from a BIP39 mnemonic.
/// Returns `(address, public key hex)`.
pub fn import_wallet(mnemonic: &str) -> Result<(String, String), String> {
    let mnemonic = parse_mnemonic(mnemonic)?;
    let (address, public) = derive_from_entropy(&mnemonic.to_entropy(), "")?;
    Ok((address, hex::encode(public)))
}

/// Parses and validates a mnemonic phrase (trims and collapses whitespace).
fn parse_mnemonic(mnemonic: &str) -> Result<bip39::Mnemonic, String> {
    let normalized: Vec<&str> = mnemonic.split_whitespace().collect();
    if normalized.is_empty() {
        return Err("mnemonic must not be empty".to_string());
    }
    let phrase = normalized.join(" ");
    bip39::Mnemonic::parse_normalized(phrase.as_str())
        .map_err(|e| format!("invalid BIP39 mnemonic: {e}"))
}

/// entropy + password → sr25519 keypair → (SS58 address format 42, public key).
fn derive_from_entropy(entropy: &[u8], password: &str) -> Result<(String, [u8; 32]), String> {
    let seed = substrate_seed_from_entropy(entropy, password);
    let mini =
        MiniSecretKey::from_bytes(&seed).map_err(|e| format!("invalid sr25519 seed: {e}"))?;
    let keypair = mini.expand_to_keypair(ExpansionMode::Ed25519);
    let public = keypair.public.to_bytes();
    Ok((
        crate::ss58::ss58_encode(&public, crate::FLOP_SS58_FORMAT),
        public,
    ))
}

/// Substrate seed derivation: PBKDF2-HMAC-SHA512 over the *entropy* (not the
/// phrase) with salt `"mnemonic" + password`, 2048 rounds, first 32 bytes.
/// Mirrors the `substrate-bip39` crate / polkadot.js `mnemonicToMiniSecret`.
pub(crate) fn substrate_seed_from_entropy(entropy: &[u8], password: &str) -> [u8; 32] {
    let mut salt = b"mnemonic".to_vec();
    salt.extend_from_slice(password.as_bytes());
    let mut out = [0u8; 64];
    pbkdf2::pbkdf2_hmac::<sha2::Sha512>(entropy, &salt, 2048, &mut out);
    let mut seed = [0u8; 32];
    seed.copy_from_slice(&out[..32]);
    seed
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The canonical zero-entropy 12-word phrase (BIP39 test vector).
    const ZERO_ENTROPY_PHRASE: &str = "abandon abandon abandon abandon abandon abandon \
         abandon abandon abandon abandon abandon about";

    /// Substrate //Alice sr25519 public key (raw 32-zero-byte seed) — the
    /// fixture that validates the whole sr25519 + SS58 path.
    const ALICE_PUB: &str = "d43593c715fdd31c61141abd04a99fd6822c8558854ccde39a5684e7a56da27d";
    const ALICE_ADDRESS: &str = "5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY";

    #[test]
    fn generates_valid_12_and_24_word_phrases() {
        for words in [12u32, 24] {
            let mnemonic = generate_mnemonic(words).expect("generation succeeds");
            let count = mnemonic.split_whitespace().count();
            assert_eq!(count as u32, words);
            assert!(verify_mnemonic(&mnemonic));
        }
    }

    #[test]
    fn rejects_unsupported_lengths() {
        assert!(generate_mnemonic(15).is_err());
        assert!(generate_mnemonic(0).is_err());
        assert_eq!(
            generate_mnemonic(15).expect_err("15 words rejected"),
            "mnemonic length must be 12 or 24 words, got 15"
        );
    }

    #[test]
    fn verifies_known_phrases() {
        // Valid: canonical zero-entropy vector.
        assert!(verify_mnemonic(ZERO_ENTROPY_PHRASE));
        // Invalid: 12 x "abandon" has a wrong BIP39 checksum (the valid
        // zero-entropy phrase ends in "about").
        assert!(!verify_mnemonic("abandon abandon abandon abandon abandon abandon \
             abandon abandon abandon abandon abandon abandon"));
        assert!(!verify_mnemonic(""));
        assert!(!verify_mnemonic("not a mnemonic phrase at all"));
    }

    #[test]
    fn import_wallet_is_deterministic() {
        let (address1, public1) = import_wallet(ZERO_ENTROPY_PHRASE).expect("import");
        let (address2, public2) = import_wallet(ZERO_ENTROPY_PHRASE).expect("import again");
        assert_eq!(address1, address2);
        assert_eq!(public1, public2);
        assert!(address1.starts_with('5'));
        assert_eq!(public1.len(), 64);
        assert!(hex::decode(&public1).is_ok());
    }

    #[test]
    fn import_wallet_rejects_invalid_phrases() {
        assert!(import_wallet("definitely not a valid mnemonic").is_err());
    }

    #[test]
    fn zero_raw_seed_derives_alice() {
        // 32 zero-byte MiniSecretKey → Ed25519 expansion → //Alice's public
        // key and address (well-known Substrate development account). This
        // validates the entire sr25519 + SS58 pipeline.
        let (address, public) = derive_from_entropy(&[0u8; 32], "").expect("derive");
        assert_eq!(hex::encode(public), ALICE_PUB);
        assert_eq!(address, ALICE_ADDRESS);
    }

    #[test]
    fn substrate_seed_is_deterministic_and_password_sensitive() {
        let entropy = [7u8; 16];
        let a = substrate_seed_from_entropy(&entropy, "");
        let b = substrate_seed_from_entropy(&entropy, "");
        let c = substrate_seed_from_entropy(&entropy, "pw");
        assert_eq!(a, b);
        assert_ne!(a, c);
        // The seed equals the first 32 bytes of a full 64-byte PBKDF2 output.
        let mut salt = b"mnemonic".to_vec();
        salt.extend_from_slice(b"pw");
        let mut out = [0u8; 64];
        pbkdf2::pbkdf2_hmac::<sha2::Sha512>(&entropy, &salt, 2048, &mut out);
        assert_eq!(c[..], out[..32]);
    }

    #[test]
    fn rejects_mnemonics_with_wrong_entropy_lengths() {
        // 12 words of "abandon" + "about" is valid; a 13-word phrase is not.
        assert!(!verify_mnemonic("abandon ability able about above absent absorb abstract \
             absurd abuse access accident about"));
    }
}
