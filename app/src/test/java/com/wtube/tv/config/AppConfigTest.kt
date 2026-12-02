package com.wtube.tv.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigTest {

    @Test
    fun `allows YouTube and Google auth URLs and blocks unrelated domains`() {
        assertTrue(AppConfig.isAllowedNavigationUrl("https://www.youtube.com/tv"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://m.youtube.com/watch?v=123"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://www.youtube.com/activate"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://r3---sn-abc.googlevideo.com/videoplayback"))

        assertFalse(AppConfig.isAllowedNavigationUrl("https://example.com/ad"))
        assertFalse(AppConfig.isAllowedNavigationUrl("https://evil-youtube.com/tv"))
        assertFalse(AppConfig.isAllowedNavigationUrl(""))
        assertFalse(AppConfig.isAllowedNavigationUrl(null))
    }

    @Test
    fun `redirects desktop and mobile YouTube URLs back to TV only in TV mode`() {
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/", EffectiveMode.TV))
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://m.youtube.com/watch?v=123", EffectiveMode.TV))
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://youtube.com/shorts/abc", EffectiveMode.TV))

        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://m.youtube.com/watch?v=123", EffectiveMode.MOBILE))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/", EffectiveMode.MOBILE))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv", EffectiveMode.TV))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv#/watch?v=123", EffectiveMode.TV))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/activate", EffectiveMode.TV))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://accounts.google.com/ServiceLogin", EffectiveMode.TV))
    }

    @Test
    fun `identifies home screens accurately for TV and Mobile modes`() {
        assertTrue(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv", EffectiveMode.TV))
        assertTrue(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv/", EffectiveMode.TV))
        assertTrue(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv#/", EffectiveMode.TV))
        assertTrue(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse", EffectiveMode.TV))
        assertTrue(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse?c=FEwhat_to_watch", EffectiveMode.TV))

        assertFalse(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv#/browse?c=FEtopics_music", EffectiveMode.TV))
        assertFalse(AppConfig.isHomeScreenUrl("https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ", EffectiveMode.TV))

        assertTrue(AppConfig.isHomeScreenUrl("https://m.youtube.com", EffectiveMode.MOBILE))
        assertTrue(AppConfig.isHomeScreenUrl("https://m.youtube.com/", EffectiveMode.MOBILE))
        assertFalse(AppConfig.isHomeScreenUrl("https://m.youtube.com/watch?v=abc", EffectiveMode.MOBILE))
        assertFalse(AppConfig.isHomeScreenUrl("https://m.youtube.com/results?search_query=music", EffectiveMode.MOBILE))
    }

    @Test
    fun `resolves experience mode based on device hardware and overrides`() {
        assertEquals(EffectiveMode.TV, AppConfig.resolveEffectiveMode(ExperienceMode.AUTO, isTelevisionDevice = true))
        assertEquals(EffectiveMode.MOBILE, AppConfig.resolveEffectiveMode(ExperienceMode.AUTO, isTelevisionDevice = false))
        assertEquals(EffectiveMode.TV, AppConfig.resolveEffectiveMode(ExperienceMode.TV, isTelevisionDevice = false))
        assertEquals(EffectiveMode.MOBILE, AppConfig.resolveEffectiveMode(ExperienceMode.MOBILE, isTelevisionDevice = true))
    }

    @Test
    fun `user agent profile resolves fallback cleanly`() {
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId(null))
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId("unknown"))
        assertEquals(UserAgentProfile.COBALT_ANDROID_TV, UserAgentProfile.fromId("cobalt_android_tv"))
    }
}
