package com.wtube.lite.ui

import android.content.Context
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.wtube.lite.R
import com.wtube.lite.adblock.AdblockStatus
import com.wtube.lite.adblock.FilterListRepository
import com.wtube.lite.config.EffectiveMode
import com.wtube.lite.config.ExperienceMode
import com.wtube.lite.config.LiteConfig
import com.wtube.lite.config.UiTheme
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
    private val onThemeChanged: (UiTheme) -> Unit,
    private val onShowOsdToast: (String) -> Unit,
    private val onBackgroundPlaybackChanged: (Boolean) -> Unit = {},
    private val onSessionCleared: () -> Unit = {},
    private val installedVersion: String,
    private val onCheckUpdate: () -> Unit,
    private val onRequestExitApp: () -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit
) {
    val isVisible: Boolean
        get() = binding.quickMenuOverlay.visibility == View.VISIBLE && !isAnimatingOut

    private var isAnimatingOut = false

    init {
        bindListeners()
        refreshAllControls()
    }

    fun show() {
        isAnimatingOut = false
        binding.quickMenuOverlay.animate().cancel()
        binding.quickMenuPanel.animate().cancel()

        binding.quickMenuFeedback.visibility = View.GONE
        refreshAllControls()
        updateAdblockBadge(filterRepository.status.value)

        binding.quickMenuOverlay.alpha = 0f
        binding.quickMenuPanel.alpha = 0f
        binding.quickMenuPanel.translationY = 18f
        binding.quickMenuOverlay.visibility = View.VISIBLE

        binding.quickMenuOverlay.animate()
            .alpha(1f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        binding.quickMenuPanel.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        onVisibilityChanged(true)
        binding.btnQuickTheme.post {
            binding.btnQuickTheme.requestFocusFromTouch()
            binding.btnQuickTheme.requestFocus()
        }
    }

    fun hide() {
        if (binding.quickMenuOverlay.visibility != View.VISIBLE || isAnimatingOut) return
        isAnimatingOut = true
        binding.quickMenuOverlay.animate().cancel()
        binding.quickMenuPanel.animate().cancel()

        binding.quickMenuPanel.animate()
            .alpha(0f)
            .translationY(12f)
            .setDuration(130L)
            .start()

        binding.quickMenuOverlay.animate()
            .alpha(0f)
            .setDuration(140L)
            .withEndAction {
                isAnimatingOut = false
                binding.quickMenuOverlay.visibility = View.GONE
                onVisibilityChanged(false)
            }
            .start()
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

    private fun refreshAllControls() {
        binding.btnQuickTheme.text = context.getString(
            R.string.action_theme,
            liteConfig.uiTheme.displayName
        )

        val shortsState = context.getString(
            if (liteConfig.hideShorts) R.string.state_on else R.string.state_off
        )
        binding.btnQuickHideShorts.text = context.getString(R.string.action_toggle_shorts, shortsState)

        val videoOnlyState = context.getString(
            if (liteConfig.videoOnly) R.string.state_on else R.string.state_off
        )
        binding.btnQuickVideoOnly.text = context.getString(R.string.action_toggle_video_only, videoOnlyState)

        val cleanState = context.getString(
            if (liteConfig.cleanInterface) R.string.state_on else R.string.state_off
        )
        binding.btnQuickCleanUi.text = context.getString(R.string.action_toggle_clean_ui, cleanState)

        binding.btnQuickSpeed.text = context.getString(
            R.string.action_playback_speed,
            LiteConfig.formatSpeedLabel(liteConfig.playbackSpeed)
        )

        val bgState = context.getString(
            if (liteConfig.isBackgroundPlaybackEnabled(isTelevisionDevice())) {
                R.string.state_on
            } else {
                R.string.state_off
            }
        )
        binding.btnQuickBackgroundPlay.text = context.getString(R.string.action_background_play, bgState)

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

        binding.btnQuickCheckUpdate.text = context.getString(R.string.action_check_update, installedVersion)

        val isTvMode = effective == EffectiveMode.TV
        binding.btnQuickVideoOnly.visibility = if (isTvMode) View.GONE else View.VISIBLE
        binding.btnQuickSwitchUa.visibility = if (isTvMode) View.VISIBLE else View.GONE
        val profile = liteConfig.activeUserAgentProfile
        binding.btnQuickSwitchUa.text = context.getString(R.string.action_switch_ua, profile.displayName)
    }

    private fun showFeedback(message: String) {
        binding.quickMenuFeedback.text = message
        binding.quickMenuFeedback.visibility = View.VISIBLE
    }

    private fun bindListeners() {
        binding.btnQuickTheme.setOnClickListener {
            val next = liteConfig.nextUiTheme()
            refreshAllControls()
            webController.applyUiAppearanceLive()
            onThemeChanged(next)
            onShowOsdToast(context.getString(R.string.osd_theme_changed, next.displayName))
        }

        binding.btnQuickHideShorts.setOnClickListener {
            val enabled = liteConfig.toggleHideShorts()
            refreshAllControls()
            webController.applyUiAppearanceLive()
            val label = context.getString(if (enabled) R.string.state_on else R.string.state_off)
            onShowOsdToast(context.getString(R.string.osd_shorts_changed, label))
        }

        binding.btnQuickVideoOnly.setOnClickListener {
            val enabled = liteConfig.toggleVideoOnly()
            refreshAllControls()
            webController.applyUiAppearanceLive()
            val label = context.getString(if (enabled) R.string.state_on else R.string.state_off)
            onShowOsdToast(context.getString(R.string.osd_video_only_changed, label))
        }

        binding.btnQuickCleanUi.setOnClickListener {
            val enabled = liteConfig.toggleCleanInterface()
            refreshAllControls()
            webController.applyUiAppearanceLive()
            val label = context.getString(if (enabled) R.string.state_on else R.string.state_off)
            onShowOsdToast(context.getString(R.string.osd_clean_ui_changed, label))
        }

        binding.btnQuickSpeed.setOnClickListener {
            val nextSpeed = liteConfig.nextPlaybackSpeed()
            refreshAllControls()
            webController.applyUiAppearanceLive()
            onShowOsdToast(
                context.getString(
                    R.string.osd_speed_changed,
                    LiteConfig.formatSpeedLabel(nextSpeed)
                )
            )
        }

        binding.btnQuickBackgroundPlay.setOnClickListener {
            val enabled = liteConfig.toggleBackgroundPlayback(isTelevisionDevice())
            refreshAllControls()
            webController.applyUiAppearanceLive()
            onBackgroundPlaybackChanged(enabled)
            val label = context.getString(if (enabled) R.string.state_on else R.string.state_off)
            onShowOsdToast(context.getString(R.string.osd_background_play_changed, label))
        }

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
            refreshAllControls()
            onShowOsdToast(context.getString(R.string.feedback_mode_switched, nextPref.label))
            hide()
        }

        binding.btnQuickSwitchUa.setOnClickListener {
            val next = liteConfig.nextUserAgentProfile()
            refreshAllControls()
            webController.applyUserAgentProfile(next)
            hide()
        }

        binding.btnQuickClearCache.setOnClickListener {
            webController.clearCachesOnly()
            showFeedback(context.getString(R.string.feedback_cache_cleared))
        }

        binding.btnQuickSignOut.setOnClickListener {
            onSessionCleared()
            webController.clearSessionAndSignOut()
            showFeedback(context.getString(R.string.feedback_signed_out))
            hide()
            webController.loadHomeUrl()
        }

        binding.btnQuickCheckUpdate.setOnClickListener {
            hide()
            onCheckUpdate()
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
