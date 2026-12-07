package com.wtube.lite.input

import android.view.KeyEvent
import com.wtube.lite.config.LiteConfig

sealed class RemoteKeyAction {
    data class ForwardToWeb(val keyEvent: KeyEvent) : RemoteKeyAction()
    data object ForwardEscapeToWeb : RemoteKeyAction()
    data object ExitHtml5Fullscreen : RemoteKeyAction()
    data object MinimizeWatchToMiniplayer : RemoteKeyAction()
    data object ToggleQuickMenu : RemoteKeyAction()
    data object BrowserBack : RemoteKeyAction()
    data class ShowExitHint(val sendEscapeToWeb: Boolean) : RemoteKeyAction()
    data object CloseQuickMenu : RemoteKeyAction()
    data object ExitApp : RemoteKeyAction()
    data object PassToNativeUi : RemoteKeyAction()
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
    data object MinimizeWatchToMiniplayer : KeyDecision()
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
    private val backExitWindowMs: Long = LiteConfig.BACK_EXIT_WINDOW_MS,
    private val longPressThresholdMs: Long = LiteConfig.LONG_PRESS_MENU_MS
) {
    private var lastHomeBackTimestampMs: Long = 0L
    private var backDownTimestampMs: Long = 0L
    private var backLongPressTriggered: Boolean = false
    private var menuDownTimestampMs: Long = 0L
    private var menuLongPressTriggered: Boolean = false

    fun resetBackExitTimer() {
        lastHomeBackTimestampMs = 0L
    }

    fun resolveSystemBack(
        isHtml5Fullscreen: Boolean,
        isOnHomeScreen: Boolean,
        isInExternalWebFlow: Boolean,
        canNavigateBrowserBack: Boolean,
        isMobileWatchPage: Boolean = false
    ): KeyDecision {
        if (isHtml5Fullscreen) {
            lastHomeBackTimestampMs = 0L
            return KeyDecision.ExitHtml5Fullscreen
        }

        if (isMobileWatchPage) {
            lastHomeBackTimestampMs = 0L
            return KeyDecision.MinimizeWatchToMiniplayer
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
        isMobileWatchPage: Boolean = false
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
                isMobileWatchPage = isMobileWatchPage
            )
        ) {
            KeyDecision.ForwardOriginal -> RemoteKeyAction.ForwardToWeb(event)
            is KeyDecision.ForwardRemapped -> {
                RemoteKeyAction.ForwardToWeb(remapKeyCode(event, decision.targetKeyCode))
            }
            KeyDecision.ForwardEscapeToWeb -> RemoteKeyAction.ForwardEscapeToWeb
            KeyDecision.ExitHtml5Fullscreen -> RemoteKeyAction.ExitHtml5Fullscreen
            KeyDecision.MinimizeWatchToMiniplayer -> RemoteKeyAction.MinimizeWatchToMiniplayer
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
        isMobileWatchPage: Boolean = false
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
                if (input.action == KeyEvent.ACTION_UP && backLongPressTriggered) {
                    backLongPressTriggered = false
                    return KeyDecision.Consumed
                }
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
                canNavigateBrowserBack = canNavigateBrowserBack,
                isMobileWatchPage = isMobileWatchPage
            )

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_ENTER)

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_K)

            KeyEvent.KEYCODE_MEDIA_STOP -> KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_ESCAPE)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_L)
            KeyEvent.KEYCODE_MEDIA_REWIND -> KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_J)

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
        canNavigateBrowserBack: Boolean,
        isMobileWatchPage: Boolean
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
                    canNavigateBrowserBack = canNavigateBrowserBack,
                    isMobileWatchPage = isMobileWatchPage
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
