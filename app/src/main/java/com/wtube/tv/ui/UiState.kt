package com.wtube.tv.ui

import com.wtube.tv.config.UserAgentProfile

/**
 * Runtime status of the bundled uBlock Origin WebExtension.
 */
sealed class ExtensionStatus {
    data object Initializing : ExtensionStatus()

    data class Active(
        val id: String,
        val version: String,
        val isBuiltIn: Boolean
    ) : ExtensionStatus()

    data class Error(val message: String) : ExtensionStatus()
}

/**
 * Top-level UI state for the Android TV container.
 */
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

/**
 * State rendered in the discrete D-Pad Quick Menu overlay.
 */
data class QuickMenuState(
    val isVisible: Boolean = false,
    val extensionStatus: ExtensionStatus = ExtensionStatus.Initializing,
    val activeUserAgentProfile: UserAgentProfile = UserAgentProfile.TIZEN_SMART_TV,
    val currentUrl: String = "",
    val feedbackMessage: String? = null,
    val isBusy: Boolean = false
)
