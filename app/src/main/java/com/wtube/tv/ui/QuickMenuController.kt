package com.wtube.tv.ui

import android.content.Context
import android.view.View
import androidx.core.content.ContextCompat
import com.wtube.tv.R
import com.wtube.tv.config.AppConfig
import com.wtube.tv.databinding.ActivityMainBinding
import com.wtube.tv.engine.GeckoEngineManager
import com.wtube.tv.engine.YouTubeTvSessionController

/**
 * Controls the discrete D-Pad-navigable Quick Menu overlay (reload, uBlock Origin status,
 * Smart TV User-Agent profile toggle, cache clearing, sign out, and exit).
 */
class QuickMenuController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val appConfig: AppConfig,
    private val engineManager: GeckoEngineManager,
    private val sessionController: YouTubeTvSessionController,
    private val onRequestExitApp: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit
) {
    val isVisible: Boolean
        get() = binding.quickMenuOverlay.visibility == View.VISIBLE

    init {
        bindListeners()
        refreshUserAgentButtonLabel()
    }

    fun show() {
        binding.quickMenuFeedback.visibility = View.GONE
        binding.quickMenuOverlay.visibility = View.VISIBLE
        refreshUserAgentButtonLabel()
        refreshExtensionBadge()
        onVisibilityChanged(true)
        binding.btnQuickReload.post {
            binding.btnQuickReload.requestFocusFromTouch()
            binding.btnQuickReload.requestFocus()
        }
    }

    fun hide() {
        if (!isVisible) return
        binding.quickMenuOverlay.visibility = View.GONE
        onVisibilityChanged(false)
    }

    fun toggle() {
        if (isVisible) hide() else show()
    }

    fun updateExtensionBadge(status: ExtensionStatus) {
        val badge = binding.quickMenuUblockBadge
        when (status) {
            is ExtensionStatus.Initializing -> {
                badge.text = context.getString(R.string.quick_menu_ublock_checking)
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_warn))
            }
            is ExtensionStatus.Active -> {
                badge.text = context.getString(R.string.quick_menu_ublock_active, status.version)
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_ok))
            }
            is ExtensionStatus.Error -> {
                badge.text = context.getString(R.string.quick_menu_ublock_error, status.message)
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_error))
            }
        }
    }

    private fun refreshExtensionBadge() {
        updateExtensionBadge(engineManager.webExtensionManager.status.value)
        engineManager.webExtensionManager.refreshStatus { liveStatus ->
            binding.quickMenuUblockBadge.post {
                updateExtensionBadge(liveStatus)
            }
        }
    }

    private fun refreshUserAgentButtonLabel() {
        val profile = appConfig.activeUserAgentProfile
        binding.btnQuickSwitchUa.text = context.getString(R.string.action_switch_ua, profile.displayName)
    }

    private fun showFeedback(message: String) {
        binding.quickMenuFeedback.text = message
        binding.quickMenuFeedback.visibility = View.VISIBLE
    }

    private fun bindListeners() {
        binding.btnQuickReload.setOnClickListener {
            hide()
            sessionController.reload(bypassCache = true)
        }

        binding.btnQuickCheckUblock.setOnClickListener {
            updateExtensionBadge(ExtensionStatus.Initializing)
            engineManager.webExtensionManager.refreshStatus { status ->
                binding.quickMenuUblockBadge.post {
                    updateExtensionBadge(status)
                    when (status) {
                        is ExtensionStatus.Active -> {
                            showFeedback("Protección activa: ${status.id} v${status.version}")
                        }
                        is ExtensionStatus.Error -> {
                            // Attempt automatic recovery if extension was unloaded
                            engineManager.webExtensionManager.ensureUBlockOrigin { recovered ->
                                binding.quickMenuUblockBadge.post {
                                    updateExtensionBadge(recovered)
                                }
                            }
                            showFeedback("Intentando reactivar uBlock Origin…")
                        }
                        ExtensionStatus.Initializing -> Unit
                    }
                }
            }
        }

        binding.btnQuickSwitchUa.setOnClickListener {
            val next = appConfig.nextUserAgentProfile()
            refreshUserAgentButtonLabel()
            showFeedback(context.getString(R.string.feedback_ua_switched, next.displayName))
            sessionController.applyUserAgentProfile(next)
            hide()
        }

        binding.btnQuickClearCache.setOnClickListener {
            engineManager.clearCaches().accept(
                {
                    binding.quickMenuFeedback.post {
                        showFeedback(context.getString(R.string.feedback_cache_cleared))
                    }
                },
                { err ->
                    binding.quickMenuFeedback.post {
                        showFeedback("Error al limpiar caché: ${err?.message ?: "desconocido"}")
                    }
                }
            )
        }

        binding.btnQuickSignOut.setOnClickListener {
            engineManager.clearSessionAndSignOut().accept(
                {
                    binding.quickMenuFeedback.post {
                        showFeedback(context.getString(R.string.feedback_signed_out))
                        hide()
                        sessionController.loadYouTubeTv()
                    }
                },
                { err ->
                    binding.quickMenuFeedback.post {
                        showFeedback("Error al cerrar sesión: ${err?.message ?: "desconocido"}")
                    }
                }
            )
        }

        binding.btnQuickExitApp.setOnClickListener {
            hide()
            onRequestExitApp()
        }

        binding.btnQuickCloseMenu.setOnClickListener {
            hide()
        }
    }
}
