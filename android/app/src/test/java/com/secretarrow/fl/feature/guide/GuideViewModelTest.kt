package com.secretarrow.fl.feature.guide

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.secretarrow.fl.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * GuideViewModel reads the bundled guide.json on Dispatchers.IO. The test uses an unconfined
 * Main dispatcher so the load starts eagerly and then awaits the settled state (event-driven,
 * no polling, no sleeps).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GuideViewModelTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `loading the bundled guide succeeds`() =
        runTest {
            val vm = GuideViewModel(context)

            val state = vm.uiState.first { !it.loading }

            assertNull(state.error)
            assertNotNull(state.guide)
            assertEquals("2026-12-07", state.guide?.updatedAt)
        }

    @Test
    fun `the bundled guide has five sections with content`() =
        runTest {
            val vm = GuideViewModel(context)

            val state = vm.uiState.first { !it.loading }

            assertEquals(5, state.guide?.sections?.size)
            assertTrue(state.guide?.sections?.all { it.steps.isNotEmpty() } == true)
        }

    @Test
    fun `retry reloads the guide`() =
        runTest {
            val vm = GuideViewModel(context)
            vm.uiState.first { !it.loading }

            vm.retry()
            val state = vm.uiState.first { !it.loading }

            assertEquals("2026-12-07", state.guide?.updatedAt)
            assertNull(state.error)
        }
}
