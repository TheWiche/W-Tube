package com.wtube.lite.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.wtube.lite.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The download is complete but must not be installed. */
class UpdateRejectedException(message: String) : IOException(message)

/**
 * Finds, downloads and verifies releases published on GitHub. Anything that does not check out
 * (checksum, package name, signing certificate, HTTPS) is deleted and never reaches the installer.
 */
class UpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val directory = File(appContext.cacheDir, "updates")

    /** Without the "-debug" style suffixes, so it compares with release tags. */
    val installedVersion: String = BuildConfig.VERSION_NAME.substringBefore('-')

    /**
     * Debug builds are signed with another key and could never install the published APK,
     * so they only check on their own when pointed at a test feed.
     */
    fun isAutoCheckDue(): Boolean =
        (!BuildConfig.DEBUG || BuildConfig.UPDATE_FEED_URL != PUBLIC_FEED_URL) &&
            ReleaseInfo.isCheckDue(prefs.getLong(KEY_LAST_CHECK_MS, 0L), System.currentTimeMillis())

    /** The newer release, or null when the installed one is current. */
    suspend fun findUpdate(): ReleaseInfo? = withContext(Dispatchers.IO) {
        val body = open(BuildConfig.UPDATE_FEED_URL).use { it.inputStream.bufferedReader().readText() }
        val release = ReleaseInfo.parse(body) ?: throw IOException("Unexpected release answer")
        prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
        release.takeIf { ReleaseInfo.isNewer(it.version, installedVersion) }
    }

    suspend fun download(release: ReleaseInfo, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val asset = release.assetFor(Build.SUPPORTED_ABIS.toList())
            ?: throw UpdateRejectedException("No APK for this device")
        directory.deleteRecursively()
        directory.mkdirs()
        val file = File(directory, "wtube-update.apk")
        try {
            open(asset.url).use { connection ->
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var lastPercent = -1
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            total += read
                            val percent = (total * 100 / asset.sizeBytes.coerceAtLeast(1L)).toInt().coerceAtMost(100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (!ReleaseInfo.matchesChecksum(file, asset.sha256)) {
                throw UpdateRejectedException("Checksum mismatch")
            }
            if (!isSameApp(file)) {
                throw UpdateRejectedException("Different package or signature")
            }
            file
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    fun canInstallPackages(): Boolean = appContext.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:" + appContext.packageName)
    )

    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(appContext, appContext.packageName + ".updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Hand the APK to Android's installer only, never to a third-party store that also opens APKs.
        appContext.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            ?.let { intent.setPackage(it.activityInfo.packageName) }
        return intent
    }

    private fun isSameApp(apk: File): Boolean {
        val manager = appContext.packageManager
        val downloaded = manager.getPackageArchiveInfo(apk.absolutePath, SIGNATURE_FLAGS) ?: return false
        if (downloaded.packageName != appContext.packageName) return false
        val installed = manager.getPackageInfo(appContext.packageName, SIGNATURE_FLAGS)
        val expected = signers(installed)
        return expected.isNotEmpty() && signers(downloaded) == expected
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        // Some Android versions leave signingInfo empty for APK files; fall back to the old field.
        val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            null
        }
        return (modern ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()
    }

    private fun open(address: String): HttpURLConnection {
        val secure = address.startsWith("https://")
        val localTestFeed = BuildConfig.DEBUG && address.startsWith("http://127.0.0.1:")
        if (!secure && !localTestFeed) throw UpdateRejectedException("Insecure address")
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "W-Tube")
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException("HTTP $code")
        }
        return connection
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }

    companion object {
        private const val PUBLIC_FEED_URL = "https://api.github.com/repos/TheWiche/W-Tube/releases/latest"
        private const val PREFS_NAME = "wtube_updates"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"

        @Suppress("DEPRECATION")
        private val SIGNATURE_FLAGS = PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
    }
}
