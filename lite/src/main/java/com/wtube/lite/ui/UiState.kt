package com.wtube.lite.ui

sealed class BrowserUiState {
    data object Loading : BrowserUiState()

    data object Ready : BrowserUiState()

    data class OfflineError(
        val reason: String,
        val failingUrl: String? = null
    ) : BrowserUiState()
}
