package com.secretarrow.fl.core.data.repo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskDifficulty
import com.secretarrow.fl.testing.newTestDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [AirdropRepositoryImpl] with the real bundled tasks.json asset and a fresh
 * file-backed Preferences DataStore per test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AirdropRepositoryImplTest {
    private lateinit var repo: AirdropRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        repo = AirdropRepositoryImpl(context, newTestDataStore("airdrop"))
    }

    @Test
    fun `loads all sixteen tasks from the bundled catalog`() =
        runTest {
            val tasks = repo.tasks.first()

            assertEquals(16, tasks.size)
            assertEquals("buat-dompet", tasks.first().id)
            assertEquals(TaskCategory.Setup, tasks.first().category)
        }

    @Test
    fun `catalog groups tasks into the four known categories`() =
        runTest {
            val byCategory =
                repo.tasks
                    .first()
                    .groupingBy { it.category }
                    .eachCount()

            assertEquals(5, byCategory[TaskCategory.Setup])
            assertEquals(4, byCategory[TaskCategory.Daily])
            assertEquals(4, byCategory[TaskCategory.Advanced])
            assertEquals(3, byCategory[TaskCategory.Safety])
        }

    @Test
    fun `catalog parses links and difficulty`() =
        runTest {
            val claimTask = repo.tasks.first().first { it.id == "klaim-faucet-pertama" }

            assertEquals(1, claimTask.links.size)
            assertEquals("Buka faucet resmi", claimTask.links.single().label)
            assertEquals("https://faucet.flop.network", claimTask.links.single().url)
            assertEquals(TaskDifficulty.Easy, claimTask.difficulty)
        }

    @Test
    fun `setDone persists progress and doneCount follows`() =
        runTest {
            assertEquals(0, repo.doneCount())

            repo.setDone("buat-dompet", true)
            repo.setDone("pahami-planck", true)

            assertEquals(2, repo.doneCount())
            val progress = repo.progress.first()
            assertTrue(progress.getValue("buat-dompet").done)
            assertNotNull(progress.getValue("buat-dompet").doneAtEpochMs)
            assertTrue(progress.getValue("pahami-planck").done)
        }

    @Test
    fun `setDone false removes the entry again`() =
        runTest {
            repo.setDone("buat-dompet", true)
            repo.setDone("buat-dompet", false)

            assertEquals(0, repo.doneCount())
            assertFalse(repo.progress.first().containsKey("buat-dompet"))
        }

    @Test
    fun `taskWithProgress pairs every catalog task with a default pending state`() =
        runTest {
            repo.setDone("cek-statistik", true)

            val pairs = repo.taskWithProgress().first()

            assertEquals(16, pairs.size)
            val (task, state) = pairs.first { it.first.id == "cek-statistik" }
            assertEquals(task.id, state.taskId)
            assertTrue(state.done)
            val (otherTask, otherState) = pairs.first { it.first.id == "rutin-faucet" }
            assertEquals(otherTask.id, otherState.taskId)
            assertFalse(otherState.done)
            assertEquals(null, otherState.doneAtEpochMs)
        }
}
