package com.wtube.tv.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wtube.tv.R
import com.wtube.tv.WTubeApplication
import com.wtube.tv.config.AppConfig
import com.wtube.tv.config.EffectiveMode
import com.wtube.tv.databinding.ActivityMainBinding
import com.wtube.tv.engine.YouTubeTvSessionController
import com.wtube.tv.input.KeyDecision
import com.wtube.tv.input.RemoteKeyAction
import com.wtube.tv.input.RemoteKeyMapper
import kotlinx.coroutines.launch

/**
 * Main activity hosting GeckoView in adaptive dual mode:
 * - Android TV: locked landscape immersive Leanback mode loading youtube.com/tv.
 * - Mobile / Tablet: adaptive orientation with native touch scrolling on m.youtube.com,
 *   automatic fullscreen landscape on video expand, and discrete corner menu button.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var sessionController: YouTubeTvSessionController
    private lateinit var quickMenuController: QuickMenuController
    private lateinit var networkMonitor: NetworkMonitor

    private val remoteKeyMapper = RemoteKeyMapper()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideExitHintRunnable = Runnable {
        binding.exitHintPill.visibility = View.GONE
    }

    private val app: WTubeApplication
        get() = application as WTubeApplication

    private val mediaBridge = object : RemoteKeyMapper.MediaBridge {
        override fun onPlay(): Boolean = sessionController.handleMediaPlay()
        override fun onPause(): Boolean = sessionController.handleMediaPause()
        override fun onStop(): Boolean = sessionController.handleMediaStop()
        override fun onNext(): Boolean = sessionController.handleMediaNext()
        override fun onPrevious(): Boolean = sessionController.handleMediaPrevious()
        override fun onFastForward(): Boolean = sessionController.handleMediaFastForward()
        override fun onRewind(): Boolean = sessionController.handleMediaRewind()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupSessionController()
        configureKeepAwakeAndSurface()
        applyOrientationAndSystemBars()
        setupQuickMenu()
        setupErrorAndExitOverlays()
        setupNetworkMonitor()
        setupSystemBackInterceptor()
        observeStates()

        startEngineAndLoad()
    }

    override fun onResume() {
        super.onResume()
        applyOrientationAndSystemBars()
        networkMonitor.start()
        sessionController.onResume()
        if (!hasBlockingOverlay()) {
            binding.geckoView.requestFocus()
        }
    }

    override fun onPause() {
        networkMonitor.stop()
        sessionController.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsOnly()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideExitHintRunnable)
        networkMonitor.stop()
        sessionController.destroy()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = remoteKeyMapper.mapKeyEvent(
            event = event,
            isOverlayActive = hasBlockingOverlay(),
            isHtml5Fullscreen = sessionController.isInHtml5Fullscreen(),
            isOnHomeScreen = sessionController.isOnHomeScreen(),
            isInExternalWebFlow = sessionController.isInExternalWebFlow(),
            canNavigateBrowserBack = sessionController.canNavigateBrowserBack(),
            mediaBridge = mediaBridge
        )

        return when (action) {
            is RemoteKeyAction.ForwardToWeb -> {
                binding.geckoView.dispatchKeyEvent(action.keyEvent)
                true
            }
            RemoteKeyAction.ForwardEscapeToWeb -> {
                dispatchEscapePairToWeb()
                true
            }
            RemoteKeyAction.ExitHtml5Fullscreen -> {
                sessionController.exitHtml5Fullscreen()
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
                sessionController.navigateBrowserBack()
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

    private fun configureKeepAwakeAndSurface() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.geckoView.coverUntilFirstPaint(Color.parseColor("#09090B"))
        binding.geckoView.setAutofillEnabled(false)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val immersive = sessionController.effectiveMode.value == EffectiveMode.TV ||
                sessionController.isInHtml5Fullscreen()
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
        val mode = sessionController.effectiveMode.value
        val fullscreenVideo = sessionController.isInHtml5Fullscreen()
        requestedOrientation = when {
            mode == EffectiveMode.TV -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            fullscreenVideo -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        applySystemBarsOnly()
        ViewCompat.requestApplyInsets(binding.rootContainer)
    }

    private fun applySystemBarsOnly() {
        val mode = sessionController.effectiveMode.value
        val immersive = mode == EffectiveMode.TV || sessionController.isInHtml5Fullscreen()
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

    private fun setupSessionController() {
        val initialMode = app.appConfig.resolveEffectiveMode(isTelevisionDevice())
        sessionController = YouTubeTvSessionController(
            engineManager = app.geckoEngineManager,
            appConfig = app.appConfig,
            initialMode = initialMode,
            onExitRequestedByPage = {
                runOnUiThread { showExitConfirmation() }
            },
            onHtml5FullscreenChanged = {
                runOnUiThread { applyOrientationAndSystemBars() }
            }
        )
    }

    private fun setupQuickMenu() {
        quickMenuController = QuickMenuController(
            context = this,
            binding = binding,
            appConfig = app.appConfig,
            engineManager = app.geckoEngineManager,
            sessionController = sessionController,
            isTelevisionDevice = { isTelevisionDevice() },
            onModeChanged = {
                applyOrientationAndSystemBars()
                remoteKeyMapper.resetBackExitTimer()
            },
            onRequestExitApp = { finish() },
            onVisibilityChanged = { visible ->
                syncGeckoViewFocusability()
                if (!visible) {
                    when {
                        binding.errorOverlay.visibility == View.VISIBLE -> {
                            binding.btnRetry.post { binding.btnRetry.requestFocus() }
                        }
                        !hasBlockingOverlay() -> binding.geckoView.requestFocus()
                    }
                }
            }
        )
    }

    private fun setupErrorAndExitOverlays() {
        binding.btnRetry.setOnClickListener {
            if (networkMonitor.isCurrentlyOnline()) {
                sessionController.loadHomeUrl()
            } else {
                sessionController.showOfflineError(getString(R.string.error_default_message))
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

        binding.btnExitCancel.setOnClickListener {
            hideExitConfirmation()
        }

        binding.btnExitConfirm.setOnClickListener {
            finish()
        }
    }

    private fun setupNetworkMonitor() {
        networkMonitor = NetworkMonitor(this) { isOnline ->
            runOnUiThread {
                if (isOnline && sessionController.uiState.value is BrowserUiState.OfflineError) {
                    sessionController.loadHomeUrl()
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
                            isHtml5Fullscreen = sessionController.isInHtml5Fullscreen(),
                            isOnHomeScreen = sessionController.isOnHomeScreen(),
                            isInExternalWebFlow = sessionController.isInExternalWebFlow(),
                            canNavigateBrowserBack = sessionController.canNavigateBrowserBack()
                        )
                    ) {
                        KeyDecision.ExitHtml5Fullscreen -> sessionController.exitHtml5Fullscreen()
                        KeyDecision.BrowserBack -> sessionController.navigateBrowserBack()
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
                    sessionController.uiState.collect { state ->
                        renderUiState(state)
                    }
                }
                launch {
                    app.geckoEngineManager.webExtensionManager.status.collect { extStatus ->
                        renderExtensionLoadingStatus(extStatus)
                        if (quickMenuController.isVisible) {
                            quickMenuController.updateExtensionBadge(extStatus)
                        }
                    }
                }
            }
        }
    }

    private fun startEngineAndLoad() {
        app.geckoEngineManager.initialize {
            runOnUiThread {
                sessionController.attachToView(binding.geckoView)
                if (networkMonitor.isCurrentlyOnline()) {
                    sessionController.loadHomeUrl()
                } else {
                    sessionController.showOfflineError(
                        reason = getString(R.string.error_default_message),
                        failingUrl = AppConfig.targetUrlFor(sessionController.effectiveMode.value)
                    )
                }
            }
        }
    }

    private fun renderUiState(state: BrowserUiState) {
        when (state) {
            is BrowserUiState.Loading -> {
                binding.loadingOverlay.visibility = View.VISIBLE
                binding.errorOverlay.visibility = View.GONE
                binding.loadingProgressBar.progress = state.progressPercent
                if (!state.statusMessage.isNullOrBlank()) {
                    binding.loadingSubtitleText.text = state.statusMessage
                } else {
                    val subtitleRes = if (sessionController.effectiveMode.value == EffectiveMode.TV) {
                        R.string.loading_subtitle
                    } else {
                        R.string.loading_subtitle_mobile
                    }
                    binding.loadingSubtitleText.text = getString(subtitleRes)
                }
            }
            BrowserUiState.Ready -> {
                binding.loadingOverlay.visibility = View.GONE
                binding.errorOverlay.visibility = View.GONE
                if (!hasBlockingOverlay()) {
                    binding.geckoView.requestFocus()
                }
            }
            is BrowserUiState.OfflineError -> {
                binding.loadingOverlay.visibility = View.GONE
                binding.errorOverlay.visibility = View.VISIBLE
                binding.errorMessageText.text = state.reason
                binding.btnRetry.post { binding.btnRetry.requestFocus() }
            }
        }
        syncGeckoViewFocusability()
    }

    private fun renderExtensionLoadingStatus(status: ExtensionStatus) {
        when (status) {
            ExtensionStatus.Initializing -> {
                binding.loadingExtensionText.text = getString(R.string.loading_extension)
            }
            is ExtensionStatus.Active -> {
                binding.loadingExtensionText.text =
                    getString(R.string.quick_menu_ublock_active, status.version)
            }
            is ExtensionStatus.Error -> {
                binding.loadingExtensionText.text =
                    getString(R.string.quick_menu_ublock_error, status.message)
            }
        }
    }

    private fun showDoubleBackHint() {
        mainHandler.removeCallbacks(hideExitHintRunnable)
        binding.exitHintPill.visibility = View.VISIBLE
        mainHandler.postDelayed(hideExitHintRunnable, AppConfig.BACK_EXIT_WINDOW_MS)
    }

    private fun showExitConfirmation() {
        binding.exitConfirmOverlay.visibility = View.VISIBLE
        syncGeckoViewFocusability()
        binding.btnExitCancel.post { binding.btnExitCancel.requestFocus() }
    }

    private fun hideExitConfirmation() {
        binding.exitConfirmOverlay.visibility = View.GONE
        syncGeckoViewFocusability()
        if (!hasBlockingOverlay()) {
            binding.geckoView.requestFocus()
        }
    }

    private fun hasBlockingOverlay(): Boolean {
        return quickMenuController.isVisible ||
            binding.errorOverlay.visibility == View.VISIBLE ||
            binding.exitConfirmOverlay.visibility == View.VISIBLE
    }

    private fun syncGeckoViewFocusability() {
        val allowWebFocus = !hasBlockingOverlay()
        binding.geckoView.isFocusable = allowWebFocus
        binding.geckoView.isFocusableInTouchMode = allowWebFocus
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return isTvMode || hasLeanback
    }

    private fun dispatchEscapePairToWeb() {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0)
        binding.geckoView.dispatchKeyEvent(down)
        binding.geckoView.dispatchKeyEvent(up)
    }
}
