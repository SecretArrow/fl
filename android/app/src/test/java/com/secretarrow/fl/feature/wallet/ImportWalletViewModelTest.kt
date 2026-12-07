package com.secretarrow.fl.feature.wallet

import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.TEST_MNEMONIC_12
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ImportWalletViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val walletRepo = FakeWalletRepository()
    private val bridge = FakeFlCoreBridge()

    @Test
    fun `a blank phrase clears the validity without calling the core`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange("   ")
            advanceUntilIdle()

            assertEquals("   ", vm.uiState.value.mnemonic)
            assertNull(vm.uiState.value.valid)
            assertFalse(vm.uiState.value.checking)
            assertTrue(bridge.verifyMnemonicCalls.isEmpty())
        }

    @Test
    fun `a valid phrase is verified after the debounce with trimming`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange("  $TEST_MNEMONIC_12  ")
            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(listOf(TEST_MNEMONIC_12), bridge.verifyMnemonicCalls)
            assertFalse(state.checking)
            assertEquals(true, state.valid)
        }

    @Test
    fun `an invalid phrase is reported as invalid`() =
        runTest {
            bridge.verifyMnemonicResult = false
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange("not the real words")
            advanceUntilIdle()

            assertEquals(false, vm.uiState.value.valid)
        }

    @Test
    fun `retyping the phrase re-verifies only the latest input`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange("first attempt phrase")
            advanceTimeBy(100)
            vm.onMnemonicChange("second attempt phrase")
            advanceUntilIdle()

            assertEquals(listOf("second attempt phrase"), bridge.verifyMnemonicCalls)
            assertEquals("second attempt phrase", vm.uiState.value.mnemonic)
        }

    @Test
    fun `importing before verification succeeds fails with guidance`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.import()
            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(
                "This recovery phrase is not valid. Check every word and try again.",
                state.error,
            )
            assertNull(state.importedAccount)
            assertTrue(walletRepo.importWalletCalls.isEmpty())
        }

    @Test
    fun `importing a verified phrase stores it with a defaulted name`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange(TEST_MNEMONIC_12)
            advanceUntilIdle()
            vm.import()
            advanceUntilIdle()
            val state = vm.uiState.value

            assertTrue(walletRepo.importWalletCalls.isNotEmpty())
            assertEquals(listOf("Imported wallet" to TEST_MNEMONIC_12), walletRepo.importWalletCalls)
            assertNotNull(state.importedAccount)
            assertNull(state.error)
            assertFalse(state.importing)
        }

    @Test
    fun `import failure surfaces the inline error`() =
        runTest {
            walletRepo.importWalletError = IllegalStateException("core offline")
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onMnemonicChange(TEST_MNEMONIC_12)
            advanceUntilIdle()
            vm.import()
            advanceUntilIdle()

            assertEquals("Could not import the wallet: core offline.", vm.uiState.value.error)
            assertNull(vm.uiState.value.importedAccount)
        }

    @Test
    fun `a custom name is used when importing`() =
        runTest {
            val vm = ImportWalletViewModel(walletRepo, bridge)

            vm.onNameChange("Hopper")
            vm.onMnemonicChange(TEST_MNEMONIC_12)
            advanceUntilIdle()
            vm.import()
            advanceUntilIdle()

            assertEquals(listOf("Hopper" to TEST_MNEMONIC_12), walletRepo.importWalletCalls)
        }
}
