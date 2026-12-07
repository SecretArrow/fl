package com.secretarrow.fl.core.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.data.model.AirdropTask
import com.secretarrow.fl.core.data.model.TaskCategory
import com.secretarrow.fl.core.data.model.TaskDifficulty
import com.secretarrow.fl.core.data.model.TaskLink
import com.secretarrow.fl.core.data.model.TaskState
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * [AirdropRepository] with the task catalog bundled in assets/tasks.json and
 * per-task progress stored as a JSON map in Preferences.
 *
 * The catalog is loaded from assets exactly once (mutex + cache); a read or
 * parse failure degrades silently to an empty catalog so the UI can still show
 * progress and rules while offline or after a bad bundle.
 */
@Singleton
class AirdropRepositoryImpl
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val dataStore: DataStore<Preferences>,
    ) : AirdropRepository {
        private val tasksMutex = Mutex()

        @Volatile
        private var tasksCache: List<AirdropTask>? = null

        override val tasks: Flow<List<AirdropTask>> = flow { emit(loadTasksOnce()) }

        override val progress: Flow<Map<String, TaskState>> =
            dataStore.data
                .map { prefs -> decodeProgress(prefs[KEY_PROGRESS]) }

        override fun taskWithProgress(): Flow<List<Pair<AirdropTask, TaskState>>> =
            combine(tasks, progress) { catalog, progressMap ->
                catalog.map { task ->
                    task to progressMap.getOrElse(task.id) { TaskState(taskId = task.id, done = false) }
                }
            }

        override suspend fun setDone(
            taskId: String,
            done: Boolean,
        ) {
            dataStore.edit { prefs ->
                val current = decodeProgress(prefs[KEY_PROGRESS])
                val next =
                    if (done) {
                        current + (taskId to TaskState(taskId = taskId, done = true, doneAtEpochMs = System.currentTimeMillis()))
                    } else {
                        current - taskId
                    }
                prefs[KEY_PROGRESS] = json.encodeToString(next)
            }
        }

        override suspend fun doneCount(): Int = progress.first().values.count { it.done }

        private suspend fun loadTasksOnce(): List<AirdropTask> {
            tasksCache?.let { return it }
            return tasksMutex.withLock {
                tasksCache ?: loadTasksFromAssets().also { tasksCache = it }
            }
        }

        /** Reads assets/tasks.json on the IO dispatcher; failures degrade to emptyList. */
        private suspend fun loadTasksFromAssets(): List<AirdropTask> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val raw =
                        context.assets
                            .open(TASKS_ASSET)
                            .bufferedReader()
                            .use { it.readText() }
                    json.decodeFromString<TasksFile>(raw).tasks.map { it.toTask() }
                }.getOrDefault(emptyList())
            }

        private fun decodeProgress(raw: String?): Map<String, TaskState> = raw?.let { runCatching { json.decodeFromString<Map<String, TaskState>>(it) }.getOrNull() } ?: emptyMap()

        companion object {
            private const val TASKS_ASSET = "tasks.json"
            private val KEY_PROGRESS = stringPreferencesKey("airdrop_task_progress")
            private val json = Json { ignoreUnknownKeys = true }
        }
    }

// ---------------------------------------------------------------------------
// Wire format of assets/tasks.json
// ---------------------------------------------------------------------------

@Serializable
private data class TaskLinkFile(
    val label: String = "",
    val url: String = "",
)

@Serializable
private data class TaskFile(
    val id: String,
    val category: String = "Setup",
    val title: String = "",
    val description: String = "",
    val detail: String? = null,
    val links: List<TaskLinkFile> = emptyList(),
    val difficulty: String = "Easy",
) {
    fun toTask() =
        AirdropTask(
            id = id,
            // Category strings are exactly "Setup" / "Daily" / "Advanced" / "Safety".
            category = runCatching { TaskCategory.valueOf(category) }.getOrDefault(TaskCategory.Setup),
            title = title,
            description = description,
            detail = detail,
            links =
                links
                    .filter { it.label.isNotBlank() && it.url.isNotBlank() }
                    .map { TaskLink(label = it.label, url = it.url) },
            difficulty = runCatching { TaskDifficulty.valueOf(difficulty) }.getOrDefault(TaskDifficulty.Easy),
        )
}

@Serializable
private data class TasksFile(
    val updatedAt: String? = null,
    val tasks: List<TaskFile> = emptyList(),
)
