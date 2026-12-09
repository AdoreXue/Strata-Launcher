package io.github.adorexue.strata.launcher.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Storage access the launcher needs to read the Minecraft instance that Strata stages in shared
 * storage. Android 11 replaced the legacy storage permissions with the "all files access" toggle,
 * so both paths are handled here and the screen offers whichever one applies.
 */
object StorageAccess {

    /** True when [context] can read the instance directory under shared storage. */
    fun isGranted(context: Context): Boolean =
        if (usesAllFilesAccess()) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }

    /** Android 11 (API 30) and newer gate shared storage behind MANAGE_EXTERNAL_STORAGE. */
    fun usesAllFilesAccess(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Runtime permissions for API 26..29, where all-files access does not exist yet. */
    fun legacyPermissions(): Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    /**
     * Opens the system "all files access" screen, falling back to the app-wide list and finally to
     * the app details page. Returns false when nothing could be opened.
     */
    fun openAllFilesAccessSettings(context: Context): Boolean {
        val packageUri = Uri.parse("package:" + context.packageName)
        val appScreen = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
        if (start(context, appScreen)) return true
        val listScreen = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        if (start(context, listScreen)) return true
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        return start(context, details)
    }

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
}
