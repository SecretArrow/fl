# FL — FLOP Network Airdrop Toolkit (Android)

Aplikasi Android pendamping untuk mengikuti **genesis airdrop FLOP Network**
(aktivitas testnet; snapshot ~akhir Februari 2027, genesis ~Q1 2027).
Aplikasi mendorong *pemakaian yang sungguhan* — self-mining, wash-spending,
dan bot farming dilarang on-chain dan akun yang ditandai kehilangan reward.

## Fitur

- **Dompet** — buat/impor dompet sr25519 (mnemonic BIP-39), alamat SS58,
  seed phrase dienkripsi di Android Keystore, tampilkan/scan QR.
- **Faucet testnet** — klaim dengan cooldown 24 jam dan indikator status.
- **Statistik jaringan** — head block, ready miners, fee multiplier, min escrow,
  chart dengan fallback offline (`stats_fallback.json`).
- **Tugas airdrop** — 16 tugas terpantau (Setup/Daily/Advanced/Safety) dengan
  progres, dari `tasks.json`.
- **FL Assistant** — asisten AI dengan konteks on-chain (provider via
  pengaturan; kunci API dienkripsi).
- **Panduan** — cara ikut airdrop, aturan anti-sybil, linimasa snapshot,
  FAQ keamanan (`guide.json`).
- **Reminder harian & sync latar belakang** — WorkManager (Hilt),
  notifikasi tepat waktu.

## Arsitektur

| Folder | Isi |
| --- | --- |
| `android/` | Kotlin + Jetpack Compose (Navigation 3, Material 3, Hilt, WorkManager), Rust via JNI (`libflcore.so`) |
| `core/` | Crate Rust murni `flcore`: wallet, ss58, rpc, faucet, stats, did, ai, http |
| `docs/content/` | Sumber konten bundled (`tasks.json`, `guide.json`, `stats_fallback.json`) → disalin ke `android/app/src/main/assets/` |

Kontrak JNI: `android/.../core/rust/FlCore.kt` (14 `external fun`) ↔
`core/src/jni.rs` (14 export `Java_com_secretarrow_fl_core_rust_FlCore_*`).
Envelop JSON: `FlCoreBridge.kt` — nama field = wire format.

## Build & test (CI, tanpa build lokal)

Semua build/test/rilis lewat GitHub Actions (`.github/workflows/`):

- `rust-ci.yml` — fmt + clippy + 53 unit test `core/`.
- `android-ci.yml` — ktlint, detekt, Android Lint, 189 unit + Robolectric
  Compose UI test, `assembleDebug` dengan `libflcore.so` 4 ABI.
- `android-e2e.yml` — instrumented test di emulator API 34.
- `auto-fix.yml` — cargo fmt + ktlint -F, commit `[autofix]` harian.
- `release.yml` — pada tag `vX.Y.Z`: unzip `android/signing/key-sign-apk.zip`
  (password di secret `FL_KEYSIGN_ZIP_PASSWORD`), build + sign APK split per
  ABI, publish GitHub Release.

Rilis memerlukan secrets: `FL_KEYSIGN_ZIP_PASSWORD`, `FL_STORE_PASSWORD`,
`FL_KEY_ALIAS`, `FL_KEY_PASSWORD`.

## Keamanan

Seed phrase dan kunci API dienkripsi (Android Keystore via `KeystoreVault`).
Keystore tidak pernah dikommit mentah — hanya zip berkata sandi di
`android/signing/`. `.env`, `*.jks`, dan token diblokir `.gitignore`.

## Lisensi

MIT — lihat [LICENSE](LICENSE).
