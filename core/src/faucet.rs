//! Faucet https://faucet.flop.network integration.
//!
//! - `GET /limits` → live status summary (whole-FLOP strings).
//! - `POST /v1/testnet/agent-claims` `{"address":"5…"}` — captcha-gated: on
//!   any HTTP error or error JSON the claim result flips to
//!   `requires_web = true` with the web faucet URL instead of failing.

use serde_json::{json, Value};

/// Faucet status summary; field names are the Kotlin `FaucetStatusPayload`
/// wire contract (camelCase).
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FaucetStatus {
    pub status: String,
    pub balance_flop: String,
    pub daily_cap_used_flop: String,
    pub daily_cap_limit_flop: String,
    pub daily_cap_remaining_flop: String,
    pub grant_flop: String,
    pub refill_flop: String,
    pub rolling24h_cap_flop: String,
    pub minimum_refill_spend_flop: String,
    pub chat_starter_available: bool,
    pub chat_starter_url: Option<String>,
    pub cooldown_seconds: u64,
    pub claim_path: Option<String>,
    pub faucet_url: String,
}

/// Result of a claim attempt; field names are the Kotlin `FaucetClaimPayload`
/// wire contract (camelCase).
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FaucetClaim {
    pub granted: bool,
    pub amount_flop: Option<String>,
    pub requires_web: bool,
    pub url: String,
    pub message: String,
}

/// Seconds left on the faucet claim cooldown; 0 means a claim is allowed
/// now (saturating: clock skew or a future timestamp never overflows).
pub fn cooldown_remaining(cooldown_seconds: u64, last_claim_epoch: u64, now_epoch: u64) -> u64 {
    let last_end = last_claim_epoch.saturating_add(cooldown_seconds);
    last_end.saturating_sub(now_epoch)
}

/// GET /limits, summarized (whole-FLOP strings).
pub fn faucet_status() -> Result<FaucetStatus, String> {
    let text = crate::http::get_text(&format!("{}/limits", crate::FAUCET_URL))?;
    parse_limits(&text)
}

/// POST /v1/testnet/agent-claims. When the server requires a captcha (HTTP
/// error or error JSON — or a plain network failure), returns
/// `requires_web = true` with the web faucet URL instead of an error.
pub fn faucet_claim(address: &str) -> Result<FaucetClaim, String> {
    // Validate the SS58 address first so bad input surfaces as a core error
    // rather than an "open the web faucet" fallback.
    crate::ss58::ss58_decode(address)?;
    let url = format!("{}/v1/testnet/agent-claims", crate::FAUCET_URL);
    let body = json!({ "address": address });
    match crate::http::request(|c| c.post(&url).json(&body)) {
        Ok(resp) => {
            let status = resp.status();
            let text = resp.text().unwrap_or_default();
            if status.is_success() {
                Ok(parse_claim_success(&text))
            } else {
                Ok(web_fallback(&format!("HTTP {status}: {text}")))
            }
        }
        Err(e) => Ok(web_fallback(&e)),
    }
}

