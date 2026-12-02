package com.wtube.tv.input

import android.view.KeyEvent
import com.wtube.tv.config.AppConfig

/**
 * Pure key-event decision layer for Android TV remote controls and mobile hardware Back.
 * Separates remote mapping, long-press shortcuts, media key bridging, and
 * safe Back navigation from Android Activity/View boilerplate so it can be unit tested.
 */
sealed class RemoteKeyAction {
    /** Pass original or translated KeyEvent directly to GeckoView. */
    data class ForwardToWeb(val keyEvent: KeyEvent) : RemoteKeyAction()

    /** Forward a paired Escape (DOWN + UP) to YouTube TV for internal back navigation. */
    data object ForwardEscapeToWeb : RemoteKeyAction()

    /** Exit active HTML5 fullscreen video playback. */
    data object ExitHtml5Fullscreen : RemoteKeyAction()

    /** Toggle the discrete Quick Menu. */
    data object ToggleQuickMenu : RemoteKeyAction()

    /** Navigate back in browser history (for Mobile mode or Google login pages). */
    data object BrowserBack : RemoteKeyAction()

    /** Show hint asking user to press Back again on the home screen, and optionally send Escape. */
    data class ShowExitHint(val sendEscapeToWeb: Boolean) : RemoteKeyAction()

    /** Close the active Quick Menu or modal overlay. */
    data object CloseQuickMenu : RemoteKeyAction()

    /** User double-pressed Back on the home screen -> exit cleanly. */
    data object ExitApp : RemoteKeyAction()

    /** Let Android View hierarchy handle the key (e.g., when Quick Menu or Error UI is open). */
    data object PassToNativeUi : RemoteKeyAction()

    /** Event was handled internally (e.g., matching ACTION_UP of an intercepted shortcut). */
    data object Consumed : RemoteKeyAction()
}

data class KeyInput(
    val keyCode: Int,
    val action: Int,
    val repeatCount: Int = 0,
    val isLongPress: Boolean = false
)

sealed class KeyDecision {
    data object ForwardOriginal : KeyDecision()
    data class ForwardRemapped(val targetKeyCode: Int) : KeyDecision()
    data object ForwardEscapeToWeb : KeyDecision()
    data object ExitHtml5Fullscreen : KeyDecision()
    data object ToggleQuickMenu : KeyDecision()
    data object BrowserBack : KeyDecision()
    data class ShowExitHint(val sendEscapeToWeb: Boolean) : KeyDecision()
    data object CloseQuickMenu : KeyDecision()
    data object ExitApp : KeyDecision()
    data object PassToNativeUi : KeyDecision()
    data object Consumed : KeyDecision()
}

