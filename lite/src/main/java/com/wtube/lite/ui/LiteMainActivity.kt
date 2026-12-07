package com.wtube.lite.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wtube.lite.R
import com.wtube.lite.WTubeLiteApplication
import com.wtube.lite.config.EffectiveMode
import com.wtube.lite.config.LiteConfig
import com.wtube.lite.config.UiTheme
import com.wtube.lite.databinding.ActivityLiteMainBinding
import com.wtube.lite.input.KeyDecision
import com.wtube.lite.input.RemoteKeyAction
import com.wtube.lite.input.RemoteKeyMapper
import com.wtube.lite.web.LiteWebViewController
import kotlinx.coroutines.launch

class LiteMainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiteMainBinding
    private lateinit var webController: LiteWebViewController
    private lateinit var quickMenuController: LiteQuickMenuController
    private lateinit var networkMonitor: NetworkMonitor

    private val remoteKeyMapper = RemoteKeyMapper()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideExitHintRunnable = Runnable {
        binding.exitHintPill.animate()
            .alpha(0f)
            .setDuration(150L)
            .withEndAction { binding.exitHintPill.visibility = View.GONE }
            .start()
    }
    private val hideOsdToastRunnable = Runnable {
        binding.osdToastPill.animate()
            .alpha(0f)
            .translationY(-10f)
            .setDuration(180L)
            .withEndAction { binding.osdToastPill.visibility = View.GONE }
            .start()
    }

    private val app: WTubeLiteApplication
        get() = application as WTubeLiteApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityLiteMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWebController()
        applyNativeTheme(app.liteConfig.uiTheme)
        configureWindowAndInsets()
        applyOrientationAndSystemBars()
        setupQuickMenu()
        setupErrorAndExitOverlays()
        setupNetworkMonitor()
        setupSystemBackInterceptor()
        observeStates()

        webController.attach(binding.webView)
        if (networkMonitor.isCurrentlyOnline()) {
            webController.loadHomeUrl()
        } else {
            webController.showOfflineError(
                reason = getString(R.string.error_default_message),
                failingUrl = LiteConfig.targetUrlFor(webController.effectiveMode.value)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        applyOrientationAndSystemBars()
        networkMonitor.start()
        webController.onResume()
        if (!hasBlockingOverlay()) {
            binding.webView.requestFocus()
        }
    }

    override fun onPause() {
        networkMonitor.stop()
        webController.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsOnly()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        networkMonitor.stop()
        webController.destroy()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = remoteKeyMapper.mapKeyEvent(
            event = event,
            isOverlayActive = hasBlockingOverlay(),
            isHtml5Fullscreen = webController.isInHtml5Fullscreen(),
            isOnHomeScreen = webController.isOnHomeScreen(),
            isInExternalWebFlow = webController.isInExternalWebFlow(),
            canNavigateBrowserBack = webController.canGoBack()
        )

        return when (action) {
            is RemoteKeyAction.ForwardToWeb -> {
                binding.webView.dispatchKeyEvent(action.keyEvent)
                true
            }
            RemoteKeyAction.ForwardEscapeToWeb -> {
                dispatchEscapePairToWeb()
                true
            }
            RemoteKeyAction.ExitHtml5Fullscreen -> {
                webController.exitHtml5Fullscreen()
                true
            }
            is RemoteKeyAction.ShowExitHint -> {
                if (action.sendEscapeToWeb) {
                    dispatchEscapePairToWeb()
                }
                showDoubleBackHint()
                true
            }
            RemoteKeyAction.BrowserBack -> {
                webController.goBack()
                true
            }
            RemoteKeyAction.ToggleQuickMenu -> {
                if (binding.exitConfirmOverlay.visibility == View.VISIBLE) {
                    hideExitConfirmation()
                } else {
                    quickMenuController.toggle()
                }
                true
            }
            RemoteKeyAction.CloseQuickMenu -> {
                when {
                    quickMenuController.isVisible -> quickMenuController.hide()
                    binding.exitConfirmOverlay.visibility == View.VISIBLE -> hideExitConfirmation()
                    binding.errorOverlay.visibility == View.VISIBLE -> showExitConfirmation()
                }
                true
            }
            RemoteKeyAction.ExitApp -> {
                finish()
                true
            }
            RemoteKeyAction.PassToNativeUi -> super.dispatchKeyEvent(event)
            RemoteKeyAction.Consumed -> true
        }
    }

    private fun setupWebController() {
        val initialMode = app.liteConfig.resolveEffectiveMode(isTelevisionDevice())
        webController = LiteWebViewController(
            context = this,
            liteConfig = app.liteConfig,
            filterRepository = app.filterRepository,
            initialMode = initialMode,
            onCustomFullscreenChanged = { customView, _ ->
                runOnUiThread {
                    binding.fullscreenContainer.removeAllViews()
                    if (customView != null) {
                        binding.fullscreenContainer.addView(customView)
                        binding.fullscreenContainer.visibility = View.VISIBLE
                    } else {
                        binding.fullscreenContainer.visibility = View.GONE
                    }
                    applyOrientationAndSystemBars()
                }
            }
        )
    }

    private fun applyNativeTheme(theme: UiTheme) {
        val bgColor = Color.parseColor(theme.bgHex)
        val accentColor = Color.parseColor(theme.accentHex)
        binding.rootContainer.setBackgroundColor(bgColor)
        binding.loadingOverlay.setBackgroundColor(bgColor)
        binding.errorOverlay.setBackgroundColor(bgColor)
        binding.loadingSpinner.indeterminateTintList = ColorStateList.valueOf(accentColor)
        window.navigationBarColor = bgColor
        window.statusBarColor = bgColor
    }

    private fun configureWindowAndInsets() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val immersive = webController.effectiveMode.value == EffectiveMode.TV ||
                webController.isInHtml5Fullscreen()
            if (immersive) {
                view.setPadding(0, 0, 0, 0)
            } else {
                val sysBars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                view.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            }
            insets
        }
    }

    private fun applyOrientationAndSystemBars() {
        val mode = webController.effectiveMode.value
        val fullscreenVideo = webController.isInHtml5Fullscreen()
        requestedOrientation = when {
            mode == EffectiveMode.TV -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            fullscreenVideo -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        applySystemBarsOnly()
        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    private fun applySystemBarsOnly() {
        val mode = webController.effectiveMode.value
        val immersive = mode == EffectiveMode.TV || webController.isInHtml5Fullscreen()
        val controller = WindowInsetsControllerCompat(window, binding.root)

        if (immersive) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    private fun setupQuickMenu() {
        quickMenuController = LiteQuickMenuController(
            context = this,
            binding = binding,
            liteConfig = app.liteConfig,
            filterRepository = app.filterRepository,
            webController = webController,
            isTelevisionDevice = { isTelevisionDevice() },
            onModeChanged = {
                applyOrientationAndSystemBars()
                remoteKeyMapper.resetBackExitTimer()
            },
            onThemeChanged = { theme ->
                applyNativeTheme(theme)
            },
            onShowOsdToast = { message ->
                showOsdToast(message)
            },
            onRequestExitApp = { finish() },
            onVisibilityChanged = { visible ->
                syncWebViewFocusability()
                if (!visible) {
                    when {
                        binding.errorOverlay.visibility == View.VISIBLE -> {
                            binding.btnRetry.post { binding.btnRetry.requestFocus() }
                        }
                        !hasBlockingOverlay() -> binding.webView.requestFocus()
                    }
                }
            }
        )
    }

    private fun setupErrorAndExitOverlays() {
        binding.btnRetry.setOnClickListener {
            if (networkMonitor.isCurrentlyOnline()) {
                webController.loadHomeUrl()
            } else {
                webController.showOfflineError(getString(R.string.error_default_message))
            }
        }

        binding.btnErrorQuickMenu.setOnClickListener {
            quickMenuController.show()
        }

        val showTouchShortcut = !isTelevisionDevice() &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        binding.btnTouchQuickMenu.visibility = if (showTouchShortcut) View.VISIBLE else View.GONE
        binding.btnTouchQuickMenu.setOnClickListener {
            quickMenuController.toggle()
        }

        binding.btnExitCancel.setOnClickListener { hideExitConfirmation() }
        binding.btnExitConfirm.setOnClickListener { finish() }
    }

    private fun setupNetworkMonitor() {
        networkMonitor = NetworkMonitor(this) { isOnline ->
            runOnUiThread {
                if (isOnline && webController.uiState.value is BrowserUiState.OfflineError) {
                    webController.loadHomeUrl()
                }
            }
        }
    }

    private fun setupSystemBackInterceptor() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (quickMenuController.isVisible) {
                        quickMenuController.hide()
                        return
                    }
                    if (binding.exitConfirmOverlay.visibility == View.VISIBLE) {
                        hideExitConfirmation()
                        return
                    }
                    if (binding.errorOverlay.visibility == View.VISIBLE) {
                        showExitConfirmation()
                        return
                    }

                    when (
                        val decision = remoteKeyMapper.resolveSystemBack(
                            isHtml5Fullscreen = webController.isInHtml5Fullscreen(),
                            isOnHomeScreen = webController.isOnHomeScreen(),
                            isInExternalWebFlow = webController.isInExternalWebFlow(),
                            canNavigateBrowserBack = webController.canGoBack()
                        )
                    ) {
                        KeyDecision.ExitHtml5Fullscreen -> webController.exitHtml5Fullscreen()
                        KeyDecision.BrowserBack -> webController.goBack()
                        KeyDecision.ForwardEscapeToWeb -> dispatchEscapePairToWeb()
                        is KeyDecision.ShowExitHint -> {
                            if (decision.sendEscapeToWeb) {
                                dispatchEscapePairToWeb()
                            }
                            showDoubleBackHint()
                        }
                        KeyDecision.ExitApp -> finish()
                        else -> Unit
                    }
                }
            }
        )
    }

    private fun observeStates() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    webController.uiState.collect { renderUiState(it) }
                }
                launch {
                    app.filterRepository.status.collect { status ->
                        if (quickMenuController.isVisible) {
                            quickMenuController.updateAdblockBadge(status)
                        }
                    }
                }
            }
        }
    }

    private fun renderUiState(state: BrowserUiState) {
        when (state) {
            BrowserUiState.Loading -> {
                binding.loadingOverlay.animate().cancel()
                binding.loadingOverlay.alpha = 1f
                binding.loadingOverlay.visibility = View.VISIBLE
                binding.errorOverlay.visibility = View.GONE
            }
            BrowserUiState.Ready -> {
                binding.errorOverlay.visibility = View.GONE
                if (binding.loadingOverlay.visibility == View.VISIBLE) {
                    binding.loadingOverlay.animate()
                        .alpha(0f)
                        .setDuration(220L)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction {
                            binding.loadingOverlay.visibility = View.GONE
                            binding.loadingOverlay.alpha = 1f
                        }
                        .start()
                }
                if (!hasBlockingOverlay()) {
                    binding.webView.requestFocus()
                }
            }
            is BrowserUiState.OfflineError -> {
                binding.loadingOverlay.animate().cancel()
                binding.loadingOverlay.visibility = View.GONE
                binding.errorOverlay.visibility = View.VISIBLE
                binding.errorMessageText.text = state.reason
                binding.btnRetry.post { binding.btnRetry.requestFocus() }
            }
        }
        syncWebViewFocusability()
    }

    private fun showDoubleBackHint() {
        mainHandler.removeCallbacks(hideExitHintRunnable)
        binding.exitHintPill.animate().cancel()
        binding.exitHintPill.alpha = 0f
        binding.exitHintPill.visibility = View.VISIBLE
        binding.exitHintPill.animate()
            .alpha(1f)
            .setDuration(150L)
            .start()
        mainHandler.postDelayed(hideExitHintRunnable, LiteConfig.BACK_EXIT_WINDOW_MS)
    }

    private fun showOsdToast(message: String) {
        mainHandler.removeCallbacks(hideOsdToastRunnable)
        binding.osdToastPill.animate().cancel()
        binding.osdToastPill.text = message
        binding.osdToastPill.alpha = 0f
        binding.osdToastPill.translationY = -12f
        binding.osdToastPill.visibility = View.VISIBLE
        binding.osdToastPill.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        mainHandler.postDelayed(hideOsdToastRunnable, OSD_TOAST_DURATION_MS)
    }

    private fun showExitConfirmation() {
        binding.exitConfirmOverlay.visibility = View.VISIBLE
        syncWebViewFocusability()
        binding.btnExitCancel.post { binding.btnExitCancel.requestFocus() }
    }

    private fun hideExitConfirmation() {
        binding.exitConfirmOverlay.visibility = View.GONE
        syncWebViewFocusability()
        if (!hasBlockingOverlay()) {
            binding.webView.requestFocus()
        }
    }

    private fun hasBlockingOverlay(): Boolean {
        return quickMenuController.isVisible ||
            binding.errorOverlay.visibility == View.VISIBLE ||
            binding.exitConfirmOverlay.visibility == View.VISIBLE
    }

    private fun syncWebViewFocusability() {
        val allow = !hasBlockingOverlay()
        binding.webView.isFocusable = allow
        binding.webView.isFocusableInTouchMode = allow
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return isTvMode || hasLeanback
    }

    private fun dispatchEscapePairToWeb() {
        val now = SystemClock.uptimeMillis()
        binding.webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0))
        binding.webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
    }

    companion object {
        private const val OSD_TOAST_DURATION_MS = 1800L
    }
}
