package com.secretarrow.fl.core.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.rust.FlCoreException
import com.secretarrow.fl.testing.FakeCryptoVault
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.TEST_MNEMONIC_12
import com.secretarrow.fl.testing.newTestDataStore
import com.secretarrow.fl.testing.testBalance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WalletRepositoryImplTest {
    private lateinit var bridge: FakeFlCoreBridge
    private lateinit var vault: CryptoVault
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repo: WalletRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        bridge = FakeFlCoreBridge()
        vault = FakeCryptoVault()
        dataStore = newTestDataStore("wallet")
        repo = WalletRepositoryImpl(bridge, vault, dataStore)
    }

    @Test
    fun `createWallet generates a phrase, imports the address and activates the account`() =
        runTest {
            val account = repo.createWallet("Main", 12)

            assertEquals(listOf(12), bridge.generateMnemonicCalls)
            assertEquals(listOf(TEST_MNEMONIC_12), bridge.importWalletCalls)
            assertEquals("Main", account.name)
            assertEquals(bridge.importWalletAddress, account.address)
            assertEquals(account, repo.activeAccount.first())
            assertEquals(1, repo.accounts.first().size)
        }

    @Test
    fun `createWallet defaults the name to the next account number`() =
        runTest {
            val account = repo.createWallet("  ", 12)

            assertEquals("Account 1", account.name)
        }

    @Test
    fun `the seed phrase is stored encrypted and revealMnemonic round-trips it`() =
        runTest {
            val account = repo.createWallet("Main", 12)

            val rawPrefs = dataStore.data.first().asMap()
            val seedEntry = rawPrefs.entries.first { it.key.name.startsWith("seed_") }
            val storedSeed = seedEntry.value as String

            assertFalse("seed must not be stored in plain text", storedSeed.contains(TEST_MNEMONIC_12))
            assertEquals(TEST_MNEMONIC_12, repo.revealMnemonic(account.id))
        }

    @Test
    fun `createWallet rejects a duplicate address`() =
        runTest {
            repo.createWallet("First", 12)

            try {
                repo.createWallet("Second", 12)
                error("expected FlCoreException")
            } catch (expected: FlCoreException) {
                assertEquals("This wallet is already on this device", expected.message)
            }
            assertEquals(1, repo.accounts.first().size)
        }

    @Test
    fun `importWallet verifies the phrase first and stores the account`() =
        runTest {
            val account = repo.importWallet("Imported", TEST_MNEMONIC_12)

            assertEquals(listOf(TEST_MNEMONIC_12), bridge.verifyMnemonicCalls)
            assertEquals("Imported", account.name)
            assertEquals(TEST_MNEMONIC_12, repo.revealMnemonic(account.id))
        }

    @Test
    fun `importWallet rejects an invalid recovery phrase`() =
        runTest {
            bridge.verifyMnemonicResult = false

            try {
                repo.importWallet("Bad", "not a valid phrase")
                error("expected FlCoreException")
            } catch (expected: FlCoreException) {
                assertEquals("Invalid recovery phrase", expected.message)
            }
            assertTrue(repo.accounts.first().isEmpty())
        }

    @Test
    fun `setActive switches the active account and delete falls back to the first`() =
        runTest {
            val first = repo.createWallet("First", 12)
            bridge.importWalletAddress = "5GrwmaOTHERaddress12345"
            val second = repo.createWallet("Second", 12)
            assertEquals(second.id, repo.activeAccount.first()?.id)

            repo.setActive(first.id)
            assertEquals(first.id, repo.activeAccount.first()?.id)

            repo.delete(first.id)
            // Fallback: active id removed, first remaining account becomes active.
            assertEquals(second.id, repo.activeAccount.first()?.id)
            assertEquals(listOf(second.id), repo.accounts.first().map { it.id })
        }

    @Test
    fun `delete removes the encrypted seed as well`() =
        runTest {
            val account = repo.createWallet("Main", 12)
            val rawKeys =
                dataStore.data
                    .first()
                    .asMap()
                    .keys
            assertTrue(rawKeys.any { it.name == "seed_${account.id}" })

            repo.delete(account.id)

            assertTrue(
                dataStore.data
                    .first()
                    .asMap()
                    .keys
                    .none { it.name == "seed_${account.id}" },
            )
            assertNull(repo.getAccount(account.id))
        }

    @Test
    fun `refreshBalance caches the fresh balance on the account`() =
        runTest {
            val account = repo.createWallet("Main", 12)
            bridge.balanceResult = testBalance(address = account.address, freeFlop = "42.5", nonce = 9)

            val refreshed = repo.refreshBalance(account.id)

            assertEquals("42.5", refreshed.balance?.freeFlop)
            assertEquals(9L, refreshed.balance?.nonce)
            assertEquals("42.5", repo.getAccount(account.id)?.balance?.freeFlop)
            assertEquals(listOf(account.address), bridge.balanceCalls)
        }

    @Test
    fun `refreshBalance fails for an unknown account`() =
        runTest {
            try {
                repo.refreshBalance("does-not-exist")
                error("expected FlCoreException")
            } catch (expected: FlCoreException) {
                assertEquals("Account not found", expected.message)
            }
        }

    @Test
    fun `did is created lazily once and then cached`() =
        runTest {
            val first = repo.did()
            val second = repo.did()

            assertEquals(first, second)
            assertEquals(1, bridge.createDidCalls)
            // The persisted identity must not contain the plain-text did document.
            val stored =
                dataStore.data
                    .first()
                    .asMap()
                    .entries
                    .first { it.key.name == "did_identity" }
                    .value as String
            assertFalse(stored.contains("did:key"))
        }
}
