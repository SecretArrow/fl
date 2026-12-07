package com.secretarrow.fl.core.data.repo

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.secretarrow.fl.core.data.model.MinerInfo
import com.secretarrow.fl.core.data.model.NetworkStats
import com.secretarrow.fl.core.rust.FlCoreBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * [StatsRepository] with a DataStore cache (JSON) for both network stats and the
 * miner leaderboard, plus a bundled offline fallback (assets/stats_fallback.json).
 *
 * Refresh semantics:
 *  - Fresh stats are always saved on success; the leaderboard is best-effort, so a
 *    leaderboard failure never fails the stats refresh (the previously cached
 *    leaderboard is kept).
 *  - On network failure with a cache present the error is re-thrown so the UI can
 *    show a banner while cached data stays visible.
 *  - On network failure with no cache at all the bundled snapshot is persisted and
 *    returned with `updatedAt = null`, which the UI renders as a stale/offline value.
 */
@Singleton
class StatsRepositoryImpl
    @Inject
    constructor(
        private val bridge: FlCoreBridge,
        @ApplicationContext context: Context,
        private val dataStore: DataStore<Preferences>,
    ) : StatsRepository {
        private val appContext = context.applicationContext

        override val cached: Flow<NetworkStats?> =
            dataStore.data.map { prefs ->
                prefs[KEY_STATS]?.let { raw ->
                    runCatching { json.decodeFromString<NetworkStats>(raw) }.getOrNull()
                }
            }

        override val leaderboard: Flow<List<MinerInfo>> =
            dataStore.data.map { prefs ->
                prefs[KEY_LEADERBOARD]?.let { raw ->
                    runCatching { json.decodeFromString<List<MinerInfo>>(raw) }.getOrNull()
                } ?: emptyList()
            }

        override suspend fun refresh(): NetworkStats =
            withContext(Dispatchers.IO) {
                val fresh: NetworkStats
                try {
                    fresh = bridge.networkStats()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    // Keep the cache when we have one and surface the network error to the caller.
                    if (readCachedStats() != null) throw t
                    // No cache at all: persist the bundled snapshot so the UI has data to show.
                    val fallback = loadFallback() ?: throw t
                    persist(fallback, emptyList())
                    return@withContext fallback
                }
                val miners =
                    runCatching { bridge.leaderboard() }
                        .getOrElse { cachedLeaderboard() }
                persist(fresh, miners)
                fresh
            }

        private suspend fun readCachedStats(): NetworkStats? =
            dataStore.data.first()[KEY_STATS]?.let { raw ->
                runCatching { json.decodeFromString<NetworkStats>(raw) }.getOrNull()
            }

        private suspend fun cachedLeaderboard(): List<MinerInfo> =
            dataStore.data.first()[KEY_LEADERBOARD]?.let { raw ->
                runCatching { json.decodeFromString<List<MinerInfo>>(raw) }.getOrNull()
            } ?: emptyList()

        private suspend fun persist(
            stats: NetworkStats,
            miners: List<MinerInfo>,
        ) {
            dataStore.edit { prefs ->
                prefs[KEY_STATS] = json.encodeToString(stats)
                prefs[KEY_LEADERBOARD] = json.encodeToString(miners)
            }
        }

        /**
         * Bundled snapshot (Dec 2026). `wallets` has no [NetworkStats] field and is
         * parsed but ignored; missing numeric fields become zeros and `updatedAt`
         * stays null to mark the data as stale.
         */
        private fun loadFallback(): NetworkStats? =
            runCatching {
                val text =
                    appContext.assets
                        .open(FALLBACK_ASSET)
                        .bufferedReader()
                        .use { it.readText() }
                val dto = json.decodeFromString<FallbackStatsDto>(text)
                NetworkStats(
                    headBlock = dto.headBlock ?: 0L,
                    feeMultiplier = 0.0,
                    readyMiners = dto.readyMiners ?: 0,
                    minEscrowFlop = "0",
                    recommendedDailyGrantFlop = "0",
                    updatedAt = null,
                    gpusH100e = null,
                    gpuProviders = null,
                )
            }.getOrNull()

        companion object {
            private const val FALLBACK_ASSET = "stats_fallback.json"
            private val KEY_STATS = stringPreferencesKey("stats_cached")
            private val KEY_LEADERBOARD = stringPreferencesKey("stats_leaderboard")
            private val json = Json { ignoreUnknownKeys = true }
        }
    }

/** Shape of assets/stats_fallback.json. */
@Serializable
private data class FallbackStatsDto(
    val headBlock: Long? = null,
    val readyMiners: Int? = null,
    val wallets: Long? = null,
)