class RemoteKeyMapper(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val backExitWindowMs: Long = AppConfig.BACK_EXIT_WINDOW_MS,
    private val longPressThresholdMs: Long = AppConfig.LONG_PRESS_MENU_MS
) {
    interface MediaBridge {
        fun onPlay(): Boolean
        fun onPause(): Boolean
        fun onStop(): Boolean
        fun onNext(): Boolean
        fun onPrevious(): Boolean
        fun onFastForward(): Boolean
        fun onRewind(): Boolean
    }

    private var lastHomeBackTimestampMs: Long = 0L
    private var backDownTimestampMs: Long = 0L
    private var backLongPressTriggered: Boolean = false
    private var menuDownTimestampMs: Long = 0L
    private var menuLongPressTriggered: Boolean = false

    fun resetBackExitTimer() {
        lastHomeBackTimestampMs = 0L
    }

    /**
     * Evaluates a non-KeyEvent system Back invocation (e.g., Android gesture navigation on phones).
     */
    fun resolveSystemBack(
        isHtml5Fullscreen: Boolean,
        isOnHomeScreen: Boolean,
        isInExternalWebFlow: Boolean,
        canNavigateBrowserBack: Boolean
    ): KeyDecision {
        if (isHtml5Fullscreen) {
            lastHomeBackTimestampMs = 0L
            return KeyDecision.ExitHtml5Fullscreen
        }

        if (isInExternalWebFlow && canNavigateBrowserBack) {
            lastHomeBackTimestampMs = 0L
            return KeyDecision.BrowserBack
        }

        if (!isOnHomeScreen && !isInExternalWebFlow) {
            lastHomeBackTimestampMs = 0L
            return KeyDecision.ForwardEscapeToWeb
        }

        val now = clockMs()
        val withinExitWindow = lastHomeBackTimestampMs > 0L &&
            (now - lastHomeBackTimestampMs) <= backExitWindowMs
        return if (withinExitWindow) {
            lastHomeBackTimestampMs = 0L
            KeyDecision.ExitApp
        } else {
            lastHomeBackTimestampMs = now
            KeyDecision.ShowExitHint(sendEscapeToWeb = !isInExternalWebFlow)
        }
    }

    fun mapKeyEvent(
        event: KeyEvent,
        isOverlayActive: Boolean,
        isHtml5Fullscreen: Boolean,
        isOnHomeScreen: Boolean,
        isInExternalWebFlow: Boolean,
        canNavigateBrowserBack: Boolean,
        mediaBridge: MediaBridge?
    ): RemoteKeyAction {
        val input = KeyInput(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            isLongPress = event.isLongPress
        )
        return when (
            val decision = mapKey(
                input = input,
                isOverlayActive = isOverlayActive,
                isHtml5Fullscreen = isHtml5Fullscreen,
                isOnHomeScreen = isOnHomeScreen,
                isInExternalWebFlow = isInExternalWebFlow,
                canNavigateBrowserBack = canNavigateBrowserBack,
                mediaBridge = mediaBridge
            )
        ) {
            KeyDecision.ForwardOriginal -> RemoteKeyAction.ForwardToWeb(event)
            is KeyDecision.ForwardRemapped -> {
                RemoteKeyAction.ForwardToWeb(remapKeyCode(event, decision.targetKeyCode))
            }
            KeyDecision.ForwardEscapeToWeb -> RemoteKeyAction.ForwardEscapeToWeb
            KeyDecision.ExitHtml5Fullscreen -> RemoteKeyAction.ExitHtml5Fullscreen
            KeyDecision.ToggleQuickMenu -> RemoteKeyAction.ToggleQuickMenu
            KeyDecision.BrowserBack -> RemoteKeyAction.BrowserBack
            is KeyDecision.ShowExitHint -> RemoteKeyAction.ShowExitHint(decision.sendEscapeToWeb)
            KeyDecision.CloseQuickMenu -> RemoteKeyAction.CloseQuickMenu
            KeyDecision.ExitApp -> RemoteKeyAction.ExitApp
            KeyDecision.PassToNativeUi -> RemoteKeyAction.PassToNativeUi
            KeyDecision.Consumed -> RemoteKeyAction.Consumed
        }
    }

    fun mapKey(
        input: KeyInput,
        isOverlayActive: Boolean,
        isHtml5Fullscreen: Boolean = false,
        isOnHomeScreen: Boolean,
        isInExternalWebFlow: Boolean,
        canNavigateBrowserBack: Boolean,
        mediaBridge: MediaBridge?
    ): KeyDecision {
        val keyCode = input.keyCode

        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            return KeyDecision.PassToNativeUi
        }

        if (keyCode == KeyEvent.KEYCODE_MENU ||
            keyCode == KeyEvent.KEYCODE_SETTINGS ||
            keyCode == KeyEvent.KEYCODE_BOOKMARK
        ) {
            return handleMenuShortcut(input)
        }

        if (isOverlayActive) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return if (input.action == KeyEvent.ACTION_UP) {
                    KeyDecision.CloseQuickMenu
                } else {
                    KeyDecision.Consumed
                }
            }
            return KeyDecision.PassToNativeUi
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_BACK -> handleBackKey(
                input = input,
                isHtml5Fullscreen = isHtml5Fullscreen,
                isOnHomeScreen = isOnHomeScreen,
                isInExternalWebFlow = isInExternalWebFlow,
                canNavigateBrowserBack = canNavigateBrowserBack
            )

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_ENTER)
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_K)
            }

            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onPlay() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_K)
                }
            }

            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onPause() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_K)
                }
            }

            KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onStop() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_ESCAPE)
                }
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onNext() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardOriginal
                }
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onPrevious() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardOriginal
                }
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onFastForward() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_L)
                }
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (input.action == KeyEvent.ACTION_DOWN && mediaBridge?.onRewind() == true) {
                    KeyDecision.Consumed
                } else {
                    KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_J)
                }
            }

            else -> KeyDecision.ForwardOriginal
        }
    }

    private fun handleMenuShortcut(input: KeyInput): KeyDecision {
        return when (input.action) {
            KeyEvent.ACTION_DOWN -> {
                if (input.repeatCount == 0) {
                    menuDownTimestampMs = clockMs()
                    menuLongPressTriggered = false
                } else if (!menuLongPressTriggered &&
                    clockMs() - menuDownTimestampMs >= longPressThresholdMs
                ) {
                    menuLongPressTriggered = true
                    return KeyDecision.ToggleQuickMenu
                }
                KeyDecision.Consumed
            }
            KeyEvent.ACTION_UP -> {
                if (!menuLongPressTriggered) {
                    KeyDecision.ToggleQuickMenu
                } else {
                    KeyDecision.Consumed
                }
            }
            else -> KeyDecision.Consumed
        }
    }

    private fun handleBackKey(
        input: KeyInput,
        isHtml5Fullscreen: Boolean,
        isOnHomeScreen: Boolean,
        isInExternalWebFlow: Boolean,
        canNavigateBrowserBack: Boolean
    ): KeyDecision {
        when (input.action) {
            KeyEvent.ACTION_DOWN -> {
                if (input.repeatCount == 0) {
                    backDownTimestampMs = clockMs()
                    backLongPressTriggered = false
                } else if (!backLongPressTriggered &&
                    (input.isLongPress || clockMs() - backDownTimestampMs >= longPressThresholdMs)
                ) {
                    backLongPressTriggered = true
                    lastHomeBackTimestampMs = 0L
                    return KeyDecision.ToggleQuickMenu
                }
                return KeyDecision.Consumed
            }

            KeyEvent.ACTION_UP -> {
                if (backLongPressTriggered) {
                    backLongPressTriggered = false
                    return KeyDecision.Consumed
                }
                return resolveSystemBack(
                    isHtml5Fullscreen = isHtml5Fullscreen,
                    isOnHomeScreen = isOnHomeScreen,
                    isInExternalWebFlow = isInExternalWebFlow,
                    canNavigateBrowserBack = canNavigateBrowserBack
                )
            }

            else -> return KeyDecision.Consumed
        }
    }

    private fun remapKeyCode(source: KeyEvent, targetKeyCode: Int): KeyEvent {
        return KeyEvent(
            source.downTime,
            source.eventTime,
            source.action,
            targetKeyCode,
            source.repeatCount,
            source.metaState,
            source.deviceId,
            source.scanCode,
            source.flags,
            source.source
        )
    }
}
