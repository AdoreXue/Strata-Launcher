package com.strata.launcher.ui.common

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.strata.launcher.R
import com.strata.launcher.core.log.LaunchTrace
import java.io.File

/**
 * Hands the newest launch trace to whatever the user picks in the share sheet.
 *
 * The file lives in the app's private storage, so it travels through the FileProvider declared in the
 * manifest; nothing else of ours is exposed.
 */
object LaunchLogSharer {

    private const val AUTHORITY_SUFFIX = ".fileprovider"

    /** Returns true when the share sheet was opened, false when there is nothing to share. */
    fun share(context: Context, trace: LaunchTrace): Boolean {
        val file = trace.exportFile() ?: return false
        val uri = runCatching {
            FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        }.getOrNull() ?: return false

        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.settings_trace_export_title))
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            true
        } catch (error: ActivityNotFoundException) {
            false
        }
    }

    /** Convenience for the "nothing to share yet" message. */
    fun hasLogs(trace: LaunchTrace): Boolean = trace.exportFile() != null

    /** Kept for callers that want the raw file, e.g. to show its name in a toast. */
    fun latestFile(trace: LaunchTrace): File? = trace.exportFile()
}
