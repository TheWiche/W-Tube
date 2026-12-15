package com.wtube.lite.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseInfoTest {

    /** Real `releases/latest` answer for v2.0.0. */
    private val published = javaClass.getResource("/release_v2.0.0.json")!!.readText()

    @Test
    fun `reads version and verified assets from a published release`() {
        val release = ReleaseInfo.parse(published)!!

        assertEquals("2.0.0", release.version)
        assertEquals(4, release.assets.size)
        val arm64 = release.assetFor(listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("wtube-v2.0.0-arm64-v8a-release.apk", arm64.name)
        assertEquals("fbb92dd567e67f1e435c11a40434639c024b2688d5708eeec2076f7bc8061a9b", arm64.sha256)
        assertEquals(3872121L, arm64.sizeBytes)
    }

    @Test
    fun `picks the first supported architecture and falls back to universal`() {
        val release = ReleaseInfo.parse(published)!!

        assertEquals(
            "wtube-v2.0.0-armeabi-v7a-release.apk",
            release.assetFor(listOf("armeabi-v7a", "armeabi"))!!.name
        )
        assertEquals("wtube-v2.0.0-universal-release.apk", release.assetFor(listOf("x86"))!!.name)
    }

    @Test
    fun `ignores drafts, prereleases, broken answers and assets without checksum`() {
        assertNull(ReleaseInfo.parse(published.replace("\"draft\":false", "\"draft\":true")))
        assertNull(ReleaseInfo.parse(published.replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull(ReleaseInfo.parse("{\"message\":\"API rate limit exceeded\"}"))
        assertNull(ReleaseInfo.parse("<html>"))

        val unsigned = ReleaseInfo.parse(published.replace("sha256:", "md5:"))!!
        assertTrue(unsigned.assets.isEmpty())
        assertNull(unsigned.assetFor(listOf("arm64-v8a")))
    }

    @Test
    fun `compares versions number by number`() {
        assertTrue(ReleaseInfo.isNewer("2.1.0", "2.0.0"))
        assertTrue(ReleaseInfo.isNewer("2.10.0", "2.9.0"))
        assertTrue(ReleaseInfo.isNewer("3.0", "2.9.9"))
        assertFalse(ReleaseInfo.isNewer("2.0.0", "2.0.0"))
        assertFalse(ReleaseInfo.isNewer("2.0", "2.0.0"))
        assertFalse(ReleaseInfo.isNewer("1.9.0", "2.0.0"))
        assertFalse(ReleaseInfo.isNewer("nightly", "2.0.0"))
    }

    @Test
    fun `shows release notes as plain text`() {
        val release = ReleaseInfo.parse(
            """{"tag_name":"v2.1.0","body":"## Novedades\r\n- **Icono** nuevo y `actualizador`","assets":[]}"""
        )!!

        assertEquals("Novedades\n• Icono nuevo y actualizador", release.notes)
    }

    @Test
    fun `verifies a downloaded file against its checksum`() {
        val file = File.createTempFile("wtube", ".apk").apply {
            deleteOnExit()
            writeText("abc")
        }
        val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

        assertTrue(ReleaseInfo.matchesChecksum(file, abc))
        file.appendText("!")
        assertFalse(ReleaseInfo.matchesChecksum(file, abc))
    }

    @Test
    fun `checks automatically once a day`() {
        val day = 24L * 60 * 60 * 1000

        assertTrue(ReleaseInfo.isCheckDue(lastCheckMs = 0L, nowMs = 10 * day))
        assertFalse(ReleaseInfo.isCheckDue(lastCheckMs = 10 * day, nowMs = 10 * day + day - 1))
        assertTrue(ReleaseInfo.isCheckDue(lastCheckMs = 10 * day, nowMs = 11 * day))
        // Clock moved backwards: check again instead of waiting for it to catch up.
        assertTrue(ReleaseInfo.isCheckDue(lastCheckMs = 10 * day, nowMs = 9 * day))
    }
}
