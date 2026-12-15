package com.wtube.lite.update

import java.io.File
import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject

/** One downloadable APK of a GitHub release. */
data class ReleaseAsset(
    val name: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long
)

/** A published GitHub release, plus the pure rules of the updater. */
data class ReleaseInfo(
    val version: String,
    val notes: String,
    val assets: List<ReleaseAsset>
) {
    /** The APK for the device's preferred architecture, or the universal one. */
    fun assetFor(supportedAbis: List<String>): ReleaseAsset? =
        (supportedAbis + "universal").firstNotNullOfOrNull { abi ->
            assets.firstOrNull { it.name.endsWith("-$abi-release.apk") }
        }

    companion object {
        private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        private val SHA256_DIGEST = Regex("sha256:([0-9a-f]{64})")

        /** Parses a `releases/latest` answer. Returns null when there is nothing installable. */
        fun parse(json: String): ReleaseInfo? {
            val root = try {
                JSONObject(json)
            } catch (_: JSONException) {
                return null
            }
            if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
            val version = root.optString("tag_name").removePrefix("v")
            if (version.isBlank()) return null

            val list = root.optJSONArray("assets")
            val assets = (0 until (list?.length() ?: 0)).mapNotNull { index ->
                val item = list!!.optJSONObject(index) ?: return@mapNotNull null
                // Without a checksum the download cannot be verified, so it is not offered.
                val sha = SHA256_DIGEST.matchEntire(item.optString("digest"))?.groupValues?.get(1)
                    ?: return@mapNotNull null
                ReleaseAsset(
                    name = item.optString("name"),
                    url = item.optString("browser_download_url"),
                    sha256 = sha,
                    sizeBytes = item.optLong("size")
                )
            }
            return ReleaseInfo(version, plainText(root.optString("body")), assets)
        }

        fun isNewer(candidate: String, installed: String): Boolean {
            val new = numbers(candidate) ?: return false
            val old = numbers(installed) ?: return false
            for (i in 0 until maxOf(new.size, old.size)) {
                val difference = new.getOrElse(i) { 0 } - old.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        fun isCheckDue(lastCheckMs: Long, nowMs: Long): Boolean =
            nowMs < lastCheckMs || nowMs - lastCheckMs >= CHECK_INTERVAL_MS

        fun matchesChecksum(file: File, sha256: String): Boolean {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }.equals(sha256, ignoreCase = true)
        }

        private fun numbers(version: String): List<Int>? =
            version.split('.').map { it.toIntOrNull() ?: return null }

        private fun plainText(markdown: String): String = markdown
            .replace("\r", "")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .replace(Regex("(?m)^(\\s*)[-*] "), "$1• ")
            .replace("**", "")
            .replace("`", "")
            .trim()
    }
}
