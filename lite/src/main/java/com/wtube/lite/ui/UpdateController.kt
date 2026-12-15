package com.wtube.lite.ui

import android.content.ActivityNotFoundException
import android.util.Log
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wtube.lite.R
import com.wtube.lite.update.ReleaseInfo
import com.wtube.lite.update.UpdateManager
import com.wtube.lite.update.UpdateRejectedException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Dialogs of the updater. Plain AlertDialogs so they work with touch and TV remote alike. */
class UpdateController(private val activity: AppCompatActivity) {
    private val manager = UpdateManager(activity)
    private var job: Job? = null
    private var dialog: AlertDialog? = null

    /** Set while the user is away granting the "install unknown apps" permission. */
    private var waitingForPermission: ReleaseInfo? = null

    val installedVersion: String get() = manager.installedVersion

    fun checkOnLaunch() {
        if (manager.isAutoCheckDue()) check(manual = false)
    }

    fun checkNow() {
        toast(activity.getString(R.string.update_checking))
        check(manual = true)
    }

    fun onResume() {
        val release = waitingForPermission ?: return
        waitingForPermission = null
        if (manager.canInstallPackages()) download(release)
    }

    fun destroy() {
        dialog?.dismiss()
        dialog = null
    }

    private fun check(manual: Boolean) {
        if (job?.isActive == true || dialog?.isShowing == true) return
        job = activity.lifecycleScope.launch {
            try {
                val release = manager.findUpdate()
                when {
                    release != null -> offer(release)
                    manual -> toast(activity.getString(R.string.update_current, manager.installedVersion))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Update check failed", error)
                if (manual) toast(activity.getString(R.string.update_check_failed))
            }
        }
    }

    private fun offer(release: ReleaseInfo) {
        if (activity.isFinishing) return
        dialog = AlertDialog.Builder(activity, R.style.WTubeDialog)
            .setTitle(activity.getString(R.string.update_available, release.version))
            .setMessage(release.notes.ifBlank { activity.getString(R.string.update_no_notes) })
            .setPositiveButton(R.string.update_now) { _, _ -> startUpdate(release) }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun startUpdate(release: ReleaseInfo) {
        if (manager.canInstallPackages()) {
            download(release)
            return
        }
        dialog = AlertDialog.Builder(activity, R.style.WTubeDialog)
            .setTitle(R.string.update_permission_title)
            .setMessage(R.string.update_permission_message)
            .setPositiveButton(R.string.update_open_settings) { _, _ ->
                try {
                    waitingForPermission = release
                    activity.startActivity(manager.installPermissionIntent())
                } catch (_: ActivityNotFoundException) {
                    waitingForPermission = null
                    toast(activity.getString(R.string.update_permission_manual))
                }
            }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    private fun download(release: ReleaseInfo) {
        if (job?.isActive == true) return
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            val side = (24 * resources.displayMetrics.density).toInt()
            setPadding(side, side / 2, side, 0)
        }
        dialog = AlertDialog.Builder(activity, R.style.WTubeDialog)
            .setTitle(activity.getString(R.string.update_downloading, release.version))
            .setView(progress)
            .setCancelable(false)
            .setNegativeButton(R.string.update_cancel) { _, _ -> job?.cancel() }
            .show()

        job = activity.lifecycleScope.launch {
            try {
                val apk = manager.download(release) { percent -> progress.post { progress.progress = percent } }
                dialog?.dismiss()
                activity.startActivity(manager.installIntent(apk))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Update failed", error)
                dialog?.dismiss()
                toast(
                    activity.getString(
                        if (error is UpdateRejectedException) R.string.update_rejected else R.string.update_download_failed
                    )
                )
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val TAG = "UpdateController"
    }
}
