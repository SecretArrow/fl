package com.secretarrow.fl.testing

import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.data.model.AccountBalance
import com.secretarrow.fl.core.data.model.AiChatResult
import com.secretarrow.fl.core.data.model.AiMessage
import com.secretarrow.fl.core.data.model.AiProviderConfig
import com.secretarrow.fl.core.data.model.AiProviderType
import com.secretarrow.fl.core.data.model.AiRole
import com.secretarrow.fl.core.data.model.AirdropTask
import com.secretarrow.fl.core.data.model.AppSettings
import com.secretarrow.fl.core.data.model.ChatSession
import com.secretarrow.fl.core.data.model.CoreVersion
import com.secretarrow.fl.core.data.model.DidKey
import com.secretarrow.fl.core.data.model.FaucetClaimResult
import com.secretarrow.fl.core.data.model.FaucetStatus
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import com.secretarrow.fl.core.data.model.NotificationPrefs
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskDifficulty
import com.secretarrow.fl.core.data.model.TaskLink
import com.secretarrow.fl.core.data.model.TaskState
import com.secretarrow.fl.core.data.model.WalletAccount
import com.secretarrow.fl.core.data.repo.AiRepository
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.data.repo.StatsRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.notifications.Notifier
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.core.rust.FlCoreException
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow

/**
 * Deterministic in-memory fakes for every injectable dependency of the app.
 * They never touch the network, the Android Keystore, or FlCore JNI.
 */
class FakeFlCoreBridge : FlCoreBridge {
    var versionResult: CoreVersion = testCoreVersion()
    var generateMnemonicResult: String = TEST_MNEMONIC_12
    var verifyMnemonicResult: Boolean = true
    var importWalletAddress: String = TEST_ADDRESS
    var balanceResult: AccountBalance = testBalance()
    var faucetStatusResult: FaucetStatus = testFaucetStatus()
    var faucetClaimResult: FaucetClaimResult =
        FaucetClaimResult(granted = true, amountFlop = "10", requiresWeb = false, url = "https://faucet.flop.network", message = "Granted 10 FLOP")
    var networkStatsResult: NetworkStats = testNetworkStats()
    var leaderboardResult: List<MinerInfo> = emptyList()
    var aiChatResult: AiChatResult = AiChatResult(content = "test answer", model = "test-model", promptTokens = 12, completionTokens = 34)
    var aiModelsResult: List<String> = listOf("model-a", "model-b")
    var didResult: DidKey = DidKey(did = "did:key:z6MkTest", secretHex = "001122")

    var generateMnemonicError: Throwable? = null
    var verifyMnemonicError: Throwable? = null
    var importWalletError: Throwable? = null
    var balanceError: Throwable? = null
    var faucetStatusError: Throwable? = null
    var faucetClaimError: Throwable? = null
    var networkStatsError: Throwable? = null
    var leaderboardError: Throwable? = null
    var aiChatError: Throwable? = null
    var aiModelsError: Throwable? = null

    val generateMnemonicCalls = mutableListOf<Int>()
    val verifyMnemonicCalls = mutableListOf<String>()
    val importWalletCalls = mutableListOf<String>()
    val balanceCalls = mutableListOf<String>()
    val faucetStatusCalls = mutableListOf<Unit>()
    val faucetClaimCalls = mutableListOf<String>()
    val networkStatsCalls = mutableListOf<Unit>()
    val leaderboardCalls = mutableListOf<Unit>()
    val aiChatCalls = mutableListOf<Pair<AiProviderConfig, List<AiMessage>>>()
    val aiModelsCalls = mutableListOf<AiProviderConfig>()
    var createDidCalls: Int = 0

    override suspend fun version(): CoreVersion = versionResult

    override suspend fun generateMnemonic(words: Int): String {
        generateMnemonicCalls += words
        generateMnemonicError?.let { throw it }
        return generateMnemonicResult
    }

    override suspend fun verifyMnemonic(mnemonic: String): Boolean {
        verifyMnemonicCalls += mnemonic
        verifyMnemonicError?.let { throw it }
        return verifyMnemonicResult
    }

    override suspend fun importWallet(mnemonic: String): String {
        importWalletCalls += mnemonic
        importWalletError?.let { throw it }
        return importWalletAddress
    }

    override suspend fun balance(address: String): AccountBalance {
        balanceCalls += address
        balanceError?.let { throw it }
        return balanceResult
    }

