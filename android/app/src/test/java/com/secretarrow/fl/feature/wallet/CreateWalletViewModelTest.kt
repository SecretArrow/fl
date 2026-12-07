package com.secretarrow.fl.feature.wallet

import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.TEST_MNEMONIC_12
import com.secretarrow.fl.testing.testAccount
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CreateWalletViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val walletRepo = FakeWalletRepository()

    @Test
    fun `word count defaults to twelve and accepts only twelve or twenty-four`() =
        runTest {
            val vm = CreateWalletViewModel(walletRepo)

            assertEquals(12, vm.uiState.value.words)

            vm.setWords(24)
            assertEquals(24, vm.uiState.value.words)

            vm.setWords(13)
            assertEquals(24, vm.uiState.value.words) // rejected, unchanged
        }

    @Test
    fun `name is editable until the account exists`() =
        runTest {
            val vm = CreateWalletViewModel(walletRepo)

            vm.onNameChange("Hopper")
            assertEquals("Hopper", vm.uiState.value.name)
        }

    @Test
    fun `generate creates the wallet with a defaulted name and existing count`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "existing-1"))
            val vm = CreateWalletViewModel(walletRepo)

            advanceUntilIdle()
            vm.setWords(24)
            vm.generate()
            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(listOf("Account 2" to 24), walletRepo.createWalletCalls)
            assertFalse(state.creating)
            assertNull(state.error)
            assertEquals(
                walletRepo.accountsFlow.value
                    .last()
                    .id,
                state.account?.id,
            )
            assertFalse(state.revealed)
            assertNull(state.mnemonic)
        }

    @Test
    fun `generate failure shows the inline error`() =
        runTest {
            walletRepo.createWalletError = IllegalStateException("core offline")
            val vm = CreateWalletViewModel(walletRepo)

            advanceUntilIdle()
            vm.generate()
            advanceUntilIdle()
            val state = vm.uiState.value

            assertFalse(state.creating)
            assertEquals("Could not create the wallet: core offline.", state.error)
            assertNull(state.account)
        }

    @Test
    fun `reveal decrypts and shows the recovery phrase exactly once`() =
        runTest {
            val vm = CreateWalletViewModel(walletRepo)

            advanceUntilIdle()
            vm.generate()
            advanceUntilIdle()

            vm.reveal()
            advanceUntilIdle()
            val state = vm.uiState.value

            assertEquals(TEST_MNEMONIC_12, state.mnemonic)
            assertTrue(state.revealed)
            assertEquals(listOf(state.account?.id), walletRepo.revealMnemonicCalls)
        }

    @Test
    fun `confirmSaved only works after the phrase was revealed`() =
        runTest {
            val vm = CreateWalletViewModel(walletRepo)

            advanceUntilIdle()
            vm.generate()
            advanceUntilIdle()

            vm.confirmSaved()
            assertFalse(vm.uiState.value.savedConfirmed)

            vm.reveal()
            advanceUntilIdle()
            vm.confirmSaved()

            assertTrue(vm.uiState.value.savedConfirmed)
        }

    @Test
    fun `a second generate call is ignored once the account exists`() =
        runTest {
            val vm = CreateWalletViewModel(walletRepo)

            advanceUntilIdle()
            vm.generate()
            advanceUntilIdle()
            vm.generate()
            advanceUntilIdle()

            assertEquals(1, walletRepo.createWalletCalls.size)
        }
}
