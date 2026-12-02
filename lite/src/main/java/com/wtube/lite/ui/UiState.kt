package com.wtube.lite.ui

sealed class BrowserUiState {
    data class Loading(
        val progressPercent: Int = 10,
        val statusMessage: String? = null
    ) : BrowserUiState()

    data object Ready : BrowserUiState()

    data class OfflineError(
        val reason: String,
        val failingUrl: String? = null
    ) : BrowserUiState()
}