    override suspend fun faucetStatus(): FaucetStatus {
        faucetStatusCalls += Unit
        faucetStatusError?.let { throw it }
        return faucetStatusResult
    }

    override suspend fun faucetClaim(address: String): FaucetClaimResult {
        faucetClaimCalls += address
        faucetClaimError?.let { throw it }
        return faucetClaimResult
    }

    override suspend fun networkStats(): NetworkStats {
        networkStatsCalls += Unit
        networkStatsError?.let { throw it }
        return networkStatsResult
    }

    override suspend fun leaderboard(): List<MinerInfo> {
        leaderboardCalls += Unit
        leaderboardError?.let { throw it }
        return leaderboardResult
    }

    override suspend fun aiChat(
        config: AiProviderConfig,
        messages: List<AiMessage>,
    ): AiChatResult {
        aiChatCalls += config to messages
        aiChatError?.let { throw it }
        return aiChatResult
    }

    override suspend fun aiModels(config: AiProviderConfig): List<String> {
        aiModelsCalls += config
        aiModelsError?.let { throw it }
        return aiModelsResult
    }

    override suspend fun createDid(): DidKey {
        createDidCalls++
        return didResult
    }

    override suspend fun didSign(
        secretHex: String,
        message: String,
    ): String = "test-signature"

    override suspend fun technocoreSignedUrl(
        secretHex: String,
        room: String,
        nick: String,
        text: String,
    ): String = "https://chat.flop.network/$room"
}

class FakeWalletRepository : WalletRepository {
    val accountsFlow = MutableStateFlow<List<WalletAccount>>(emptyList())
    val activeIdFlow = MutableStateFlow<String?>(null)
    val seeds = mutableMapOf<String, String>()

    /** When set, [accounts] throws instead of emitting (used for Error-state UI tests). */
    var failAccounts: Boolean = false

    override val accounts: Flow<List<WalletAccount>>
        get() = if (failAccounts) flow { throw IllegalStateException("datastore broken") } else accountsFlow

    override val activeAccount: Flow<WalletAccount?> =
        combine(accounts, activeIdFlow) { accounts, activeId ->
            accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()
        }

    var nextAccountIndex: Int = 0
    var createWalletError: Throwable? = null
    var importWalletError: Throwable? = null
    var refreshBalanceError: Throwable? = null
    var didResult: DidKey = DidKey(did = "did:key:z6MkFake", secretHex = "aabb")

    val createWalletCalls = mutableListOf<Pair<String, Int>>()
    val importWalletCalls = mutableListOf<Pair<String, String>>()
    val setActiveCalls = mutableListOf<String>()
    val deleteCalls = mutableListOf<String>()
    val revealMnemonicCalls = mutableListOf<String>()
    val refreshBalanceCalls = mutableListOf<String>()
    val didCalls = mutableListOf<Unit>()

    override suspend fun createWallet(
        name: String,
        words: Int,
    ): WalletAccount {
        createWalletCalls += name to words
        createWalletError?.let { throw it }
        return addAccount(name)
    }

    override suspend fun importWallet(
        name: String,
        mnemonic: String,
    ): WalletAccount {
        importWalletCalls += name to mnemonic
        importWalletError?.let { throw it }
        return addAccount(name)
    }

    override suspend fun setActive(id: String) {
        setActiveCalls += id
        activeIdFlow.value = id
    }

    override suspend fun delete(id: String) {
        deleteCalls += id
        accountsFlow.value = accountsFlow.value.filterNot { it.id == id }
        seeds.remove(id)
        if (activeIdFlow.value == id) activeIdFlow.value = null
    }

    override suspend fun revealMnemonic(id: String): String {
        revealMnemonicCalls += id
        return seeds[id] ?: throw FlCoreException("No recovery phrase stored for this account")
    }

    override suspend fun refreshBalance(id: String): WalletAccount {
        refreshBalanceCalls += id
        refreshBalanceError?.let { throw it }
        val account =
            accountsFlow.value.firstOrNull { it.id == id }
                ?: throw FlCoreException("Account not found")
        val updated = account.copy(balance = testBalance(address = account.address))
        accountsFlow.value = accountsFlow.value.map { if (it.id == id) updated else it }
        return updated
    }

    override suspend fun getAccount(id: String): WalletAccount? = accountsFlow.value.firstOrNull { it.id == id }

    override suspend fun did(): DidKey {
        didCalls += Unit
        return didResult
    }

