// Prevents an additional console window on Windows in release builds.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
//
// SECURITY: no seed phrase or API key is ever logged anywhere in this crate.
// `wallet_create` returns the mnemonic to the UI exactly once; afterwards it
// is only exposed through the explicit `wallet_reveal` command, and at rest it
// lives in secrets.json with 0600 permissions (see state.rs / README.md).

mod ai_context;
mod commands;
mod state;

use tauri::Manager;

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_notification::init())
        .setup(|app| {
            // Persisted state lives in <app config dir>/fl-desktop:
            //   Linux:   ~/.config/com.secretarrow.fl.desktop/fl-desktop/
            //   macOS:   ~/Library/Application Support/com.secretarrow.fl.desktop/fl-desktop/
            //   Windows: %APPDATA%\com.secretarrow.fl.desktop\fl-desktop\
            let base = app
                .path()
                .app_config_dir()
                .map_err(|e| format!("cannot resolve the app config dir: {e}"))?;
            let dir = base.join("fl-desktop");
            std::fs::create_dir_all(&dir)
                .map_err(|e| format!("cannot create {}: {e}", dir.display()))?;
            app.manage(state::AppState::new(dir));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::wallet_list,
            commands::wallet_create,
            commands::wallet_import,
            commands::wallet_active,
            commands::wallet_set_active,
            commands::wallet_reveal,
            commands::wallet_delete,
            commands::balance_refresh,
            commands::faucet_status,
            commands::faucet_claim,
            commands::stats_refresh,
            commands::leaderboard,
            commands::tasks_load,
            commands::tasks_state_get,
            commands::tasks_state_set,
            commands::guide_load,
            commands::ai_models,
            commands::ai_chat,
            commands::sessions_list,
            commands::session_new,
            commands::session_delete,
            commands::settings_get,
            commands::settings_set,
            commands::did_create,
            commands::notif_test,
            commands::notif_daily,
            commands::notif_snapshot,
            commands::open_external,
        ])
        .run(tauri::generate_context!())
        .expect("error while running FL desktop");
}
