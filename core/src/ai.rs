//! OpenAI-compatible chat client (OpenRouter, NVIDIA NIM, custom providers).
//!
//! - `POST {base}/chat/completions` with
//!   `{"model":…,"messages":[{"role":…,"content":…}],"temperature":…,"max_tokens":…}`
//! - `GET {base}/models` → `{"data":[{"id":…}]}` (model picker + connection test)
//! - auth: `Authorization: Bearer <key>`; OpenRouter additionally gets
//!   `HTTP-Referer: https://github.com/SecretArrow/fl` and `X-Title: FL Toolkit`.
//!
//! The Kotlin side serializes `AiRole` as "User"/"Assistant"/"System"
//! (capitalized); [`AiMessage`] deserializes any case and always sends the
//! wire format lowercase "user"/"assistant"/"system".

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

/// Provider configuration; matches the Kotlin `AiProviderConfig` wire format
/// (camelCase, `type` is "OpenRouter" | "NvidiaNim" | "Custom").
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AiProviderConfig {
    pub id: String,
    #[serde(rename = "type")]
    pub provider_type: String, // OpenRouter | NvidiaNim | Custom
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub model: String,
    #[serde(default = "default_temperature")]
    pub temperature: f64,
    #[serde(default = "default_max_tokens")]
    pub max_tokens: u64,
}

fn default_temperature() -> f64 {
    0.4
}

fn default_max_tokens() -> u64 {
    2048
}

/// One chat message. The role is normalized on deserialize: the Kotlin enum
/// serializes as "User"/"Assistant"/"System" while the OpenAI-compatible
/// wire format needs lowercase roles.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AiMessage {
    #[serde(deserialize_with = "deserialize_role")]
    pub role: String, // user | assistant | system
    pub content: String,
}

fn deserialize_role<'de, D>(d: D) -> Result<String, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let raw = String::deserialize(d)?;
    let role = raw.trim().to_lowercase();
    match role.as_str() {
        "user" | "assistant" | "system" => Ok(role),
        _ => Err(serde::de::Error::custom(format!("unknown AI role: {raw}"))),
    }
}

/// Chat result; field names are the Kotlin `AiChatPayload` wire contract.
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AiChatResult {
    pub content: String,
    pub model: String,
    pub prompt_tokens: u64,
    pub completion_tokens: u64,
}

/// POST {base}/chat/completions with the provider preset applied.
pub fn ai_chat(config: &AiProviderConfig, messages: &[AiMessage]) -> Result<AiChatResult, String> {
    if messages.is_empty() {
        return Err("messages must not be empty".to_string());
    }
    if config.model.is_empty() {
        return Err("provider config is missing a model".to_string());
    }
    let base = resolve_base_url(config);
    if base.is_empty() {
        return Err("provider config is missing a base URL".to_string());
    }
    let url = format!("{base}/chat/completions");
    let body = build_chat_body(config, messages);
    let resp = crate::http::request(|c| {
        let mut req = c.post(&url).bearer_auth(&config.api_key).json(&body);
        if config.provider_type == "OpenRouter" {
            req = req
                .header("HTTP-Referer", "https://github.com/SecretArrow/fl")
                .header("X-Title", "FL Toolkit");
        }
        req
    })?;
    let status = resp.status();
    let text = resp.text().map_err(|e| format!("body read error: {e}"))?;
    if !status.is_success() {
        return Err(format!(
            "chat request failed: HTTP {status}: {}",
            truncate(&text)
        ));
    }
    parse_chat_response(&text)
}

/// GET {base}/models — used both for the model picker and as a connection test.
pub fn ai_models(config: &AiProviderConfig) -> Result<Vec<String>, String> {
    let base = resolve_base_url(config);
    if base.is_empty() {
        return Err("provider config is missing a base URL".to_string());
    }
    let url = format!("{base}/models");
    let resp = crate::http::request(|c| c.get(&url).bearer_auth(&config.api_key))?;
    let status = resp.status();
    let text = resp.text().map_err(|e| format!("body read error: {e}"))?;
    if !status.is_success() {
        return Err(format!(
            "models request failed: HTTP {status}: {}",
            truncate(&text)
        ));
    }
    parse_models_response(&text)
}

