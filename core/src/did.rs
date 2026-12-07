//! Ed25519 did:key identity for the technocore.chat signed lane.

#[derive(Debug, Clone)]
pub struct DidKeyPair {
    pub did: String,
    pub secret_hex: String,
}

/// Generates a fresh Ed25519 did:key (did:key:z6Mk...).
pub fn did_create() -> Result<DidKeyPair, String> {
    todo!("implemented by the Rust core agent")
}

/// Signs a message with the Ed25519 key given as hex; returns base64 signature.
pub fn did_sign(secret_hex: &str, message: &str) -> Result<String, String> {
    let _ = (secret_hex, message);
    todo!("implemented by the Rust core agent")
}

/// Builds a technocore signed-say URL:
/// https://technocore.chat/r/<room>/say-signed/<did>/<sig>/<nonce>/<text>
pub fn technocore_signed_url(secret_hex: &str, room: &str, nick: &str, text: &str) -> Result<String, String> {
    let _ = (secret_hex, room, nick, text);
    todo!("implemented by the Rust core agent")
}
