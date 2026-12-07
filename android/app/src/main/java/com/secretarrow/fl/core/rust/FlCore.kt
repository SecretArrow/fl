package com.secretarrow.fl.core.rust

/**
 * Thin JNI surface over the Rust core (`core/` crate, built as `libflcore.so`).
 *
 * Every function returns a JSON string with a uniform envelope:
 * `{"ok":true, ...payload}` or `{"ok":false,"error":"message"}`.
 * Kotlin never parses these directly — [RustFlCoreBridge] decodes them into typed
 * results. Unit/Robolectric tests must NEVER reference this object (they use
 * [FlCoreBridge] fakes); only instrumented e2e tests exercise the real library.
 *
 * SECURITY: keep all `external fun` private behind the bridge wrapper (android/skills
 * android-jni-security), never log payloads, and never pass file paths across JNI.
 */
internal object FlCore {
    init {
        // Lazy: object initialization only happens on first access, which never occurs
        // in JVM unit tests (they inject fakes instead of RustFlCoreBridge).
        System.loadLibrary("flcore")
    }

    external fun nativeVersion(): String

    external fun nativeGenerateMnemonic(words: Int): String

    external fun nativeVerifyMnemonic(mnemonic: String): String

    external fun nativeImportWallet(mnemonic: String): String

    external fun nativeBalance(address: String): String

    external fun nativeFaucetStatus(): String

    external fun nativeFaucetClaim(address: String): String

    external fun nativeNetworkStats(): String

    external fun nativeLeaderboard(): String

    external fun nativeAiChat(
        configJson: String,
        messagesJson: String,
    ): String

    external fun nativeAiModels(configJson: String): String

    external fun nativeDidCreate(): String

    external fun nativeDidSign(
        secretHex: String,
        message: String,
    ): String

    external fun nativeTechnocoreSignedUrl(
        secretHex: String,
        room: String,
        nick: String,
        text: String,
    ): String
}
