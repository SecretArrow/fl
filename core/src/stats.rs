//! Network stats: flopmesh.com indexers + gpus.flop.finance GPU market snapshot.
//!
//! - `GET https://flopmesh.com/api/miners` → `{"readyCount":N,"data":[…]}`
//!   (miner entries mix camelCase and snake_case keys; `minEscrowFlop` may be
//!   a number or a string — coerced here).
//! - `GET https://flopmesh.com/live` → `{"head":N,"feeMultiplier":F,
//!   "terms":{"min_escrow_flop":"1.5","recommended_daily_grant_flop":"2.5"},…}`
//! - `GET https://gpus.flop.finance/api/snapshot.csv` → CSV with header
//!   `collected_at,provider,gpu_class,status,best_price_usd_hr,
//!    price_usd_per_h100e_hr,known_units,known_h100e,gn_weight,gn_estimated,
//!    regions`; sums `known_h100e` (skipping empty rows) and counts distinct
//!    providers. Best effort: a GPU failure never fails the stats call.

use serde::Deserialize;
use serde_json::Value;

const MINERS_URL: &str = "https://flopmesh.com/api/miners";
const LIVE_URL: &str = "https://flopmesh.com/live";
const GPUS_SNAPSHOT_URL: &str = "https://gpus.flop.finance/api/snapshot.csv";

/// Aggregated network stats; field names are the Kotlin `NetworkStatsPayload`
/// wire contract (camelCase).
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct NetworkStats {
    pub head_block: u64,
    pub fee_multiplier: f64,
    pub ready_miners: u32,
    pub min_escrow_flop: String,
    pub recommended_daily_grant_flop: String,
    pub updated_at: Option<String>,
    pub gpus_h100e: Option<f64>,
    pub gpu_providers: Option<u32>,
}

