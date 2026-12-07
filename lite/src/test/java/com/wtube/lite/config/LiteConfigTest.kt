package com.wtube.lite.config

import com.wtube.lite.adblock.YouTubeAdGuardScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteConfigTest {

    @Test
    fun `allows YouTube and Google auth URLs and blocks unrelated domains`() {
        assertTrue(LiteConfig.isAllowedNavigationUrl("https://www.youtube.com/tv"))
        assertTrue(LiteConfig.isAllowedNavigationUrl("https://m.youtube.com/watch?v=123"))
        assertTrue(LiteConfig.isAllowedNavigationUrl("https://www.youtube.com/activate"))
        assertTrue(LiteConfig.isAllowedNavigationUrl("https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(LiteConfig.isAllowedNavigationUrl("https://r3---sn-abc.googlevideo.com/videoplayback"))

        assertFalse(LiteConfig.isAllowedNavigationUrl("https://example.com/ad"))
        assertFalse(LiteConfig.isAllowedNavigationUrl("https://evil-youtube.com/tv"))
        assertFalse(LiteConfig.isAllowedNavigationUrl(""))
        assertFalse(LiteConfig.isAllowedNavigationUrl(null))
    }

    @Test
    fun `redirects desktop and mobile YouTube URLs back to TV only in TV mode`() {
        assertTrue(LiteConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/", EffectiveMode.TV))
        assertTrue(LiteConfig.shouldRedirectToYouTubeTv("https://m.youtube.com/watch?v=123", EffectiveMode.TV))
        assertTrue(LiteConfig.shouldRedirectToYouTubeTv("https://youtube.com/shorts/abc", EffectiveMode.TV))

        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://m.youtube.com/watch?v=123", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv", EffectiveMode.TV))
        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv#/watch?v=123", EffectiveMode.TV))
        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/activate", EffectiveMode.TV))
        assertFalse(LiteConfig.shouldRedirectToYouTubeTv("https://accounts.google.com/ServiceLogin", EffectiveMode.TV))
    }

    @Test
    fun `identifies home screens accurately for TV and Mobile modes`() {
        assertTrue(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv", EffectiveMode.TV))
        assertTrue(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv/", EffectiveMode.TV))
        assertTrue(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv#/", EffectiveMode.TV))
        assertTrue(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse", EffectiveMode.TV))
        assertTrue(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse?c=FEwhat_to_watch", EffectiveMode.TV))

        assertFalse(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse?c=FEtopics_music", EffectiveMode.TV))
        assertFalse(LiteConfig.isHomeScreenUrl("https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ", EffectiveMode.TV))

        assertTrue(LiteConfig.isHomeScreenUrl("https://m.youtube.com", EffectiveMode.MOBILE))
        assertTrue(LiteConfig.isHomeScreenUrl("https://m.youtube.com/", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.isHomeScreenUrl("https://m.youtube.com/watch?v=abc", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.isHomeScreenUrl("https://m.youtube.com/results?search_query=music", EffectiveMode.MOBILE))
    }

    @Test
    fun `resolves experience mode based on device hardware and overrides`() {
        assertEquals(EffectiveMode.TV, LiteConfig.resolveEffectiveMode(ExperienceMode.AUTO, isTelevisionDevice = true))
        assertEquals(EffectiveMode.MOBILE, LiteConfig.resolveEffectiveMode(ExperienceMode.AUTO, isTelevisionDevice = false))
        assertEquals(EffectiveMode.TV, LiteConfig.resolveEffectiveMode(ExperienceMode.TV, isTelevisionDevice = false))
        assertEquals(EffectiveMode.MOBILE, LiteConfig.resolveEffectiveMode(ExperienceMode.MOBILE, isTelevisionDevice = true))
    }

    @Test
    fun `user agent profile resolves fallback cleanly`() {
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId(null))
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId("unknown"))
        assertEquals(UserAgentProfile.COBALT_ANDROID_TV, UserAgentProfile.fromId("cobalt_android_tv"))
    }

    @Test
    fun `ui theme and playback speed helpers handle defaults and formatting`() {
        assertEquals(UiTheme.OLED, UiTheme.fromId(null))
        assertEquals(UiTheme.OLED, UiTheme.fromId("invalid"))
        assertEquals(UiTheme.MIDNIGHT, UiTheme.fromId("midnight"))

        assertEquals(1.0f, LiteConfig.normalizePlaybackSpeed(99.0f), 0.001f)
        assertEquals(1.25f, LiteConfig.normalizePlaybackSpeed(1.25f), 0.001f)
        assertEquals("1.0x", LiteConfig.formatSpeedLabel(1.0f))
        assertEquals("1.5x", LiteConfig.formatSpeedLabel(1.5f))
    }

    @Test
    fun `document start script embeds UI options and bridge hooks`() {
        val options = UiAppearanceOptions(
            theme = UiTheme.MIDNIGHT,
            hideShorts = true,
            cleanInterface = true,
            playbackSpeed = 1.5f,
            backgroundPlayback = true
        )
        val script = YouTubeAdGuardScript.buildDocumentStartScript(".ad{display:none}", options)
        assertTrue(script.contains("\"themeId\":\"midnight\""))
        assertTrue(script.contains("\"hideShorts\":true"))
        assertTrue(script.contains("\"playbackSpeed\":1.5"))
        assertTrue(script.contains("\"backgroundPlayback\":true"))
        assertTrue(script.contains("window.__wtubeApplyUiConfig"))
        assertTrue(script.contains("window.__wtubeMediaAction"))
        assertTrue(script.contains("onMediaState"))
        assertTrue(script.contains("notifyAppPainted"))
        assertTrue(script.contains("__wtube-tv-watch"))
        assertTrue(script.contains("window.__wtubeSetMiniMode"))
        assertTrue(script.contains("patrocinado"))
        assertTrue(script.contains("abrir app"))
    }

    @Test
    fun `identifies mobile watch and shorts pages accurately`() {
        assertTrue(LiteConfig.isMobileWatchUrl("https://m.youtube.com/watch?v=abc123", EffectiveMode.MOBILE))
        assertTrue(LiteConfig.isMobileWatchUrl("https://m.youtube.com/shorts/xyz", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.isMobileWatchUrl("https://m.youtube.com/", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.isMobileWatchUrl("https://m.youtube.com/results?search_query=test", EffectiveMode.MOBILE))
        assertFalse(LiteConfig.isMobileWatchUrl("https://m.youtube.com/watch?v=abc123", EffectiveMode.TV))
    }
}
