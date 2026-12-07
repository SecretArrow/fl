package com.secretarrow.fl.feature.wallet

import com.secretarrow.fl.core.data.model.FaucetClaimResult
import com.secretarrow.fl.testing.FakeFlCoreBridge
import com.secretarrow.fl.testing.FakeWalletRepository
import com.secretarrow.fl.testing.MainDispatcherRule
import com.secretarrow.fl.testing.TEST_ADDRESS
import com.secretarrow.fl.testing.networkError
import com.secretarrow.fl.testing.testAccount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WalletViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val walletRepo = FakeWalletRepository()
    private val bridge = FakeFlCoreBridge()

    @Test
    fun `content lists accounts with the active one and the faucet summary`() =
        runTest {
            val first = testAccount(id = "acc-1", name = "First")
            val second = testAccount(id = "acc-2", name = "Second")
            walletRepo.accountsFlow.value = listOf(first, second)
            walletRepo.activeIdFlow.value = "acc-2"
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            val state = settledContent(vm)

            assertEquals(listOf("acc-1", "acc-2"), state.accounts.map { it.id })
            assertEquals("acc-2", state.activeAccountId)
            assertEquals(
                "Spend 0.5 FLOP on real inference to unlock 10 FLOP refills, capped at 10 FLOP per 24 hours.",
                state.faucetSummary,
            )
            assertEquals(ClaimUi.Idle, state.claim)
            assertTrue(!state.offline)
        }

    @Test
    fun `claiming without any wallet fails with guidance instead of a crash`() =
        runTest {
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.faucetClaim()
            advanceUntilIdle()

            val claim = settledContent(vm).claim
            assertTrue(claim is ClaimUi.Failed)
            assertEquals("Create or import a wallet before claiming from the faucet.", (claim as ClaimUi.Failed).message)
            assertTrue(bridge.faucetClaimCalls.isEmpty())
        }

    @Test
    fun `a granted claim shows the amount and refreshes the balance`() =
        runTest {
            val account = testAccount(id = "acc-1")
            walletRepo.accountsFlow.value = listOf(account)
            walletRepo.activeIdFlow.value = account.id
            bridge.faucetClaimResult =
                FaucetClaimResult(
                    granted = true,
                    amountFlop = "10",
                    requiresWeb = false,
                    url = "https://faucet.flop.network",
                    message = "Granted",
                )
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            // The screen-load refresh() has already refreshed acc-1 once; the
            // claim must add exactly one more refresh of the same account.
            val refreshesBeforeClaim = walletRepo.refreshBalanceCalls.size
            vm.faucetClaim()
            advanceUntilIdle()

            assertEquals(ClaimUi.Granted("10"), settledContent(vm).claim)
            assertEquals(listOf(account.address), bridge.faucetClaimCalls)
            assertEquals(refreshesBeforeClaim + 1, walletRepo.refreshBalanceCalls.size)
            assertEquals("acc-1", walletRepo.refreshBalanceCalls.last())
        }

    @Test
    fun `a web-only claim surfaces the url with a default message`() =
        runTest {
            setupActiveWallet()
            bridge.faucetClaimResult =
                FaucetClaimResult(
                    granted = false,
                    amountFlop = null,
                    requiresWeb = true,
                    url = "https://faucet.flop.network/claim?nonce=1",
                    message = "  ",
                )
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.faucetClaim()
            advanceUntilIdle()

            assertEquals(
                ClaimUi.NeedsWeb(url = "https://faucet.flop.network/claim?nonce=1", message = "This claim needs to be completed in the web faucet."),
                settledContent(vm).claim,
            )
        }

    @Test
    fun `a rejected claim surfaces the faucet message`() =
        runTest {
            setupActiveWallet()
            bridge.faucetClaimResult =
                FaucetClaimResult(
                    granted = false,
                    amountFlop = null,
                    requiresWeb = false,
                    url = "https://faucet.flop.network",
                    message = "Daily cap reached",
                )
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.faucetClaim()
            advanceUntilIdle()

            assertEquals(ClaimUi.Failed("Daily cap reached"), settledContent(vm).claim)
        }

    @Test
    fun `an unreachable faucet fails the claim inline`() =
        runTest {
            setupActiveWallet()
            bridge.faucetClaimError = networkError()
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.faucetClaim()
            advanceUntilIdle()

            assertEquals(
                ClaimUi.Failed("Faucet unreachable — check your connection and try again."),
                settledContent(vm).claim,
            )
        }

    @Test
    fun `dismissClaim clears the banner back to idle`() =
        runTest {
            setupActiveWallet()
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.faucetClaim()
            advanceUntilIdle()
            vm.dismissClaim()
            advanceUntilIdle()

            assertEquals(ClaimUi.Idle, settledContent(vm).claim)
        }

    @Test
    fun `setActive records the selection`() =
        runTest {
            val vm = WalletViewModel(walletRepo, bridge)

            advanceUntilIdle()
            vm.setActive("acc-9")
            advanceUntilIdle()

            assertEquals(listOf("acc-9"), walletRepo.setActiveCalls)
        }

    private fun setupActiveWallet() {
        val account = testAccount(id = "acc-1", address = TEST_ADDRESS)
        walletRepo.accountsFlow.value = listOf(account)
        walletRepo.activeIdFlow.value = account.id
    }

    /** First settled content state (refresh finished), skipping the transient one. */
    private suspend fun settledContent(vm: WalletViewModel): WalletUiState.Content = vm.uiState.first { it is WalletUiState.Content && !it.refreshing } as WalletUiState.Content
}