    private fun addAccount(name: String): WalletAccount {
        val account = testAccount(id = "account-${nextAccountIndex++}", name = name.ifBlank { "Account $nextAccountIndex" })
        accountsFlow.value = accountsFlow.value + account
        seeds[account.id] = TEST_MNEMONIC_12
        activeIdFlow.value = account.id
        return account
    }
}

class FakeAirdropRepository : AirdropRepository {
    val tasksFlow = MutableStateFlow<List<AirdropTask>>(emptyList())
    val progressFlow = MutableStateFlow<Map<String, TaskState>>(emptyMap())

    /** When set, a [setDone] call suspends until completed (optimistic-overlay tests). */
    var setDoneGate: CompletableDeferred<Unit>? = null

    override val tasks: Flow<List<AirdropTask>> get() = tasksFlow
    override val progress: Flow<Map<String, TaskState>> get() = progressFlow

    override fun taskWithProgress(): Flow<List<Pair<AirdropTask, TaskState>>> =
        combine(tasksFlow, progressFlow) { catalog, progress ->
            catalog.map { task ->
                task to progress.getOrElse(task.id) { TaskState(taskId = task.id, done = false) }
            }
        }

    val setDoneCalls = mutableListOf<Pair<String, Boolean>>()

    override suspend fun setDone(
        taskId: String,
        done: Boolean,
    ) {
        setDoneCalls += taskId to done
        setDoneGate?.await()
        progressFlow.value =
            if (done) {
                progressFlow.value + (taskId to TaskState(taskId = taskId, done = true, doneAtEpochMs = 0L))
            } else {
                progressFlow.value - taskId
            }
    }

    override suspend fun doneCount(): Int = progressFlow.value.values.count { it.done }
}

class FakeStatsRepository : StatsRepository {
    val cachedFlow = MutableStateFlow<NetworkStats?>(null)
    val leaderboardFlow = MutableStateFlow<List<MinerInfo>>(emptyList())

    override val cached: Flow<NetworkStats?> get() = cachedFlow
    override val leaderboard: Flow<List<MinerInfo>> get() = leaderboardFlow

    val refreshCalls = mutableListOf<Unit>()

    var refreshImpl: suspend () -> NetworkStats = {
        testNetworkStats().also { cachedFlow.value = it }
    }

    override suspend fun refresh(): NetworkStats {
        refreshCalls += Unit
        return refreshImpl()
    }
}

class FakeSettingsRepository : SettingsRepository {
    val settingsFlow = MutableStateFlow(AppSettings())

    /** When set, [settings] throws instead of emitting (defensive-code tests). */
    private var failing = false

    override val settings: Flow<AppSettings>
        get() = if (failing) flow { throw IllegalStateException("settings store broken") } else settingsFlow

    val updateCalls = mutableListOf<(AppSettings) -> AppSettings>()
    var updateError: Throwable? = null

    fun failSettings() {
        failing = true
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        updateCalls += transform
        updateError?.let { throw it }
        settingsFlow.value = transform(settingsFlow.value)
    }
}

class FakeAiRepository : AiRepository {
    val configsFlow = MutableStateFlow<List<AiProviderConfig>>(emptyList())
    val activeConfigFlow = MutableStateFlow<AiProviderConfig?>(null)
    val sessionsFlow = MutableStateFlow<List<ChatSession>>(emptyList())

    override val configs: Flow<List<AiProviderConfig>> get() = configsFlow
    override val activeConfig: Flow<AiProviderConfig?> get() = activeConfigFlow
    override val sessions: Flow<List<ChatSession>> get() = sessionsFlow

    val saveConfigCalls = mutableListOf<AiProviderConfig>()
    val deleteConfigCalls = mutableListOf<String>()
    val setActiveConfigCalls = mutableListOf<String?>()
    val newSessionCalls = mutableListOf<Unit>()
    val deleteSessionCalls = mutableListOf<String>()
    val sendCalls = mutableListOf<Pair<String, String>>()
    val testConfigCalls = mutableListOf<AiProviderConfig>()

    var sendError: Throwable? = null
    var saveConfigError: Throwable? = null
    var testConfigResult: Boolean = true

    override suspend fun saveConfig(config: AiProviderConfig) {
        saveConfigCalls += config
        saveConfigError?.let { throw it }
        configsFlow.value =
            if (configsFlow.value.any { it.id == config.id }) {
                configsFlow.value.map { if (it.id == config.id) config else it }
            } else {
                configsFlow.value + config
            }
        if (activeConfigFlow.value == null) activeConfigFlow.value = config
    }

