package com.wtube.lite.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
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
            canNavigateBrowserBack = false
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
                canNavigateBrowserBack = false
            )
            assertEquals(KeyDecision.Consumed, down)

            val up = mapper.mapKey(
                input = KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
            assertEquals(KeyDecision.ForwardEscapeToWeb, up)
            now += 200L
        }
    }

    @Test
    fun `back while in HTML5 fullscreen exits fullscreen before anything else`() {
        val mapper = RemoteKeyMapper()
        mapper.mapKey(
            input = KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isHtml5Fullscreen = true,
            isOnHomeScreen = false,
            isInExternalWebFlow = true,
            canNavigateBrowserBack = true
        )
        val up = mapper.mapKey(
            input = KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isHtml5Fullscreen = true,
            isOnHomeScreen = false,
            isInExternalWebFlow = true,
            canNavigateBrowserBack = true
        )
        assertEquals(KeyDecision.ExitHtml5Fullscreen, up)
    }

    @Test
    fun `double back on TV home screen triggers exit only within time window`() {
        var now = 5000L
        val mapper = RemoteKeyMapper(clockMs = { now }, backExitWindowMs = 2000L)

        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        val firstUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        assertEquals(KeyDecision.ShowExitHint(sendEscapeToWeb = true), firstUp)

        now += 2500L
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        val expiredUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        assertEquals(KeyDecision.ShowExitHint(sendEscapeToWeb = true), expiredUp)

        now += 600L
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        val confirmUp = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = true,
            isInExternalWebFlow = false,
            canNavigateBrowserBack = false
        )
        assertEquals(KeyDecision.ExitApp, confirmUp)
    }

    @Test
    fun `long press back opens Quick Menu and short release afterwards is ignored`() {
        var now = 2000L
        val mapper = RemoteKeyMapper(clockMs = { now }, longPressThresholdMs = 650L)

        assertEquals(
            KeyDecision.Consumed,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, repeatCount = 0),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
        )

        now += 700L
        assertEquals(
            KeyDecision.ToggleQuickMenu,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, repeatCount = 3),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
        )

        assertEquals(
            KeyDecision.Consumed,
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
                isOverlayActive = true,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
        )
    }

    @Test
    fun `back inside Google sign in uses browser history back`() {
        val mapper = RemoteKeyMapper()
        mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN),
            isOverlayActive = false,
            isOnHomeScreen = false,
            isInExternalWebFlow = true,
            canNavigateBrowserBack = true
        )
        val up = mapper.mapKey(
            KeyInput(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP),
            isOverlayActive = false,
            isOnHomeScreen = false,
            isInExternalWebFlow = true,
            canNavigateBrowserBack = true
        )
        assertEquals(KeyDecision.BrowserBack, up)
    }

    @Test
    fun `hardware media keys map to keyboard shortcuts for YouTube`() {
        val mapper = RemoteKeyMapper()
        assertEquals(
            KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_K),
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
        )
        assertEquals(
            KeyDecision.ForwardRemapped(KeyEvent.KEYCODE_L),
            mapper.mapKey(
                KeyInput(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.ACTION_DOWN),
                isOverlayActive = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = false,
                canNavigateBrowserBack = false
            )
        )
    }

    @Test
    fun `back on mobile watch page minimizes to miniplayer unless in HTML5 fullscreen`() {
        val mapper = RemoteKeyMapper()
        assertEquals(
            KeyDecision.MinimizeWatchToMiniplayer,
            mapper.resolveSystemBack(
                isHtml5Fullscreen = false,
                isOnHomeScreen = false,
                isInExternalWebFlow = true,
                canNavigateBrowserBack = true,
                isMobileWatchPage = true
            )
        )
        assertEquals(
            KeyDecision.ExitHtml5Fullscreen,
            mapper.resolveSystemBack(
                isHtml5Fullscreen = true,
                isOnHomeScreen = false,
                isInExternalWebFlow = true,
                canNavigateBrowserBack = true,
                isMobileWatchPage = true
            )
        )
    }
}
