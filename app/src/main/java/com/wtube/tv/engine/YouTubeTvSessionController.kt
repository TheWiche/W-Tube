package com.wtube.tv.engine

import android.util.Log
import com.wtube.tv.config.AppConfig
import com.wtube.tv.config.EffectiveMode
import com.wtube.tv.config.UserAgentProfile
import com.wtube.tv.ui.BrowserUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebRequestError

/**
 * Controls the dedicated YouTube GeckoSession in either TV (Leanback) or Mobile mode,
 * handling User-Agent, viewport, persistent login state, autoplay/EME permissions,
 * HTML5 video fullscreen, and UI/error state mapping.
 */
class YouTubeTvSessionController(
    private val engineManager: GeckoEngineManager,
    private val appConfig: AppConfig,
    initialMode: EffectiveMode,
    private val onExitRequestedByPage: () -> Unit,
    private val onHtml5FullscreenChanged: (Boolean) -> Unit
) {
    private val _uiState = MutableStateFlow<BrowserUiState>(BrowserUiState.Loading())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _effectiveMode = MutableStateFlow(initialMode)
    val effectiveMode: StateFlow<EffectiveMode> = _effectiveMode.asStateFlow()

    private val _currentUrl = MutableStateFlow(AppConfig.targetUrlFor(initialMode))
    val currentUrl: StateFlow<String> = _currentUrl.asStateFlow()

    private var session: GeckoSession? = null
    private var attachedView: GeckoView? = null
    private var activeMediaSession: MediaSession? = null
    private var canGoBack: Boolean = false
    private var hasPendingLoadError: Boolean = false
    private var isFirstPaintDone: Boolean = false
    private var isHtml5Fullscreen: Boolean = false
    private var lastStartedUrl: String? = null

    fun attachToView(geckoView: GeckoView) {
        attachedView = geckoView
        val currentSession = session ?: createAndOpenSession().also { session = it }
        if (geckoView.session !== currentSession) {
            geckoView.setSession(currentSession)
        }
        engineManager.webExtensionManager.setActiveSession(currentSession, true)
    }

    fun loadHomeUrl() {
        val targetUrl = AppConfig.targetUrlFor(_effectiveMode.value)
        val targetSession = session ?: createAndOpenSession().also {
            session = it
            attachedView?.setSession(it)
        }
        hasPendingLoadError = false
        _uiState.value = BrowserUiState.Loading(progressPercent = 15, statusMessage = null)
        targetSession.loadUri(targetUrl)
    }

    fun reload(bypassCache: Boolean = false) {
        val current = session ?: return
        hasPendingLoadError = false
        _uiState.value = BrowserUiState.Loading(progressPercent = 20)
        val flags = if (bypassCache) {
            GeckoSession.LOAD_FLAGS_BYPASS_CACHE
        } else {
            GeckoSession.LOAD_FLAGS_NONE
        }
        if (_currentUrl.value.isBlank()) {
            current.loadUri(AppConfig.targetUrlFor(_effectiveMode.value))
        } else {
            current.reload(flags)
        }
    }

    fun switchEffectiveMode(newMode: EffectiveMode) {
        if (_effectiveMode.value == newMode) return
        _effectiveMode.value = newMode
        isHtml5Fullscreen = false
        onHtml5FullscreenChanged(false)
        isFirstPaintDone = false
        canGoBack = false
        lastStartedUrl = null
        _currentUrl.value = AppConfig.targetUrlFor(newMode)

        // Recreate GeckoSession so viewportMode, displayMode, and userAgentMode take clean effect.
        attachedView?.releaseSession()
        session?.close()
        session = null
        activeMediaSession = null

        attachedView?.let { attachToView(it) }
        loadHomeUrl()
    }

    fun applyUserAgentProfile(profile: UserAgentProfile) {
        appConfig.activeUserAgentProfile = profile
        if (_effectiveMode.value == EffectiveMode.TV) {
            session?.settings?.userAgentOverride = profile.userAgent
            loadHomeUrl()
        }
    }

    fun onResume() {
        session?.let {
            it.setActive(true)
            it.setFocused(true)
            engineManager.webExtensionManager.setActiveSession(it, true)
        }
    }

    fun onPause() {
        session?.let {
            it.flushSessionState()
            it.setActive(false)
            engineManager.webExtensionManager.setActiveSession(it, false)
        }
    }

    fun destroy() {
        attachedView?.releaseSession()
        attachedView = null
        session?.close()
        session = null
        activeMediaSession = null
    }

    fun canNavigateBrowserBack(): Boolean = canGoBack

    fun navigateBrowserBack() {
        session?.goBack()
    }

    fun isInHtml5Fullscreen(): Boolean = isHtml5Fullscreen

    fun exitHtml5Fullscreen() {
        session?.exitFullScreen()
    }

    fun isOnHomeScreen(): Boolean = AppConfig.isHomeScreenUrl(_currentUrl.value, _effectiveMode.value)

    fun isInExternalWebFlow(): Boolean =
        AppConfig.isExternalWebFlowUrl(_currentUrl.value, _effectiveMode.value)

    fun showOfflineError(reason: String, failingUrl: String? = _currentUrl.value) {
        hasPendingLoadError = true
        _uiState.value = BrowserUiState.OfflineError(reason = reason, failingUrl = failingUrl)
    }

    fun handleMediaPlay(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.play()
        return true
    }

    fun handleMediaPause(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.pause()
        return true
    }

    fun handleMediaStop(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.stop()
        return true
    }

    fun handleMediaNext(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.nextTrack()
        return true
    }

    fun handleMediaPrevious(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.previousTrack()
        return true
    }

    fun handleMediaFastForward(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.seekForward()
        return true
    }

    fun handleMediaRewind(): Boolean {
        val ms = activeMediaSession ?: return false
        if (!ms.isActive) return false
        ms.seekBackward()
        return true
    }

    private fun createAndOpenSession(): GeckoSession {
        val mode = _effectiveMode.value
        val builder = GeckoSessionSettings.Builder()
            .usePrivateMode(false)
            .suspendMediaWhenInactive(true)
            .allowJavascript(true)

        if (mode == EffectiveMode.TV) {
            builder
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                .userAgentOverride(appConfig.activeUserAgentProfile.userAgent)
                .displayMode(GeckoSessionSettings.DISPLAY_MODE_FULLSCREEN)
                .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
        } else {
            builder
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .displayMode(GeckoSessionSettings.DISPLAY_MODE_BROWSER)
                .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
        }

        return GeckoSession(builder.build()).apply {
            navigationDelegate = createNavigationDelegate()
            progressDelegate = createProgressDelegate()
            contentDelegate = createContentDelegate()
            permissionDelegate = createPermissionDelegate()
            mediaSessionDelegate = createMediaSessionDelegate()
            open(engineManager.runtime)
        }
    }

    private fun createNavigationDelegate() = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
            hasUserGesture: Boolean
        ) {
            if (!url.isNullOrBlank() && url != "about:blank") {
                _currentUrl.value = url
                if (AppConfig.shouldRedirectToYouTubeTv(url, _effectiveMode.value)) {
                    Log.i(TAG, "Redirecting non-TV YouTube URL back to /tv: $url")
                    session.loadUri(AppConfig.YOUTUBE_TV_URL)
                }
            }
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            this@YouTubeTvSessionController.canGoBack = canGoBack
        }

        override fun onLoadRequest(
            session: GeckoSession,
            request: GeckoSession.NavigationDelegate.LoadRequest
        ): GeckoResult<AllowOrDeny> {
            val uri = request.uri
            if (!AppConfig.isAllowedNavigationUrl(uri)) {
                Log.w(TAG, "Blocked external navigation outside YouTube/Google: $uri")
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            if (request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NONE &&
                AppConfig.shouldRedirectToYouTubeTv(uri, _effectiveMode.value)
            ) {
                Log.i(TAG, "Intercepted redirect to desktop/mobile YouTube, forcing /tv")
                session.loadUri(AppConfig.YOUTUBE_TV_URL)
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }

        override fun onNewSession(
            session: GeckoSession,
            uri: String
        ): GeckoResult<GeckoSession> {
            if (AppConfig.isAllowedNavigationUrl(uri)) {
                session.loadUri(uri)
            }
            return GeckoResult.fromValue(null)
        }

        override fun onLoadError(
            session: GeckoSession,
            uri: String?,
            error: WebRequestError
        ): GeckoResult<String> {
            Log.e(TAG, "Load error code=${error.code} category=${error.category} uri=$uri")
            hasPendingLoadError = true
            _uiState.value = BrowserUiState.OfflineError(
                reason = mapErrorMessage(error),
                failingUrl = uri
            )
            return GeckoResult.fromValue(null)
        }
    }

    private fun createProgressDelegate() = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            if (url == "about:blank") return
            lastStartedUrl = url
            hasPendingLoadError = false
            if (!isFirstPaintDone) {
                _uiState.value = BrowserUiState.Loading(progressPercent = 25)
            }
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            if (lastStartedUrl.isNullOrBlank()) return
            if (!isFirstPaintDone && !hasPendingLoadError && _uiState.value is BrowserUiState.Loading) {
                _uiState.value = BrowserUiState.Loading(progressPercent = progress.coerceIn(10, 95))
                if (progress >= 80) {
                    isFirstPaintDone = true
                    _uiState.value = BrowserUiState.Ready
                }
            }
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            if (lastStartedUrl.isNullOrBlank()) return
            if (success && !hasPendingLoadError) {
                isFirstPaintDone = true
                _uiState.value = BrowserUiState.Ready
            }
        }
    }

    private fun createContentDelegate() = object : GeckoSession.ContentDelegate {
        override fun onFirstComposite(session: GeckoSession) {
            if (lastStartedUrl.isNullOrBlank()) return
            if (!hasPendingLoadError) {
                isFirstPaintDone = true
                _uiState.value = BrowserUiState.Ready
            }
        }

        override fun onFirstContentfulPaint(session: GeckoSession) {
            if (lastStartedUrl.isNullOrBlank()) return
            if (!hasPendingLoadError) {
                isFirstPaintDone = true
                _uiState.value = BrowserUiState.Ready
            }
        }

        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            isHtml5Fullscreen = fullScreen
            onHtml5FullscreenChanged(fullScreen)
        }

        override fun onCloseRequest(session: GeckoSession) {
            onExitRequestedByPage()
        }

        override fun onCrash(session: GeckoSession) {
            Log.e(TAG, "Gecko content process crashed; recreating session")
            recoverCrashedSession()
        }

        override fun onKill(session: GeckoSession) {
            Log.w(TAG, "Gecko content process killed; recreating session")
            recoverCrashedSession()
        }
    }

    private fun createPermissionDelegate() = object : GeckoSession.PermissionDelegate {
        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
            val isAllowedOrigin = AppConfig.isAllowedNavigationUrl(perm.uri)
            val isMediaOrStorage = perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS

            val decision = if (isAllowedOrigin && isMediaOrStorage) {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            } else {
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
            return GeckoResult.fromValue(decision)
        }
    }

    private fun createMediaSessionDelegate() = object : MediaSession.Delegate {
        override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
            activeMediaSession = mediaSession
        }

        override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
            if (activeMediaSession === mediaSession) {
                activeMediaSession = null
            }
        }
    }

    private fun recoverCrashedSession() {
        isFirstPaintDone = false
        isHtml5Fullscreen = false
        onHtml5FullscreenChanged(false)
        attachedView?.releaseSession()
        session?.close()
        session = null
        attachedView?.let { attachToView(it) }
        loadHomeUrl()
    }

    private fun mapErrorMessage(error: WebRequestError): String {
        return when (error.code) {
            WebRequestError.ERROR_OFFLINE,
            WebRequestError.ERROR_UNKNOWN_HOST,
            WebRequestError.ERROR_CONNECTION_REFUSED,
            WebRequestError.ERROR_NET_TIMEOUT,
            WebRequestError.ERROR_NET_INTERRUPT,
            WebRequestError.ERROR_NET_RESET -> {
                "No se pudo conectar con YouTube. Verifica tu conexión Wi-Fi o datos."
            }
            WebRequestError.ERROR_SECURITY_SSL,
            WebRequestError.ERROR_SECURITY_BAD_CERT -> {
                "Error de certificado seguro al conectar con YouTube. Verifica la fecha y hora del dispositivo."
            }
            else -> "No fue posible cargar YouTube (código ${error.code})."
        }
    }

    companion object {
        private const val TAG = "YouTubeTvSessionCtrl"
    }
}