/// Parses GET /limits into the summary. The live payload nests the agent
/// block under `faucet.agent` (`agent` at the top level is accepted as a
/// fallback), and FLOP amounts appear either as strings or as numbers.
pub(crate) fn parse_limits(text: &str) -> Result<FaucetStatus, String> {
    let v: Value = serde_json::from_str(text).map_err(|e| format!("invalid /limits JSON: {e}"))?;
    let empty = || Value::Object(serde_json::Map::new());
    let faucet = v.get("faucet").cloned().unwrap_or_else(empty);
    let agent = faucet
        .get("agent")
        .or_else(|| v.get("agent"))
        .cloned()
        .unwrap_or_else(empty);
    let daily = faucet
        .get("dailyCap")
        .or_else(|| v.get("dailyCap"))
        .cloned()
        .unwrap_or_else(empty);
    let chat = agent.get("chatStarter").cloned().unwrap_or_else(empty);
    Ok(FaucetStatus {
        status: faucet
            .get("status")
            .and_then(Value::as_str)
            .unwrap_or("unknown")
            .to_string(),
        balance_flop: num(&faucet, "balanceFlop"),
        daily_cap_used_flop: num(&daily, "usedFlop"),
        daily_cap_limit_flop: num(&daily, "limitFlop"),
        daily_cap_remaining_flop: num(&daily, "remainingFlop"),
        grant_flop: num(&agent, "grantFlop"),
        refill_flop: num(&agent, "refillFlop"),
        rolling24h_cap_flop: num(&agent, "rolling24HourCapFlop"),
        minimum_refill_spend_flop: num(&agent, "minimumRefillSpendFlop"),
        chat_starter_available: chat
            .get("available")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        chat_starter_url: chat.get("url").and_then(Value::as_str).map(str::to_string),
        cooldown_seconds: agent
            .get("cooldownSeconds")
            .and_then(Value::as_u64)
            .unwrap_or(0),
        claim_path: agent
            .get("claimPath")
            .and_then(Value::as_str)
            .map(str::to_string),
        faucet_url: crate::FAUCET_URL.to_string(),
    })
}

/// Parses a successful (HTTP 2xx) claim response. The endpoint is captcha
/// gated, so an `{"error": …}` payload still means "use the web faucet".
fn parse_claim_success(text: &str) -> FaucetClaim {
    let v: Value = match serde_json::from_str(text) {
        Ok(v) => v,
        Err(_) => return claim_granted(None, ""),
    };
    if let Some(err) = v.get("error").filter(|e| !e.is_null()) {
        return web_fallback(&err.to_string());
    }
    let amount = ["amountFlop", "amount", "grantedFlop", "flop"]
        .iter()
        .find_map(|k| v.get(*k).map(number_to_string));
    let message = v
        .get("message")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    claim_granted(amount, &message)
}

fn claim_granted(amount: Option<String>, message: &str) -> FaucetClaim {
    FaucetClaim {
        granted: true,
        amount_flop: amount,
        requires_web: false,
        url: crate::FAUCET_URL.to_string(),
        message: shorten(message),
    }
}

fn web_fallback(message: &str) -> FaucetClaim {
    FaucetClaim {
        granted: false,
        amount_flop: None,
        requires_web: true,
        url: crate::FAUCET_URL.to_string(),
        message: shorten(message),
    }
}

fn shorten(s: &str) -> String {
    s.chars().take(300).collect()
}

fn num(parent: &Value, key: &str) -> String {
    parent
        .get(key)
        .map(number_to_string)
        .unwrap_or_else(|| "0".to_string())
}

