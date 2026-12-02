package com.wtube.tv.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigTest {

    @Test
    fun `allows YouTube and Google auth URLs and blocks unrelated domains`() {
        assertTrue(AppConfig.isAllowedNavigationUrl("https://www.youtube.com/tv"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://www.youtube.com/activate"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(AppConfig.isAllowedNavigationUrl("https://r3---sn-abc.googlevideo.com/videoplayback"))

        assertFalse(AppConfig.isAllowedNavigationUrl("https://example.com/ad"))
        assertFalse(AppConfig.isAllowedNavigationUrl("https://evil-youtube.com/tv"))
        assertFalse(AppConfig.isAllowedNavigationUrl(""))
        assertFalse(AppConfig.isAllowedNavigationUrl(null))
    }

    @Test
    fun `redirects desktop and mobile YouTube URLs back to TV while preserving auth`() {
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/"))
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://m.youtube.com/watch?v=123"))
        assertTrue(AppConfig.shouldRedirectToYouTubeTv("https://youtube.com/shorts/abc"))

        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv"))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/tv#/watch?v=123"))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://www.youtube.com/activate"))
        assertFalse(AppConfig.shouldRedirectToYouTubeTv("https://accounts.google.com/ServiceLogin"))
    }

    @Test
    fun `identifies YouTube TV home screen accurately`() {
        assertTrue(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv"))
        assertTrue(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv/"))
        assertTrue(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/"))
        assertTrue(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/browse"))
        assertTrue(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/browse?c=FEwhat_to_watch"))

        assertFalse(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/browse?c=FEtopics_music"))
        assertFalse(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ"))
        assertFalse(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv#/search"))
        assertFalse(AppConfig.isYouTubeTvHomeUrl("https://www.youtube.com/tv?v=abc"))
        assertFalse(AppConfig.isYouTubeTvHomeUrl("https://accounts.google.com/v3/signin"))
    }

    @Test
    fun `user agent profile resolves fallback cleanly`() {
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId(null))
        assertEquals(UserAgentProfile.TIZEN_SMART_TV, UserAgentProfile.fromId("unknown"))
        assertEquals(UserAgentProfile.COBALT_ANDROID_TV, UserAgentProfile.fromId("cobalt_android_tv"))
    }
}