/// One miner on the public leaderboard; field names are the Kotlin
/// `MinerPayload` wire contract (camelCase).
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MinerInfo {
    pub name: String,
    pub operator: String,
    pub miner: String,
    pub model: String,
    pub ready: bool,
    pub in_progress: u32,
    pub latency_ms: u64,
    pub min_escrow_flop: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct MinersWire {
    #[serde(default)]
    ready_count: Option<u32>,
    #[serde(default)]
    head: Option<u64>,
    #[serde(default)]
    updated_at: Option<String>,
    #[serde(default)]
    data: Vec<MinerWire>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
struct MinerWire {
    #[serde(default)]
    name: String,
    #[serde(default)]
    operator: String,
    #[serde(default)]
    miner: String,
    #[serde(default)]
    model: String,
    #[serde(default)]
    ready: bool,
    #[serde(rename = "in_progress", default)]
    in_progress: u32,
    #[serde(default)]
    latency_ms: u64,
    #[serde(default, deserialize_with = "de_flop")]
    min_escrow_flop: String,
}

#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
struct LiveWire {
    #[serde(default)]
    head: Option<u64>,
    #[serde(default)]
    fee_multiplier: Option<f64>,
    #[serde(default)]
    updated: Option<String>,
    #[serde(default)]
    terms: Option<TermsWire>,
}

#[derive(Debug, Clone, Default, Deserialize)]
struct TermsWire {
    #[serde(default, deserialize_with = "de_opt_flop")]
    min_escrow_flop: Option<String>,
    #[serde(default, deserialize_with = "de_opt_flop")]
    recommended_daily_grant_flop: Option<String>,
}

/// Aggregates flopmesh /api/miners + /live (+ gpus snapshot, best effort).
pub fn network_stats() -> Result<NetworkStats, String> {
    let miners = parse_miners(&crate::http::get_text(MINERS_URL)?)?;
    let live = parse_live(&crate::http::get_text(LIVE_URL)?)?;
    // The GPU market CSV is best effort — its failure must not fail stats.
    let gpus = gpu_snapshot().ok();
    Ok(aggregate(&miners, &live, gpus))
}

/// Top ready miners (leaderboard), least-loaded first:
/// ready only, then ascending in-progress jobs, then ascending latency.
pub fn leaderboard() -> Result<Vec<MinerInfo>, String> {
    let miners = parse_miners(&crate::http::get_text(MINERS_URL)?)?;
    Ok(leaderboard_from(&miners))
}

pub(crate) fn parse_miners(text: &str) -> Result<MinersWire, String> {
    serde_json::from_str(text).map_err(|e| format!("invalid /api/miners JSON: {e}"))
}

pub(crate) fn parse_live(text: &str) -> Result<LiveWire, String> {
    serde_json::from_str(text).map_err(|e| format!("invalid /live JSON: {e}"))
}

fn aggregate(miners: &MinersWire, live: &LiveWire, gpus: Option<(f64, u32)>) -> NetworkStats {
    let ready = miners
        .ready_count
        .unwrap_or_else(|| miners.data.iter().filter(|m| m.ready).count() as u32);
    let terms = live.terms.clone().unwrap_or_default();
    NetworkStats {
        head_block: live.head.or(miners.head).unwrap_or(0),
        fee_multiplier: live.fee_multiplier.unwrap_or(0.0),
        ready_miners: ready,
        min_escrow_flop: terms
            .min_escrow_flop
            .clone()
            .unwrap_or_else(|| "0".to_string()),
        recommended_daily_grant_flop: terms
            .recommended_daily_grant_flop
            .clone()
            .unwrap_or_else(|| "0".to_string()),
        updated_at: miners.updated_at.clone().or_else(|| live.updated.clone()),
        gpus_h100e: gpus.map(|(h100e, _)| h100e),
        gpu_providers: gpus.map(|(_, providers)| providers),
    }
}

fn leaderboard_from(miners: &MinersWire) -> Vec<MinerInfo> {
    let mut ready: Vec<MinerInfo> = miners
        .data
        .iter()
        .filter(|m| m.ready)
        .map(|m| MinerInfo {
            name: m.name.clone(),
            operator: m.operator.clone(),
            miner: m.miner.clone(),
            model: m.model.clone(),
            ready: m.ready,
            in_progress: m.in_progress,
            latency_ms: m.latency_ms,
            min_escrow_flop: m.min_escrow_flop.clone(),
        })
        .collect();
    ready.sort_by(|a, b| {
        a.in_progress
            .cmp(&b.in_progress)
            .then_with(|| a.latency_ms.cmp(&b.latency_ms))
            .then_with(|| a.name.cmp(&b.name))
    });
    ready
}

/// GPU market snapshot: (sum of known_h100e, distinct providers).
fn gpu_snapshot() -> Result<(f64, u32), String> {
    let text = crate::http::get_text(GPUS_SNAPSHOT_URL)?;
    parse_gpu_csv(&text)
}

/// Parses the snapshot CSV (quote-aware, header-driven column lookup).
pub(crate) fn parse_gpu_csv(text: &str) -> Result<(f64, u32), String> {
    let mut lines = text.lines();
    let header = lines.next().ok_or("empty GPU snapshot CSV")?;
    let cols = split_csv_line(header);
    let idx_provider = cols
        .iter()
        .position(|c| c.trim() == "provider")
        .ok_or("GPU snapshot CSV has no provider column")?;
    let idx_h100e = cols
        .iter()
        .position(|c| c.trim() == "known_h100e")
        .ok_or("GPU snapshot CSV has no known_h100e column")?;
    let mut sum = 0.0f64;
    let mut providers: std::collections::BTreeSet<String> = std::collections::BTreeSet::new();
    for line in lines {
        if line.trim().is_empty() {
            continue;
        }
        let cols = split_csv_line(line);
        if cols.len() <= idx_provider.max(idx_h100e) {
            continue;
        }
        let provider = cols[idx_provider].trim();
        if !provider.is_empty() {
            providers.insert(provider.to_string());
        }
        // Empty known_h100e cells (the common case) are skipped.
        if let Ok(v) = cols[idx_h100e].trim().parse::<f64>() {
            sum += v;
        }
    }
    Ok((sum, providers.len() as u32))
}

/// Minimal CSV line splitter (handles quoted fields containing commas).
fn split_csv_line(line: &str) -> Vec<String> {
    let mut cols = Vec::new();
    let mut cur = String::new();
    let mut in_quotes = false;
    for c in line.chars() {
        match c {
            '"' => in_quotes = !in_quotes,
            ',' if !in_quotes => cols.push(std::mem::take(&mut cur)),
            _ => cur.push(c),
        }
    }
    cols.push(cur);
    cols
}

/// Deserializes a FLOP amount that may arrive as a string or a number.
fn de_flop<'de, D>(d: D) -> Result<String, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let v = Value::deserialize(d)?;
    Ok(flop_value_to_string(&v))
}

/// Same, but for optional fields (null stays None).
fn de_opt_flop<'de, D>(d: D) -> Result<Option<String>, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let v = Value::deserialize(d)?;
    Ok(match v {
        Value::Null => None,
        other => Some(flop_value_to_string(&other)),
    })
}

