//! Context-aware system prompt for the AI assistant.
//!
//! Mirrors the Android `AiContext` spirit: the assistant gets the user's real
//! airdrop context (task progress, guide section titles, active wallet, cached
//! balance, faucet/safety rules) plus hard safety rules:
//! - never encourage scams, wash-spending or reward farming;
//! - never suggest buying FLOP — there is no token yet (testnet only until
//!   genesis, expected Q1 2027);
//! - never ask for or repeat the user's seed phrase.

/// Builds the system prompt.
///
/// * `tasks_done` / `tasks_total` — airdrop checklist progress
/// * `guide_titles` — section titles of the bundled guide
/// * `wallet_name` / `wallet_addr` / `balance_flop` — active wallet context
/// * `faucet_rules` — rule strings extracted from tasks.json (Safety/faucet
///   categories), falling back to [`DEFAULT_RULES`]
pub fn build_system_prompt(
    tasks_done: usize,
    tasks_total: usize,
    guide_titles: &[String],
    wallet_name: Option<&str>,
    wallet_addr: Option<&str>,
    balance_flop: Option<&str>,
    faucet_rules: &[String],
) -> String {
    let mut s = String::new();

    s.push_str(
        "You are the FL assistant, embedded in the FL Toolkit desktop app for the FLOP Network \
genesis airdrop (testnet). You help the user complete genuine testnet activity: wallets, faucet \
claims, daily inference sessions, miner stats and the airdrop checklist.\n\n",
    );

    // --- user context -----------------------------------------------------
    s.push_str("USER CONTEXT\n");
    match (tasks_total, tasks_done) {
        (0, _) => s.push_str("- Airdrop checklist: no tasks loaded yet.\n"),
        (total, done) => {
            s.push_str(&format!(
                "- Airdrop checklist: {done} of {total} tasks done.\n"
            ));
        }
    }
    if guide_titles.is_empty() {
        s.push_str("- Guide: no sections loaded.\n");
    } else {
        s.push_str("- Guide sections available: ");
        s.push_str(&guide_titles.join(", "));
        s.push_str(".\n");
    }
    match (wallet_addr, wallet_name) {
        (Some(addr), name) => {
            let name = name.unwrap_or("Account");
            s.push_str(&format!("- Active wallet: {name} ({addr})"));
            if let Some(balance) = balance_flop {
                s.push_str(&format!(", last known balance {balance} FLOP (testnet funds)"));
            }
            s.push_str(".\n");
        }
        (None, _) => s.push_str("- No wallet is connected yet.\n"),
    }
    s.push_str("- Snapshot: expected around late February 2027; genesis expected Q1 2027.\n\n");

    // --- rules ------------------------------------------------------------
    s.push_str("RULES\n");
    if faucet_rules.is_empty() {
        for rule in DEFAULT_RULES {
            s.push_str(&format!("- {rule}\n"));
        }
    } else {
        for rule in faucet_rules {
            s.push_str(&format!("- {}\n", rule.trim()));
        }
    }
    s.push_str(
        "- Be concise and practical; use plain English; suggest only actions available in the \
FL Toolkit app (wallet, faucet, tasks, stats, chat).\n",
    );
    s.push_str(
        "- If you are unsure about on-chain facts, say so plainly instead of inventing \
numbers, dates or links.\n",
    );
    s
}

/// Fallback rules when tasks.json carries no Safety/faucet entries yet
/// (content is enriched by the docs agent later).
pub const DEFAULT_RULES: &[&str] = &[
    "Genuine usage only: self-mining, wash-spending and bot farming are banned on-chain and \
flagged accounts forfeit airdrop rewards.",
    "Never share your seed phrase with anyone — not with staff, not with this assistant, not \
in chat rooms; anyone asking for it is a scammer.",
    "There is no FLOP token to buy yet: the network is testnet-only until genesis (expected \
Q1 2027). Never suggest buying FLOP or 'investing'; watch out for fake sales and scams.",
    "Faucet funds are for testing genuine usage only; do not farm claims or spin up multiple \
accounts.",
];

#[cfg(test)]
mod tests {
    use super::*;

    fn rules() -> Vec<String> {
        DEFAULT_RULES.iter().map(|r| r.to_string()).collect()
    }

    #[test]
    fn prompt_contains_safety_rules() {
        let p = build_system_prompt(2, 5, &["Getting started".to_string()], Some("Main"), Some("5Grw…"), Some("12.5"), &rules());
        let lower = p.to_lowercase();
        assert!(lower.contains("never share your seed"));
        assert!(lower.contains("wash-spending"));
        assert!(lower.contains("no flop token to buy"));
        assert!(lower.contains("scam"));
    }

    #[test]
    fn prompt_contains_user_context() {
        let titles = vec!["Getting started".to_string(), "Safety".to_string()];
        let p = build_system_prompt(3, 7, &titles, Some("Main"), Some("5GrwvaFX…"), Some("42.1"), &rules());
        assert!(p.contains("3 of 7 tasks done"));
        assert!(p.contains("Getting started, Safety"));
        assert!(p.contains("Main (5GrwvaFX…)"));
        assert!(p.contains("42.1 FLOP"));
        assert!(p.contains("late February 2027"));
    }

    #[test]
    fn prompt_tolerates_empty_context() {
        let p = build_system_prompt(0, 0, &[], None, None, None, &[]);
        assert!(p.contains("No wallet is connected"));
        assert!(p.contains("no tasks loaded"));
        assert!(p.contains("no sections loaded"));
        assert!(p.contains("never share your seed")); // DEFAULT_RULES kick in
    }

    #[test]
    fn custom_rules_override_defaults() {
        let p = build_system_prompt(
            1,
            1,
            &[],
            None,
            None,
            None,
            &["Faucet grants reset every 24 hours.".to_string()],
        );
        assert!(p.contains("Faucet grants reset every 24 hours."));
        assert!(!p.contains("Genuine usage only"));
    }
}