/// Resolves preset defaults (OpenRouter/NIM base URLs) for a config.
pub fn resolve_base_url(config: &AiProviderConfig) -> String {
    match config.provider_type.as_str() {
        "OpenRouter" => crate::AI_OPENROUTER_BASE.to_string(),
        "NvidiaNim" => crate::AI_NIM_BASE.to_string(),
        _ => config.base_url.trim_end_matches('/').to_string(),
    }
}

/// Builds the outbound chat/completions JSON body (pure; testable offline).
pub fn build_chat_body(config: &AiProviderConfig, messages: &[AiMessage]) -> Value {
    json!({
        "model": config.model,
        "messages": messages
            .iter()
            .map(|m| json!({ "role": m.role, "content": m.content }))
            .collect::<Vec<Value>>(),
        "temperature": config.temperature,
        "max_tokens": config.max_tokens,
    })
}

/// Parses a chat/completions response (pure; testable offline).
pub fn parse_chat_response(text: &str) -> Result<AiChatResult, String> {
    let wire: ChatWire =
        serde_json::from_str(text).map_err(|e| format!("invalid chat response: {e}"))?;
    let choice = wire
        .choices
        .first()
        .ok_or("chat response contained no choices")?;
    let message = choice.message.clone().unwrap_or_default();
    let usage = wire.usage.unwrap_or_default();
    Ok(AiChatResult {
        content: message.content,
        model: wire.model,
        prompt_tokens: usage.prompt_tokens,
        completion_tokens: usage.completion_tokens,
    })
}

/// Parses a GET {base}/models response into the list of model ids.
pub fn parse_models_response(text: &str) -> Result<Vec<String>, String> {
    let wire: ModelsWire =
        serde_json::from_str(text).map_err(|e| format!("invalid models response: {e}"))?;
    Ok(wire
        .data
        .into_iter()
        .map(|m| m.id)
        .filter(|id| !id.is_empty())
        .collect())
}

fn truncate(s: &str) -> String {
    s.chars().take(300).collect()
}

#[derive(Debug, Deserialize)]
struct ChatWire {
    #[serde(default)]
    choices: Vec<ChoiceWire>,
    #[serde(default)]
    model: String,
    #[serde(default)]
    usage: Option<UsageWire>,
}

#[derive(Debug, Deserialize)]
struct ChoiceWire {
    #[serde(default)]
    message: Option<MessageWire>,
}

#[derive(Debug, Deserialize, Default)]
struct MessageWire {
    #[serde(default)]
    content: String,
}

#[derive(Debug, Deserialize, Default)]
struct UsageWire {
    #[serde(default)]
    prompt_tokens: u64,
    #[serde(default)]
    completion_tokens: u64,
}

#[derive(Debug, Deserialize)]
struct ModelsWire {
    #[serde(default)]
    data: Vec<IdWire>,
}

