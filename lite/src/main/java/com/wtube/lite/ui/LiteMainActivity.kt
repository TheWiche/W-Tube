package com.wtube.lite.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import com.wtube.lite.media.BackgroundPlaybackService
import com.wtube.lite.media.MediaCommand
import com.wtube.lite.media.MediaPlaybackBus
import com.wtube.lite.media.MediaPlaybackSnapshot
import com.wtube.lite.nativeplayer.NativePlayerHook
import com.wtube.lite.web.LiteWebViewController
import com.wtube.lite.web.WTubeWebView
import kotlin.math.abs
import kotlinx.coroutines.launch

class LiteMainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiteMainBinding
    private lateinit var webController: LiteWebViewController
    private lateinit var quickMenuController: LiteQuickMenuController
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var updateController: UpdateController

    private var primaryWebView: WTubeWebView? = null
    private var miniWebView: WTubeWebView? = null
    private var lastMobileBrowseUrl: String = LiteConfig.YOUTUBE_MOBILE_URL
    private var latestMediaSnapshot: MediaPlaybackSnapshot? = null
    private var backgroundServiceStarted: Boolean = false
    private var isActivityForeground: Boolean = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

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

        primaryWebView = binding.webView
        setupWebController()
        applyNativeTheme(app.liteConfig.uiTheme)
        configureWindowAndInsets()
        applyOrientationAndSystemBars()
        updateController = UpdateController(this)
        setupQuickMenu()
        setupErrorAndExitOverlays()
        setupMiniPlayerControls()
        setupNetworkMonitor()
        setupSystemBackInterceptor()
        setupMediaPlaybackBus()
        observeStates()

        primaryWebView?.let { wv ->
            webController.attach(wv)
            attachSwipeToMinimize(wv)
        }
        if (networkMonitor.isCurrentlyOnline()) {
            webController.loadHomeUrl()
        } else {
            webController.showOfflineError(
                reason = getString(R.string.error_default_message),
                failingUrl = LiteConfig.targetUrlFor(webController.effectiveMode.value)
            )
        }
        updateController.checkOnLaunch()
    }

    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        applyOrientationAndSystemBars()
        updateController.onResume()
        networkMonitor.start()
        webController.onResume()
        miniWebView?.onResume()
        miniWebView?.resumeTimers()
        miniWebView?.evaluateJavascript(
            "if (window.__wtubeOnBackground) { window.__wtubeOnBackground(false); }",
            null
        )
        if (!hasBlockingOverlay()) {
            primaryWebView?.requestFocus()
        }
    }

    override fun onPause() {
        isActivityForeground = false
        networkMonitor.stop()
        val keepPlayingBg = app.liteConfig.isBackgroundPlaybackEnabled(isTelevisionDevice()) &&
            (latestMediaSnapshot?.isPlaying == true || backgroundServiceStarted)
        val activeMediaWv = miniWebView ?: primaryWebView
        primaryWebView?.setBackgroundPlaybackGuard(keepPlayingBg && activeMediaWv === primaryWebView)
        miniWebView?.setBackgroundPlaybackGuard(keepPlayingBg && activeMediaWv === miniWebView)
        webController.onPause(allowBackgroundPlayback = keepPlayingBg)
        if (keepPlayingBg) {
            miniWebView?.evaluateJavascript(
                "if (window.__wtubeOnBackground) { window.__wtubeOnBackground(true); }",
                null
            )
        } else {
            miniWebView?.onPause()
        }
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
        MediaPlaybackBus.commandHandler = null
        if (isFinishing) {
            backgroundServiceStarted = false
            BackgroundPlaybackService.stop(this)
        }
        closeMiniPlayer()
        updateController.destroy()
        webController.destroy()
        primaryWebView = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = remoteKeyMapper.mapKeyEvent(
            event = event,
            isOverlayActive = hasBlockingOverlay(),
            isHtml5Fullscreen = webController.isInHtml5Fullscreen(),
            isOnHomeScreen = webController.isOnHomeScreen(),
            isInExternalWebFlow = webController.isInExternalWebFlow(),
            canNavigateBrowserBack = webController.canGoBack(),
            isMobileWatchPage = webController.isMobileWatchPage()
        )

        return when (action) {
            is RemoteKeyAction.ForwardToWeb -> {
                primaryWebView?.dispatchKeyEvent(action.keyEvent)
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
            RemoteKeyAction.MinimizeWatchToMiniplayer -> {
                minimizeWatchToFloatingPlayer()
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
            isTelevisionDevice = { isTelevisionDevice() },
            onCustomFullscreenChanged = { customView, _ ->
                runOnUiThread {
                    binding.fullscreenContainer.removeAllViews()
                    if (customView != null) {
                        binding.fullscreenContainer.addView(customView)
                        binding.fullscreenContainer.visibility = View.VISIBLE
                        binding.miniPlayerContainer.visibility = View.GONE
                    } else {
                        binding.fullscreenContainer.visibility = View.GONE
                        if (miniWebView != null) {
                            binding.miniPlayerContainer.visibility = View.VISIBLE
                        }
                    }
                    applyOrientationAndSystemBars()
                }
            },
            onWatchNavigationStarted = { url ->
                runOnUiThread {
                    if (miniWebView != null) {
                        closeMiniPlayer()
                    }
                    NativePlayerHook.onWatchUrl(this, primaryWebView, url)
                }
            },
            onBrowsePageVisited = { url ->
                if (!LiteConfig.isMobileWatchUrl(url, EffectiveMode.MOBILE)) {
                    lastMobileBrowseUrl = url
                }
                NativePlayerHook.onBrowsePage()
            },
            onMediaStateChanged = { snapshot ->
                handleMediaStateUpdate(snapshot)
            }
        )
    }

    private fun setupMediaPlaybackBus() {
        MediaPlaybackBus.commandHandler = { command ->
            val targetWv = miniWebView ?: primaryWebView
            when (command) {
                MediaCommand.Stop -> {
                    backgroundServiceStarted = false
                    latestMediaSnapshot = latestMediaSnapshot?.copy(isPlaying = false)
                    webController.dispatchMediaCommand(targetWv, MediaCommand.Stop)
                    targetWv?.setBackgroundPlaybackGuard(false)
                    if (!isActivityForeground) {
                        targetWv?.onPause()
                    }
                    BackgroundPlaybackService.stop(this)
                }
                else -> webController.dispatchMediaCommand(targetWv, command)
            }
        }
    }

    private fun handleMediaStateUpdate(snapshot: MediaPlaybackSnapshot) {
        if (miniWebView != null && !snapshot.isPlaying && latestMediaSnapshot?.isPlaying == true &&
            !webController.isMobileWatchPage() && snapshot.title.isBlank()
        ) {
            return
        }
        latestMediaSnapshot = snapshot
        val enabled = app.liteConfig.isBackgroundPlaybackEnabled(isTelevisionDevice())
        val activeMediaWv = miniWebView ?: primaryWebView
        if (!enabled) {
            primaryWebView?.setBackgroundPlaybackGuard(false)
            miniWebView?.setBackgroundPlaybackGuard(false)
            if (backgroundServiceStarted) {
                backgroundServiceStarted = false
                BackgroundPlaybackService.stop(this)
            }
            return
        }
        if (snapshot.isPlaying || backgroundServiceStarted) {
            if (snapshot.isPlaying) {
                maybeRequestNotificationPermission(initialPrompt = true)
            }
            backgroundServiceStarted = true
            primaryWebView?.setBackgroundPlaybackGuard(activeMediaWv === primaryWebView)
            miniWebView?.setBackgroundPlaybackGuard(activeMediaWv === miniWebView)
            BackgroundPlaybackService.syncWithState(this, true, snapshot)
        }
    }

    private fun maybeRequestNotificationPermission(initialPrompt: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (isTelevisionDevice()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (initialPrompt) {
            if (!app.liteConfig.isBackgroundPlaybackEnabled(false) ||
                app.liteConfig.hasAskedNotificationPermission
            ) {
                return
            }
            app.liteConfig.hasAskedNotificationPermission = true
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun minimizeWatchToFloatingPlayer() {
        if (webController.effectiveMode.value != EffectiveMode.MOBILE) return
        if (webController.isInHtml5Fullscreen()) {
            webController.exitHtml5Fullscreen()
            return
        }
        val activeWatchWv = primaryWebView ?: return
        if (!webController.isMobileWatchPage()) return

        closeMiniPlayer()

        activeWatchWv.setOnTouchListener(null)
        (activeWatchWv.parent as? ViewGroup)?.removeView(activeWatchWv)
        webController.detachClientCallbacks(activeWatchWv)
        activeWatchWv.evaluateJavascript(
            "if (window.__wtubeSetMiniMode) { window.__wtubeSetMiniMode(true); }",
            null
        )

        miniWebView = activeWatchWv
        binding.miniWebViewHost.removeAllViews()
        binding.miniWebViewHost.addView(
            activeWatchWv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        binding.miniPlayerContainer.translationX = 0f
        binding.miniPlayerContainer.translationY = 0f
        binding.miniPlayerContainer.alpha = 0f
        binding.miniPlayerContainer.scaleX = 0.92f
        binding.miniPlayerContainer.scaleY = 0.92f
        binding.miniPlayerContainer.visibility = View.VISIBLE
        binding.miniPlayerContainer.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        val browseWv = WTubeWebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        binding.webViewContainer.removeAllViews()
        binding.webViewContainer.addView(browseWv)
        primaryWebView = browseWv
        attachSwipeToMinimize(browseWv)

        val targetBrowse = lastMobileBrowseUrl.ifBlank { LiteConfig.YOUTUBE_MOBILE_URL }
        webController.swapPrimaryToBrowseWebView(browseWv, targetBrowse)
        syncWebViewFocusability()
    }

    private fun maximizeMiniPlayer() {
        val watchWv = miniWebView ?: return
        val oldBrowseWv = primaryWebView

        binding.miniPlayerContainer.animate().cancel()
        binding.miniPlayerContainer.visibility = View.GONE
        binding.miniWebViewHost.removeAllViews()
        miniWebView = null

        (watchWv.parent as? ViewGroup)?.removeView(watchWv)
        binding.webViewContainer.removeAllViews()
        binding.webViewContainer.addView(
            watchWv,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        primaryWebView = watchWv
        webController.attach(watchWv)
        webController.adoptExistingAsPrimary(watchWv)
        attachSwipeToMinimize(watchWv)

        if (oldBrowseWv != null && oldBrowseWv !== watchWv) {
            oldBrowseWv.stopLoading()
            oldBrowseWv.destroy()
        }
        syncWebViewFocusability()
    }

    private fun closeMiniPlayer() {
        val wv = miniWebView ?: run {
            binding.miniPlayerContainer.visibility = View.GONE
            return
        }
        miniWebView = null
        wv.setBackgroundPlaybackGuard(false)
        binding.miniPlayerContainer.animate().cancel()
        binding.miniPlayerContainer.visibility = View.GONE
        binding.miniWebViewHost.removeAllViews()
        wv.removeJavascriptInterface("__wtubeBridge")
        wv.stopLoading()
        wv.destroy()
        if (!webController.isMobileWatchPage() && backgroundServiceStarted) {
            backgroundServiceStarted = false
            latestMediaSnapshot = latestMediaSnapshot?.copy(isPlaying = false)
            BackgroundPlaybackService.stop(this)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSwipeToMinimize(wv: WebView) {
        val density = resources.displayMetrics.density
        val topHeaderPx = 44f * density
        val minSwipeDownPx = 44f * density
        var trackingPlayerSwipe = false
        var startX = 0f
        var startY = 0f

        wv.setOnTouchListener { view, event ->
            if (webController.effectiveMode.value != EffectiveMode.MOBILE ||
                webController.isInHtml5Fullscreen() ||
                !webController.isMobileWatchPage()
            ) {
                trackingPlayerSwipe = false
                return@setOnTouchListener false
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val playerBottomPx = topHeaderPx + view.width * (9f / 16f) + 32f * density
                    trackingPlayerSwipe = wv.scrollY <= 4 &&
                        event.y >= topHeaderPx &&
                        event.y <= playerBottomPx
                    startX = event.x
                    startY = event.y
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!trackingPlayerSwipe) return@setOnTouchListener false
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (dy > minSwipeDownPx && dy > abs(dx) * 1.6f && wv.scrollY <= 4) {
                        trackingPlayerSwipe = false
                        minimizeWatchToFloatingPlayer()
                        return@setOnTouchListener true
                    }
                    false
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    trackingPlayerSwipe = false
                    false
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMiniPlayerControls() {
        val density = resources.displayMetrics.density
        val tapSlopPx = 10f * density
        val dismissThresholdPx = 96f * density
        var downRawX = 0f
        var downRawY = 0f
        var startTransX = 0f
        var startTransY = 0f
        var moved = false

        binding.miniPlayerTouchOverlay.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startTransX = binding.miniPlayerContainer.translationX
                    startTransY = binding.miniPlayerContainer.translationY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > tapSlopPx || abs(dy) > tapSlopPx) {
                        moved = true
                    }
                    if (moved) {
                        binding.miniPlayerContainer.translationX = startTransX + dx
                        binding.miniPlayerContainer.translationY = startTransY + dy
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        maximizeMiniPlayer()
                    } else if (abs(binding.miniPlayerContainer.translationX - startTransX) > dismissThresholdPx) {
                        closeMiniPlayer()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }

        binding.btnMiniClose.setOnClickListener {
            closeMiniPlayer()
        }

        binding.btnMiniPlayPause.setOnClickListener {
            miniWebView?.evaluateJavascript(
                "if (window.__wtubeTogglePlayPause) { window.__wtubeTogglePlayPause(); }",
                null
            )
        }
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
                closeMiniPlayer()
                applyOrientationAndSystemBars()
                remoteKeyMapper.resetBackExitTimer()
            },
            onThemeChanged = { theme ->
                applyNativeTheme(theme)
            },
            onShowOsdToast = { message ->
                showOsdToast(message)
            },
            onBackgroundPlaybackChanged = { enabled ->
                if (enabled) {
                    maybeRequestNotificationPermission(initialPrompt = false)
                    latestMediaSnapshot?.let { snap ->
                        if (snap.isPlaying) {
                            backgroundServiceStarted = true
                            BackgroundPlaybackService.syncWithState(this, true, snap)
                        }
                    }
                } else {
                    backgroundServiceStarted = false
                    primaryWebView?.setBackgroundPlaybackGuard(false)
                    miniWebView?.setBackgroundPlaybackGuard(false)
                    BackgroundPlaybackService.stop(this)
                }
            },
            onSessionCleared = {
                backgroundServiceStarted = false
                BackgroundPlaybackService.stop(this)
                closeMiniPlayer()
            },
            installedVersion = updateController.installedVersion,
            onCheckUpdate = { updateController.checkNow() },
            onRequestExitApp = { finish() },
            onVisibilityChanged = { visible ->
                syncWebViewFocusability()
                if (!visible) {
                    when {
                        binding.errorOverlay.visibility == View.VISIBLE -> {
                            binding.btnRetry.post { binding.btnRetry.requestFocus() }
                        }
                        !hasBlockingOverlay() -> primaryWebView?.requestFocus()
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
                            canNavigateBrowserBack = webController.canGoBack(),
                            isMobileWatchPage = webController.isMobileWatchPage()
                        )
                    ) {
                        KeyDecision.ExitHtml5Fullscreen -> webController.exitHtml5Fullscreen()
                        KeyDecision.MinimizeWatchToMiniplayer -> minimizeWatchToFloatingPlayer()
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
                    primaryWebView?.requestFocus()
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
            primaryWebView?.requestFocus()
        }
    }

    private fun hasBlockingOverlay(): Boolean {
        return quickMenuController.isVisible ||
            binding.errorOverlay.visibility == View.VISIBLE ||
            binding.exitConfirmOverlay.visibility == View.VISIBLE
    }

    private fun syncWebViewFocusability() {
        val allow = !hasBlockingOverlay()
        primaryWebView?.let { wv ->
            wv.isFocusable = allow
            wv.isFocusableInTouchMode = allow
        }
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        return isTvMode || hasLeanback
    }

    private fun dispatchEscapePairToWeb() {
        val now = SystemClock.uptimeMillis()
        primaryWebView?.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0))
        primaryWebView?.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
    }

    companion object {
        private const val OSD_TOAST_DURATION_MS = 1800L
    }
}
