# FL — Contribution & Development Policy

This repo contains **two front-ends over one shared Rust core**:

| Folder | Engine | Ships as |
| --- | --- | --- |
| `android/` | Kotlin + Jetpack Compose (Navigation 3, Material 3), Rust via JNI (`libflcore.so`) | Signed APK, split per ABI |
| `desktop/` | Tauri v2 (Rust backend links `core/` directly, no build-step web frontend) | `.deb`, `.AppImage`, `.exe` (NSIS) |
| `core/` | Pure Rust crate (`flcore`) shared by both | library |

## Non-negotiable rules

1. **Every feature is implemented on BOTH platforms** unless it is technically
   impossible on one engine (e.g. Android biometric unlock). If you implement it
   on one side only, open an issue titled `parity: <feature>` and say why.
   Feature logic belongs in `core/` whenever it is reusable.
2. **No local builds. Ever.** All builds, tests and releases happen through
   GitHub Actions (`.github/workflows/`). Reason: reproducibility + signing.
   You may run `cargo fmt`/`ktlint` locally if you have the tools, but the
   pipeline is the source of truth.
3. **Every feature ships with tests** — unit tests (and Robolectric Compose UI
   tests on Android) at minimum. CI fails without them.
4. **UI rules (Android):** never use snackbars, toasts, or floating text popups;
   use `InlineBanner`. Never overlap the status bar or gesture nav bar — consume
   `innerPadding` / `safeDrawingPadding` on every screen. Dark-first Material 3.
5. **Security:** seed phrases and API keys are encrypted at rest (Android
   Keystore / OS keychain). Never log secrets. Never commit keystores, tokens
   or passwords (`.gitignore` blocks `*.jks`, `.env`).
6. **HTTP**: always send the latest stable Chrome UA (`UA_CHROME_ANDROID` /
   `UA_CHROME_DESKTOP` in `core/src/lib.rs`). Bump both when a new stable ships.
7. **Version bumps**: update `android/app/build.gradle.kts` version and
   `desktop/src-tauri/tauri.conf.json` + Cargo versions together; releases are
   cut by pushing a `vX.Y.Z` tag (CI signs and publishes).

## Layout cheatsheet

- Kotlin contracts that `core/` must match:
  `android/app/src/main/java/com/secretarrow/fl/core/rust/FlCore.kt` (JNI) and
  `FlCoreBridge.kt` (JSON envelope — field names are the wire format).
- Shared data models: `android/.../core/data/model/Models.kt`.
- Bundled content (`tasks.json`, `guide.json`, `stats_fallback.json`) lives in
  `docs/content/` and is copied into `android/app/src/main/assets/` and
  `desktop/src/` — regenerate both copies together.

## CI/CD (see `.github/workflows/`)

- `rust-ci.yml` — fmt + clippy + `cargo test` for `core/` and the desktop backend.
- `android-ci.yml` — ktlint, detekt, Android Lint, Robolectric unit+UI tests,
  debug build (with Rust `.so` for all ABIs).
- `android-e2e.yml` — instrumented tests on an API 34 emulator (push to main).
- `desktop-ci.yml` — desktop build + tests on Linux.
- `release.yml` — on tag `v*`: unzips `android/signing/key-sign-apk.zip`
  (password in secret `FL_KEYSIGN_ZIP_PASSWORD`), signs per-ABI split APKs,
  builds desktop bundles, publishes a GitHub Release.
- `auto-fix.yml` — formatters (cargo fmt, ktlint -F) push a `[autofix]` commit.

## Airdrop context

The app helps users participate in the **FLOP Network genesis airdrop**
(testnet activity, snapshot ~late Feb 2027, genesis Q1 2027). Content must
encourage *genuine* usage only — self-mining, wash-spending and bot farming
are banned on-chain and flagged accounts forfeit rewards. See `docs/`.