    override suspend fun deleteConfig(id: String) {
        deleteConfigCalls += id
        configsFlow.value = configsFlow.value.filterNot { it.id == id }
        if (activeConfigFlow.value?.id == id) activeConfigFlow.value = null
    }

    override suspend fun setActiveConfig(id: String?) {
        setActiveConfigCalls += id
        activeConfigFlow.value = configsFlow.value.firstOrNull { it.id == id }
    }

    override suspend fun newSession(): ChatSession {
        newSessionCalls += Unit
        val session = ChatSession(id = UUID.randomUUID().toString(), title = "New chat", createdAt = 0L)
        sessionsFlow.value = sessionsFlow.value + session
        return session
    }

    override suspend fun deleteSession(id: String) {
        deleteSessionCalls += id
        sessionsFlow.value = sessionsFlow.value.filterNot { it.id == id }
    }

    override suspend fun send(
        sessionId: String,
        userMessage: String,
    ): ChatSession {
        sendCalls += sessionId to userMessage
        sendError?.let { throw it }
        val session =
            sessionsFlow.value.firstOrNull { it.id == sessionId }
                ?: error("Chat session not found")
        val updated =
            session.copy(
                messages =
                    session.messages +
                        AiMessage(role = AiRole.User, content = userMessage) +
                        AiMessage(role = AiRole.Assistant, content = "test answer"),
            )
        sessionsFlow.value = sessionsFlow.value.map { if (it.id == sessionId) updated else it }
        return updated
    }

    override suspend fun testConfig(config: AiProviderConfig): Boolean {
        testConfigCalls += config
        return testConfigResult
    }
}

class FakeNotifier : Notifier {
    var channelsEnsured: Boolean = false
    var notificationsEnabled: Boolean = true
    var cancelAllCount: Int = 0

    val dailyReminders = mutableListOf<Pair<Boolean, Int>>()
    val faucetReadyCalls = mutableListOf<Boolean>()
    val snapshotAlerts = mutableListOf<Pair<Boolean, Long>>()

    override fun ensureChannels() {
        channelsEnsured = true
    }

    override fun areNotificationsEnabled(): Boolean = notificationsEnabled

    override fun postDailyReminder(
        enabled: Boolean,
        hour: Int,
    ) {
        // Mirror SystemNotifier: a disabled reminder never posts, so callers
        // observe "stays silent" exactly like against the real implementation.
        if (!enabled) return
        dailyReminders += enabled to hour
    }

    override fun postFaucetReady(enabled: Boolean) {
        if (!enabled) return
        faucetReadyCalls += enabled
    }

    override fun postSnapshotAlert(
        enabled: Boolean,
        daysLeft: Long,
    ) {
        if (!enabled) return
        snapshotAlerts += enabled to daysLeft
    }

    override fun cancelAll() {
        cancelAllCount++
    }
}

/**
 * Deterministic AES-GCM vault (fixed key derived from a constant, so round-trips
 * are stable). Mirrors the KeystoreVault blob contract without the Android Keystore.
 */
class FakeCryptoVault : CryptoVault {
    private val key =
        SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest("fl-test-vault-key".toByteArray(Charsets.UTF_8)),
            "AES",
        )

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return byteArrayOf(MAGIC) + cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        check(blob.firstOrNull() == MAGIC) { "Unknown vault blob" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(1, IV_LEN + 1)))
        return cipher.doFinal(blob.copyOfRange(IV_LEN + 1, blob.size))
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val MAGIC: Byte = 0x46
        const val IV_LEN = 12
    }
}

class RecordingNav : com.secretarrow.fl.nav.Nav {
    val opened = mutableListOf<String>()
    val openedExternalUrls = mutableListOf<String>()

    override fun openGuide() {
        opened += "guide"
    }

    override fun openSettings() {
        opened += "settings"
    }

    override fun openWallet() {
        opened += "wallet"
    }

    override fun openAirdrop() {
        opened += "airdrop"
    }

    override fun openStats() {
        opened += "stats"
    }

    override fun openAi() {
        opened += "ai"
    }

    override fun openCreateWallet() {
        opened += "create-wallet"
    }

    override fun openImportWallet() {
        opened += "import-wallet"
    }

    override fun openAccount(accountId: String) {
        opened += "account:$accountId"
    }

    override fun openExternal(url: String) {
        openedExternalUrls += url
    }
}