fn flop_value_to_string(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        Value::Number(n) => n
            .as_u64()
            .map(|u| u.to_string())
            .or_else(|| n.as_f64().map(|f| format!("{f}")))
            .unwrap_or_else(|| "0".to_string()),
        _ => "0".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MINERS_FIXTURE: &str = r#"{
        "network": "testnet",
        "how": "take the first entry of the model you want",
        "indexerUrl": "https://flopmesh.com",
        "updatedAt": "2026-12-07T04:20:31.000Z",
        "head": 982870,
        "readyCount": 2,
        "data": [
            {"name":"m23","operator":"flopmesh","miner":"5HHZnQykL1Eq8WVmHgEwywso3TV4wrKrNMqPSJQ2xCM5fScy","endpoint":"https://m23.flopmesh.com","model":"qwen/qwen3-14b","modelHash":"0x4f8fcb14","ready":true,"gasPaused":false,"offerOnly":false,"waiting":0,"in_progress":1,"capacity_fits":true,"capacity_free_slots":31,"latencyMs":341,"minEscrowFlop":"1.50","recommendedEscrowFlop":"1.50","maxTurns":1024,"maxDurationSeconds":1200},
            {"name":"m39","operator":"flopmesh","miner":"5EcfXcmvyjTLbnkhA7cUUn4E1aZ3uM2F1pXjHkBq5tSxKVNP","endpoint":"https://m39.flopmesh.com","model":"qwen/qwen3-4b","modelHash":"0xf2a08aee","ready":true,"gasPaused":false,"offerOnly":false,"waiting":0,"in_progress":0,"capacity_fits":true,"capacity_free_slots":32,"latencyMs":498,"minEscrowFlop":30,"recommendedEscrowFlop":"30.0","maxTurns":32,"maxDurationSeconds":1200},
            {"name":"m15","operator":"flopmesh","miner":"5DkT9NnBXqDpTqLmLPoMDN89tWtGZ5CdwLJ1p5A6NqXG4xY2","model":"qwen/qwen3-4b","ready":false,"waiting":0,"in_progress":7,"capacity_fits":false,"capacity_free_slots":0,"latencyMs":120,"minEscrowFlop":"30.0"}
        ]
    }"#;

    const LIVE_FIXTURE: &str = r#"{
        "updated": "2026-12-07T04:21:04.721Z",
        "head": 982870,
        "feeMultiplier": 781.666,
        "how": "take the first entry of the model you want",
        "indexerUrl": "https://flopmesh.com",
        "terms": {"min_escrow_flop": "1.5", "recommended_daily_grant_flop": "2.5", "max_model_len": 40960}
    }"#;

    const GPU_CSV_FIXTURE: &str = "collected_at,provider,gpu_class,status,best_price_usd_hr,price_usd_per_h100e_hr,known_units,known_h100e,gn_weight,gn_estimated,regions\n\
        2026-12-07 04:14:40.497,akash,a10,unknown,,,,,,,\n\
        2026-12-07 04:14:40.497,akash,a100,available,,,52,24.4857,0.47087904824851284,False,US\n\
        2026-12-07 04:14:40.497,aws,a100,available,,,40,1.308,0.5,False,\"US, EU\"\n\
        2026-12-07 04:14:40.497,azure,h100,available,,,10,0.0,0.9,True,US\n\
        2026-12-07 04:14:40.497,aws,a10,unknown,,,,,,,\n";

    #[test]
    fn parses_miners_fixture() {
        let m = parse_miners(MINERS_FIXTURE).expect("miners parse");
        assert_eq!(m.ready_count, Some(2));
        assert_eq!(m.updated_at.as_deref(), Some("2026-12-07T04:20:31.000Z"));
        assert_eq!(m.data.len(), 3);
        let m23 = &m.data[0];
        assert_eq!(m23.name, "m23");
        assert!(m23.ready);
        assert_eq!(m23.in_progress, 1);
        assert_eq!(m23.latency_ms, 341);
        assert_eq!(m23.min_escrow_flop, "1.50");
        // numeric minEscrowFlop is coerced to a string
        assert_eq!(m.data[1].min_escrow_flop, "30");
    }

    #[test]
    fn parses_live_fixture() {
        let l = parse_live(LIVE_FIXTURE).expect("live parses");
        assert_eq!(l.head, Some(982870));
        assert_eq!(l.fee_multiplier, Some(781.666));
        let terms = l.terms.unwrap_or_default();
        assert_eq!(terms.min_escrow_flop.as_deref(), Some("1.5"));
        assert_eq!(terms.recommended_daily_grant_flop.as_deref(), Some("2.5"));
    }

    #[test]
    fn aggregates_stats() {
        let miners = parse_miners(MINERS_FIXTURE).expect("miners");
        let live = parse_live(LIVE_FIXTURE).expect("live");
        let stats = aggregate(&miners, &live, Some((25.7937, 3)));
        assert_eq!(stats.head_block, 982870);
        assert_eq!(stats.fee_multiplier, 781.666);
        assert_eq!(stats.ready_miners, 2);
        assert_eq!(stats.min_escrow_flop, "1.5");
        assert_eq!(stats.recommended_daily_grant_flop, "2.5");
        assert_eq!(
            stats.updated_at.as_deref(),
            Some("2026-12-07T04:20:31.000Z")
        );
        assert_eq!(stats.gpus_h100e, Some(25.7937));
        assert_eq!(stats.gpu_providers, Some(3));
        // Without the GPU snapshot the fields are null, not errors.
        let stats = aggregate(&miners, &live, None);
        assert_eq!(stats.gpus_h100e, None);
        assert_eq!(stats.gpu_providers, None);
        // readyCount fallback: count ready entries when readyCount is absent.
        let mut miners2 = miners.clone();
        miners2.ready_count = None;
        assert_eq!(aggregate(&miners2, &live, None).ready_miners, 2);
    }

    #[test]
    fn leaderboard_is_ready_and_least_loaded_first() {
        let miners = parse_miners(MINERS_FIXTURE).expect("miners");
        let board = leaderboard_from(&miners);
        assert_eq!(
            board.iter().map(|m| m.name.as_str()).collect::<Vec<_>>(),
            vec!["m39", "m23"]
        ); // m39 (0 in progress) before m23 (1); m15 not ready → excluded
        assert!(board.iter().all(|m| m.ready));
    }

    #[test]
    fn parses_gpu_csv() {
        let (sum, providers) = parse_gpu_csv(GPU_CSV_FIXTURE).expect("csv parses");
        assert!((sum - 25.7937).abs() < 1e-9, "sum was {sum}");
        assert_eq!(providers, 3); // akash + aws + azure (aws rows deduplicated)
        assert!(parse_gpu_csv("").is_err());
        assert!(parse_gpu_csv("a,b,c\n1,2,3\n").is_err()); // no provider column
    }
}
