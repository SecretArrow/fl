package com.secretarrow.fl.feature.guide

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretarrow.fl.core.data.model.GuideContent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Loads the bundled airdrop guide (assets/guide.json). */
@HiltViewModel
class GuideViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : ViewModel() {
        data class UiState(
            val loading: Boolean = true,
            val guide: GuideContent? = null,
            val error: String? = null,
        )

        private val _uiState = MutableStateFlow(UiState())
        val uiState: StateFlow<UiState> = _uiState.asStateFlow()

        init {
            load()
        }

        fun retry() = load()

        private fun load() {
            viewModelScope.launch {
                _uiState.value = UiState(loading = true)
                val result =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            context.assets.open(GUIDE_ASSET).bufferedReader().use { reader ->
                                json.decodeFromString<GuideContent>(reader.readText())
                            }
                        }
                    }
                _uiState.value =
                    result.fold(
                        onSuccess = { UiState(loading = false, guide = it) },
                        onFailure = {
                            UiState(loading = false, error = "Could not load the guide: ${it.message ?: "unknown error"}")
                        },
                    )
            }
        }

        private companion object {
            const val GUIDE_ASSET = "guide.json"
            val json = Json { ignoreUnknownKeys = true }
        }
    }