// ---------------------------------------------------------------------------
// Test data builders
// ---------------------------------------------------------------------------

const val TEST_MNEMONIC_12 = "legal winner thank year wave sausage worth useful legal winner thank yellow"
const val TEST_ADDRESS = "5GrwmaFNkTzQ2AbCdEfGh"
const val DAY_MS = 86_400_000L

fun testCoreVersion() =
    CoreVersion(
        version = "0.1.0-test",
        network = "flop_testnet",
        chain = "FLOP Testnet",
        ss58Format = 42,
        tokenSymbol = "FLOP",
        tokenDecimals = 18,
    )

fun testBalance(
    address: String = TEST_ADDRESS,
    freeFlop: String = "1.5",
    reservedFlop: String = "0",
    nonce: Long = 3,
) = AccountBalance(address = address, freeFlop = freeFlop, reservedFlop = reservedFlop, nonce = nonce)

fun testFaucetStatus(
    status: String = "running",
    minimumRefillSpendFlop: String = "0.5",
    refillFlop: String = "10",
    rolling24hCapFlop: String = "10",
    cooldownSeconds: Long = 86_400L,
) = FaucetStatus(
    status = status,
    balanceFlop = "1000000",
    dailyCapUsedFlop = "0.5",
    dailyCapLimitFlop = "10",
    dailyCapRemainingFlop = "9.5",
    grantFlop = "10",
    refillFlop = refillFlop,
    rolling24hCapFlop = rolling24hCapFlop,
    minimumRefillSpendFlop = minimumRefillSpendFlop,
    chatStarterAvailable = true,
    chatStarterUrl = "https://chat.flop.network",
    cooldownSeconds = cooldownSeconds,
    faucetUrl = "https://faucet.flop.network",
)

fun testNetworkStats(
    headBlock: Long = 980_903L,
    readyMiners: Int = 204,
) = NetworkStats(
    headBlock = headBlock,
    feeMultiplier = 1.25,
    readyMiners = readyMiners,
    minEscrowFlop = "100",
    recommendedDailyGrantFlop = "10",
    updatedAt = "2026-12-07T00:00:00Z",
    gpusH100e = 1_234.5,
    gpuProviders = 12,
)

fun testMinerInfo(name: String = "miner-1") =
    MinerInfo(
        name = name,
        operator = "operator-$name",
        address = TEST_ADDRESS,
        model = "H100e",
        ready = true,
        inProgress = 2,
        latencyMs = 42,
        minEscrowFlop = "100",
    )

fun testAccount(
    id: String = "account-1",
    name: String = "Account 1",
    address: String = TEST_ADDRESS,
    balance: AccountBalance? = null,
) = WalletAccount(id = id, name = name, address = address, publicKeyHex = "", createdAt = 0L, balance = balance)

fun testTask(
    id: String,
    category: TaskCategory = TaskCategory.Setup,
    title: String = "Task $id",
    description: String = "Description $id",
    detail: String? = null,
    difficulty: TaskDifficulty = TaskDifficulty.Easy,
    links: List<TaskLink> = emptyList(),
) = AirdropTask(
    id = id,
    category = category,
    title = title,
    description = description,
    detail = detail,
    links = links,
    difficulty = difficulty,
)

fun testTaskState(
    taskId: String,
    done: Boolean = true,
) = TaskState(taskId = taskId, done = done, doneAtEpochMs = if (done) 0L else null)

fun testAiProviderConfig(
    id: String = "config-1",
    apiKey: String = "sk-test-1234",
    model: String = "test-model",
) = AiProviderConfig(
    id = id,
    type = AiProviderType.OpenRouter,
    baseUrl = "https://openrouter.ai/api/v1",
    apiKey = apiKey,
    model = model,
    temperature = 0.4,
    maxTokens = 2048,
)

fun testNotifications(
    dailyReminderEnabled: Boolean = true,
    reminderHour: Int = 9,
    reminderMinute: Int = 0,
    faucetReminderEnabled: Boolean = true,
    snapshotAlertsEnabled: Boolean = true,
) = NotificationPrefs(
    dailyReminderEnabled = dailyReminderEnabled,
    reminderHour = reminderHour,
    reminderMinute = reminderMinute,
    faucetReminderEnabled = faucetReminderEnabled,
    snapshotAlertsEnabled = snapshotAlertsEnabled,
)

fun networkError(): IOException = IOException("offline (test)")
