package com.secretarrow.fl.feature.wallet

import androidx.lifecycle.SavedStateHandle
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.TEST_MNEMONIC_12
import com.secretarrow.fl.testing.networkError
import com.secretarrow.fl.testing.testAccount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccountDetailViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val walletRepo = FakeWalletRepository()

    @Test
    fun `content shows the account and whether it is active`() =
        runTest {
            val a1 = testAccount(id = "acc-1")
            val a2 = testAccount(id = "acc-2")
            walletRepo.accountsFlow.value = listOf(a1, a2)
            walletRepo.activeIdFlow.value = "acc-1"
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-2")))

            advanceUntilIdle()
            val state = content(vm)

            assertEquals("acc-2", state.account.id)
            assertFalse(state.isActive)
            assertNull(state.error)
        }

    @Test
    fun `a missing account resolves to NotFound`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "nope")))

            advanceUntilIdle()

            assertEquals(AccountDetailUiState.NotFound, vm.uiState.first { it !is AccountDetailUiState.Loading })
        }

    @Test
    fun `setAccountId switches the observed account`() =
        runTest {
            val a1 = testAccount(id = "acc-1")
            val a2 = testAccount(id = "acc-2")
            walletRepo.accountsFlow.value = listOf(a1, a2)
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle())
            vm.setAccountId("acc-2")

            advanceUntilIdle()

            assertEquals("acc-2", content(vm).account.id)
        }

    @Test
    fun `refreshBalance success clears the refreshing flag`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-1")))

            advanceUntilIdle()
            vm.refreshBalance()
            advanceUntilIdle()
            val state = content(vm)

            assertFalse(state.refreshing)
            assertNull(state.error)
            assertEquals(listOf("acc-1"), walletRepo.refreshBalanceCalls)
        }

    @Test
    fun `refreshBalance failure shows the offline error`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            walletRepo.refreshBalanceError = networkError()
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-1")))

            advanceUntilIdle()
            vm.refreshBalance()
            advanceUntilIdle()

            assertEquals("Balance refresh failed — you may be offline.", content(vm).error)
        }

    @Test
    fun `hold-to-reveal decrypts the seed and releasing clears it from memory`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            walletRepo.seeds["acc-1"] = TEST_MNEMONIC_12
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-1")))

            advanceUntilIdle()
            vm.onSeedHoldStarted()
            advanceUntilIdle()
            val revealed = content(vm)

            assertTrue(revealed.seedVisible)
            assertEquals(TEST_MNEMONIC_12, revealed.seed)
            assertEquals(listOf("acc-1"), walletRepo.revealMnemonicCalls)

            vm.onSeedHoldEnded()
            advanceUntilIdle()

            val cleared = content(vm)
            assertFalse(cleared.seedVisible)
            assertNull(cleared.seed)
        }

    @Test
    fun `setActive records the account switch`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-1")))

            advanceUntilIdle()
            vm.setActive()
            advanceUntilIdle()

            assertEquals(listOf("acc-1"), walletRepo.setActiveCalls)
            assertTrue(content(vm).isActive)
        }

    @Test
    fun `delete asks for confirmation and removes the account`() =
        runTest {
            walletRepo.accountsFlow.value = listOf(testAccount(id = "acc-1"))
            val vm = AccountDetailViewModel(walletRepo, SavedStateHandle(mapOf("accountId" to "acc-1")))

            advanceUntilIdle()
            vm.requestDelete()
            advanceUntilIdle()
            assertTrue(content(vm).confirmDelete)

            vm.cancelDelete()
            advanceUntilIdle()
            assertFalse(content(vm).confirmDelete)

            vm.delete()
            advanceUntilIdle()

            assertEquals(listOf("acc-1"), walletRepo.deleteCalls)
        }

    private suspend fun content(vm: AccountDetailViewModel): AccountDetailUiState.Content = vm.uiState.first { it is AccountDetailUiState.Content && !it.refreshing } as AccountDetailUiState.Content
}
