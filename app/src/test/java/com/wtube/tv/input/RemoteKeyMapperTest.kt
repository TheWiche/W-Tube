package com.wtube.tv.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteKeyMapperTest {

    @Test
    fun `dpad center maps to Enter for YouTube TV selection`() {
        val mapper = RemoteKeyMapper()
        val decision = mapper.mapKey(
            input = KeyInput(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )

        assertEquals(KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_ENTER), decision)
    }

    @Test
    fun `short back inside video sends Escape and never exits app`() {
        var now = 1000L
        val mapper = RemoteKeyMapper(clockMs = { now }, backExitWindowMs = 2000L)

        repeat(4) {
            val down = mapper.mapKey(
                input = KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false,
                mediaBridge = null
            )
            assertEquals(KeyDecision.Consumed, down)

            val up = mapper.mapKey(
                input = KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false,
                mediaBridge = null
            )
            assertEquals(KeyDecision.ForwardEscapeToWeb, up)
            now += 200L
        }
    }

    @Test
    fun `double back on home screen triggers exit only within time window`() {
        var now = 5000L
        val mapper = RemoteKeyMapper(clockMs = { now }, backExitWindowMs = 2000L)

        // First Back on home -> hint + Escape
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        val firstUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        assertEquals(KeyDecision.ShowExitHintAndForwardEscape, firstUp)

        // Second Back after window expired -> still hint, does not exit
        now += 2500L
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        val expiredUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        assertEquals(KeyDecision.ShowExitHintAndForwardEscape, expiredUp)

        // Third Back quickly within window -> exits cleanly
        now += 600L
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        val secondUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        assertEquals(KeyDecision.ExitApp, secondUp)
    }

    @Test
    fun `long press back opens quick menu and consumes release`() {
        var now = 1000L
        val mapper = RemoteKeyMapper(clockMs = { now }, longPressThresholdMs = 650L)

        assertEquals(
            KeyDecision.Consumed,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, repeatCount = 0),
                isOverlayActive = false,
                isOnHomeScreen = true,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false,
                mediaBridge = null
            )
        )

        now += 700L
        assertEquals(
            KeyDecision.ToggleQuickMenu,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, repeatCount = 1),
                isOverlayActive = false,
                isOnHomeScreen = true,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false,
                mediaBridge = null
            )
        )

        assertEquals(
            KeyDecision.Consumed,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
                isOverlayActive = false,
                isOnHomeScreen = true,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false,
                mediaBridge = null
            )
        )
    }

    @Test
    fun `overlay active intercepts back to close menu and passes dpad to native UI`() {
        val mapper = RemoteKeyMapper()

        val dpad = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN),
            isOverlayActive = true,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        assertEquals(KeyDecision.PassToNativeUi, dpad)

        val backUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = true,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = null
        )
        assertEquals(KeyDecision.CloseQuickMenu, backUp)
    }

    @Test
    fun `media keys use active MediaSession bridge when available`() {
        val mapper = RemoteKeyMapper()
        var played = false
        val bridge = object : RemoteKeyMapper.MediaBridge {
            override fun onPlay(): Boolean {
                played = true
                return true
            }
            override fun onPause() = false
            override fun onStop() = false
            override fun onNext() = false
            override fun onPrevious() = false
            override fun onFastForward() = false
            override fun onRewind() = false
        }

        val playDecision = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = false,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false,
            mediaBridge = bridge
        )

        assertTrue(played)
        assertEquals(KeyDecision.Consumed, playDecision)
    }
}
