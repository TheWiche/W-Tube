package com.wtube.lite.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchRequestTest {
    @Test
    fun readsVideoId() {
        assertEquals(
            WatchRequest("jNQXAC9IVRw", 0L),
            WatchRequest.parse("https://m.youtube.com/watch?v=jNQXAC9IVRw&pp=abc%3D")
        )
    }

    @Test
    fun readsStartTime() {
        val base = "https://m.youtube.com/watch?v=jNQXAC9IVRw&t="
        assertEquals(90_000L, WatchRequest.parse(base + "90")?.startMs)
        assertEquals(3_723_000L, WatchRequest.parse(base + "1h2m3s")?.startMs)
        assertEquals(0L, WatchRequest.parse(base + "abc")?.startMs)
    }

    @Test
    fun ignoresOtherPages() {
        assertNull(WatchRequest.parse("https://m.youtube.com/"))
        assertNull(WatchRequest.parse("https://m.youtube.com/shorts/jNQXAC9IVRw"))
        assertNull(WatchRequest.parse("https://m.youtube.com/watch?v=short"))
        assertNull(WatchRequest.parse("https://example.com/watch?v=jNQXAC9IVRw"))
        assertNull(WatchRequest.parse("about:blank"))
    }
}