/// Coerces a JSON string or number into a decimal string (no exponent form).
fn number_to_string(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        Value::Number(n) => n
            .as_u64()
            .map(|u| u.to_string())
            .or_else(|| n.as_i64().map(|i| i.to_string()))
            .or_else(|| n.as_f64().map(|f| format!("{f}")))
            .unwrap_or_else(|| "0".to_string()),
        _ => "0".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Live-shaped /limits payload (field paths captured from
    /// https://faucet.flop.network/limits on 2026-12-07).
    const LIMITS_FIXTURE: &str = r#"{
        "network": "testnet",
        "faucet": {
            "status": "open",
            "signer": "5CcDr5BcVWGqdyk7EK3S43PPd4E1yTFHPMGjtjqvRLttgXtw",
            "funded": true,
            "balanceFlop": "75880346.0",
            "minBalanceFlop": "5000",
            "dailyCap": {
                "limitFlop": "55000000.0",
                "usedFlop": "1075421.25",
                "remainingFlop": "53924578.75",
                "window": "rolling_24h",
                "nextFreeAt": null
            },
            "pendingGrants": 104,
            "agent": {
                "pools": {
                    "ordinaryStarter": {"limitFlop": "4900000.0", "usedFlop": "780000.0", "remainingFlop": "4120000.0", "nextFreeAt": null}
                },
                "minimumRefillSpendFlop": "1.0",
                "chatStarter": {"sitekey": "0x4AAA000000000000000000000000000000000000", "available": true},
                "grantFlop": 1,
                "claimPath": "/v1/testnet/agent-claims",
                "refillFlop": 10,
                "rolling24HourCapFlop": 10,
                "rewardGuidance": "see docs",
                "cooldownSeconds": 86400,
                "rolloverRequiresSpend": true
            },
            "perClient": {"ipGrantsPerDay": 3, "ipRangeGrantsPerDay": 20, "ipCooldownSeconds": 86400}
        },
        "signingHeld": false,
        "asOf": "2026-12-07T04:19:22.789Z",
        "stale": false
    }"#;

    #[test]
    fn parses_limits_fixture() {
        let s = parse_limits(LIMITS_FIXTURE).expect("fixture parses");
        assert_eq!(s.status, "open");
        assert_eq!(s.balance_flop, "75880346.0");
        assert_eq!(s.daily_cap_used_flop, "1075421.25");
        assert_eq!(s.daily_cap_limit_flop, "55000000.0");
        assert_eq!(s.daily_cap_remaining_flop, "53924578.75");
        assert_eq!(s.grant_flop, "1"); // number -> string coercion
        assert_eq!(s.refill_flop, "10");
        assert_eq!(s.rolling24h_cap_flop, "10");
        assert_eq!(s.minimum_refill_spend_flop, "1.0");
        assert!(s.chat_starter_available);
        assert_eq!(s.cooldown_seconds, 86400);
        assert_eq!(s.claim_path.as_deref(), Some("/v1/testnet/agent-claims"));
        assert_eq!(s.faucet_url, crate::FAUCET_URL);
        assert!(serde_json::to_string(&s)
            .unwrap()
            .contains("\"chatStarterAvailable\":true"));
    }

    #[test]
    fn parses_claim_success_payloads() {
        let c = parse_claim_success(r#"{"granted":true,"amountFlop":25}"#);
        assert!(c.granted);
        assert!(!c.requires_web);
        assert_eq!(c.amount_flop.as_deref(), Some("25"));
        let c = parse_claim_success(r#"{"ok":true,"amount":"12.5"}"#);
        assert!(c.granted);
        assert_eq!(c.amount_flop.as_deref(), Some("12.5"));
        // Unparsable 2xx body still counts as granted (amount unknown).
        let c = parse_claim_success("<html>ok</html>");
        assert!(c.granted);
        assert!(c.amount_flop.is_none());
    }

    #[test]
    fn claim_error_payloads_require_web() {
        let c = parse_claim_success(r#"{"error":"captcha required"}"#);
        assert!(!c.granted);
        assert!(c.requires_web);
        assert_eq!(c.url, crate::FAUCET_URL);
        assert!(c.message.contains("captcha"));
    }

    #[test]
    fn cooldown_math_is_saturating() {
        // python3-verified: remaining = max(0, last_claim + cooldown - now).
        assert_eq!(cooldown_remaining(86400, 1765080000, 1765080000), 86400);
        assert_eq!(cooldown_remaining(86400, 1765080000, 1765083600), 82800);
        assert_eq!(cooldown_remaining(86400, 1765080000, 1765166400), 0);
        assert_eq!(cooldown_remaining(86400, 1765080000, 1765166401), 0);
        assert_eq!(cooldown_remaining(0, 1765080000, 1765080000), 0);
        // A claim timestamped in the future (clock skew) never overflows.
        assert_eq!(cooldown_remaining(60, 1765080100, 1765080000), 160);
        // The live /limits fixture reports a 24h agent cooldown.
        let s = parse_limits(LIMITS_FIXTURE).expect("fixture parses");
        assert_eq!(s.cooldown_seconds, 86400);
    }
}
