package com.wtube.lite.ui

import android.content.Context
import android.view.View
import androidx.core.content.ContextCompat
import com.wtube.lite.R
import com.wtube.lite.adblock.AdblockStatus
import com.wtube.lite.adblock.FilterListRepository
import com.wtube.lite.config.EffectiveMode
import com.wtube.lite.config.ExperienceMode
import com.wtube.lite.config.LiteConfig
import com.wtube.lite.databinding.ActivityLiteMainBinding
import com.wtube.lite.web.LiteWebViewController

class LiteQuickMenuController(
    private val context: Context,
    private val binding: ActivityLiteMainBinding,
    private val liteConfig: LiteConfig,
    private val filterRepository: FilterListRepository,
    private val webController: LiteWebViewController,
    private val isTelevisionDevice: () -> Boolean,
    private val onModeChanged: (EffectiveMode) -> Unit,
    private val onRequestExitApp: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit
) {
    val isVisible: Boolean
        get() = binding.quickMenuOverlay.visibility == View.VISIBLE

    init {
        bindListeners()
        refreshModeAndUserAgentControls()
    }

    fun show() {
        binding.quickMenuFeedback.visibility = View.GONE
        binding.quickMenuOverlay.visibility = View.VISIBLE
        refreshModeAndUserAgentControls()
        updateAdblockBadge(filterRepository.status.value)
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

    fun updateAdblockBadge(status: AdblockStatus) {
        val badge = binding.quickMenuAdblockBadge
        val wvVer = webController.getWebViewVersionLabel()
        when (status) {
            AdblockStatus.Loading -> {
                badge.text = context.getString(R.string.quick_menu_adblock_loading)
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_warn))
            }
            is AdblockStatus.Active -> {
                badge.text = context.getString(
                    R.string.quick_menu_adblock_active,
                    status.ruleCount,
                    wvVer
                )
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_ok))
            }
            is AdblockStatus.Error -> {
                badge.text = context.getString(R.string.quick_menu_adblock_error, status.message)
                badge.setTextColor(ContextCompat.getColor(context, R.color.tv_status_error))
            }
        }
    }

    private fun refreshModeAndUserAgentControls() {
        val pref = liteConfig.experienceMode
        val effective = webController.effectiveMode.value
        val modeDisplay = when (pref) {
            ExperienceMode.AUTO -> {
                val resolvedName = if (effective == EffectiveMode.TV) "TV" else "Móvil"
                "${pref.label} ($resolvedName)"
            }
            else -> pref.label
        }
        binding.btnQuickSwitchMode.text = context.getString(R.string.action_switch_mode, modeDisplay)

        val isTvMode = effective == EffectiveMode.TV
        binding.btnQuickSwitchUa.visibility = if (isTvMode) View.VISIBLE else View.GONE
        val profile = liteConfig.activeUserAgentProfile
        binding.btnQuickSwitchUa.text = context.getString(R.string.action_switch_ua, profile.displayName)
    }

    private fun showFeedback(message: String) {
        binding.quickMenuFeedback.text = message
        binding.quickMenuFeedback.visibility = View.VISIBLE
    }

    private fun bindListeners() {
        binding.btnQuickReload.setOnClickListener {
            hide()
            webController.reload(bypassCache = true)
        }

        binding.btnQuickUpdateFilters.setOnClickListener {
            filterRepository.refreshRemoteFiltersIfStale(force = true)
            showFeedback(context.getString(R.string.feedback_updating_filters))
        }

        binding.btnQuickSwitchMode.setOnClickListener {
            val nextPref = liteConfig.nextExperienceMode()
            val newEffective = liteConfig.resolveEffectiveMode(isTelevisionDevice())
            webController.switchEffectiveMode(newEffective)
            onModeChanged(newEffective)
            refreshModeAndUserAgentControls()
            showFeedback(context.getString(R.string.feedback_mode_switched, nextPref.label))
            hide()
        }

        binding.btnQuickSwitchUa.setOnClickListener {
            val next = liteConfig.nextUserAgentProfile()
            refreshModeAndUserAgentControls()
            webController.applyUserAgentProfile(next)
            hide()
        }

        binding.btnQuickClearCache.setOnClickListener {
            webController.clearCachesOnly()
            showFeedback(context.getString(R.string.feedback_cache_cleared))
        }

        binding.btnQuickSignOut.setOnClickListener {
            webController.clearSessionAndSignOut()
            showFeedback(context.getString(R.string.feedback_signed_out))
            hide()
            webController.loadHomeUrl()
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