#[derive(Debug, Deserialize)]
struct IdWire {
    #[serde(default)]
    id: String,
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Exactly what kotlinx.serialization produces for the Kotlin
    /// AiProviderConfig (camelCase, "type" enum by name).
    const KOTLIN_CONFIG_JSON: &str = r#"{
        "id": "p1",
        "type": "OpenRouter",
        "baseUrl": "",
        "apiKey": "sk-or-…",
        "model": "qwen/qwen3-14b",
        "temperature": 0.4,
        "maxTokens": 1024
    }"#;

    #[test]
    fn parses_kotlin_provider_config() {
        let config: AiProviderConfig = serde_json::from_str(KOTLIN_CONFIG_JSON).expect("config");
        assert_eq!(config.provider_type, "OpenRouter");
        assert_eq!(config.model, "qwen/qwen3-14b");
        assert_eq!(config.temperature, 0.4);
        assert_eq!(config.max_tokens, 1024);
    }

    #[test]
    fn provider_config_defaults_match_kotlin() {
        // kotlinx Json has encodeDefaults=false: temperature/maxTokens may be
        // absent from the wire; the Rust defaults must match Kotlin's
        // (0.4 / 2048).
        let config: AiProviderConfig =
            serde_json::from_str(r#"{"id":"p2","type":"Custom","baseUrl":"https://x/v1","apiKey":"k","model":"m"}"#)
                .expect("config");
        assert_eq!(config.temperature, 0.4);
        assert_eq!(config.max_tokens, 2048);
    }

    #[test]
    fn parses_kotlin_roles_case_insensitively_and_sends_lowercase() {
        // Kotlin AiMessage serializes AiRole as "User"/"Assistant"/"System".
        let messages: Vec<AiMessage> = serde_json::from_str(
            r#"[{"role":"User","content":"hi"},{"role":"Assistant","content":"hello"},{"role":"System","content":"be brief"}]"#,
        )
        .expect("kotlin messages parse");
        assert_eq!(messages[0].role, "user");
        assert_eq!(messages[1].role, "assistant");
        assert_eq!(messages[2].role, "system");
        // Outbound request body must use the lowercase wire format.
        let config: AiProviderConfig =
            serde_json::from_str(KOTLIN_CONFIG_JSON).expect("config");
        let body = build_chat_body(&config, &messages);
        assert_eq!(body["messages"][0]["role"], "user");
        assert_eq!(body["messages"][1]["role"], "assistant");
        assert_eq!(body["messages"][0]["content"], "hi");
        assert_eq!(body["model"], "qwen/qwen3-14b");
        assert_eq!(body["max_tokens"], 1024);
        // Unknown roles are rejected, not guessed.
        assert!(serde_json::from_str::<AiMessage>(r#"{"role":"robot","content":"x"}"#).is_err());
    }

    #[test]
    fn parses_chat_response_fixture() {
        let result = parse_chat_response(
            r#"{"choices":[{"message":{"role":"assistant","content":"hello there"}}],
                "model":"qwen/qwen3-14b",
                "usage":{"prompt_tokens":10,"completion_tokens":5}}"#,
        )
        .expect("chat response parses");
        assert_eq!(result.content, "hello there");
        assert_eq!(result.model, "qwen/qwen3-14b");
        assert_eq!(result.prompt_tokens, 10);
        assert_eq!(result.completion_tokens, 5);
        assert!(parse_chat_response(r#"{"choices":[]}"#).is_err());
        assert!(parse_chat_response("not json").is_err());
    }

    #[test]
    fn parses_models_response_fixture() {
        let models = parse_models_response(r#"{"data":[{"id":"a/b"},{"id":"c/d"},{"id":""}]}"#)
            .expect("models parse");
        assert_eq!(models, vec!["a/b".to_string(), "c/d".to_string()]);
        assert!(parse_models_response("not json").is_err());
    }

    #[test]
    fn chat_body_carries_system_context_first() {
        // The app sends the FL Assistant system prompt (built from the
        // bundled guide/tasks/account context) as the first message; the
        // outbound body must preserve it, the conversation and the tuning.
        let config: AiProviderConfig = serde_json::from_str(KOTLIN_CONFIG_JSON).expect("config");
        let messages: Vec<AiMessage> = serde_json::from_str(
            r#"[{"role":"System","content":"You are the FL airdrop assistant for the FLOP Testnet."},
                {"role":"User","content":"faucet cooldown?"}]"#,
        )
        .expect("messages");
        let body = build_chat_body(&config, &messages);
        assert_eq!(body["messages"].as_array().map(Vec::len), Some(2));
        assert_eq!(body["messages"][0]["role"], "system");
        assert!(body["messages"][0]["content"]
            .as_str()
            .unwrap_or("")
            .contains("FLOP Testnet"));
        assert_eq!(body["messages"][1]["role"], "user");
        assert_eq!(body["messages"][1]["content"], "faucet cooldown?");
        assert_eq!(body["model"], "qwen/qwen3-14b");
        assert_eq!(body["temperature"], 0.4);
        assert_eq!(body["max_tokens"], 1024);
    }

    #[test]
    fn resolves_provider_presets() {
        let mut config: AiProviderConfig =
            serde_json::from_str(KOTLIN_CONFIG_JSON).expect("config");
        assert_eq!(resolve_base_url(&config), crate::AI_OPENROUTER_BASE);
        config.provider_type = "NvidiaNim".to_string();
        assert_eq!(resolve_base_url(&config), crate::AI_NIM_BASE);
        config.provider_type = "Custom".to_string();
        config.base_url = "https://example.com/v1/".to_string();
        assert_eq!(resolve_base_url(&config), "https://example.com/v1");
    }
}
