//! Shared blocking HTTP plumbing for every outbound request in this crate.
//!
//! Policy (contract, 2026-12-07):
//! - one process-wide [`reqwest::blocking::Client`] (rustls TLS, gzip);
//! - **User-Agent**: [`crate::UA_CHROME_DESKTOP`] for *all* requests, including
//!   the ones made from the Android JNI paths (one uniform UA keeps the
//!   chain/indexer side simple; export [`crate::UA_CHROME_ANDROID`] is available
//!   for callers that need to present the Android variant themselves);
//! - timeouts: 10 s connect, 60 s total;
//! - exactly one retry when the transport itself fails (DNS / connect / TLS /
//!   read timeout). HTTP error statuses are *not* retried — callers need to
//!   inspect them (e.g. the captcha-gated faucet claim).

use std::sync::OnceLock;
use std::time::Duration;

/// Connect timeout for every outgoing request.
const CONNECT_TIMEOUT: Duration = Duration::from_secs(10);

/// Total (connect + read + write) timeout for every outgoing request.
const TOTAL_TIMEOUT: Duration = Duration::from_secs(60);

static CLIENT: OnceLock<reqwest::blocking::Client> = OnceLock::new();

fn build_client() -> Result<reqwest::blocking::Client, String> {
    reqwest::blocking::Client::builder()
        .user_agent(crate::UA_CHROME_DESKTOP)
        .connect_timeout(CONNECT_TIMEOUT)
        .timeout(TOTAL_TIMEOUT)
        .gzip(true)
        .build()
        .map_err(|e| format!("failed to build HTTP client: {e}"))
}

/// Returns the shared blocking client. `reqwest` clients are cheap `Arc`
/// handles, so cloning one per call is fine and avoids a global mutable cache.
pub(crate) fn client() -> Result<reqwest::blocking::Client, String> {
    if let Some(c) = CLIENT.get() {
        return Ok(c.clone());
    }
    let c = build_client()?;
    let _ = CLIENT.set(c.clone());
    Ok(c)
}

/// Sends a request built by `build`, retrying exactly once when the transport
/// itself fails. HTTP error statuses are returned to the caller as-is.
pub(crate) fn request<F>(build: F) -> Result<reqwest::blocking::Response, String>
where
    F: Fn(&reqwest::blocking::Client) -> reqwest::blocking::RequestBuilder,
{
    let client = client()?;
    let mut last_err = String::new();
    for _attempt in 0..2 {
        match build(&client).send() {
            Ok(resp) => return Ok(resp),
            Err(e) => last_err = format!("network error: {e}"),
        }
    }
    Err(last_err)
}

/// GET returning the raw body text. Fails on non-2xx responses.
pub(crate) fn get_text(url: &str) -> Result<String, String> {
    let resp = request(|c| c.get(url))?;
    let status = resp.status();
    let text = resp.text().map_err(|e| format!("body read error: {e}"))?;
    if !status.is_success() {
        return Err(format!("GET {url} returned HTTP {status}"));
    }
    Ok(text)
}

/// GET returning a parsed JSON value. Fails on non-2xx responses.
pub(crate) fn get_json(url: &str) -> Result<serde_json::Value, String> {
    let text = get_text(url)?;
    serde_json::from_str(&text).map_err(|e| format!("GET {url} returned invalid JSON: {e}"))
}
