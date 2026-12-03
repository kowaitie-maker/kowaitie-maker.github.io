package io.github.kowaitiemaker.filesaver

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * The app's place in "Open with". That entry is a separate component (the OpenWith alias in the manifest)
 * so the user can switch it off and keep only "Share".
 */
object OpenWith {

    private const val ALIAS = "io.github.kowaitiemaker.filesaver.OpenWith"

    private fun alias(context: Context) = ComponentName(context, ALIAS)

    /** Both ways this app can show up as a viewer, to leave it out when handing a file to another app. */
    fun ownViewers(context: Context): Array<ComponentName> =
        arrayOf(ComponentName(context, SaveActivity::class.java), alias(context))

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(alias(context)) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    fun setEnabled(context: Context, enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(alias(context), state, PackageManager.DONT_KILL_APP)
        clearDefaults(context)
    }

    /**
     * Forgets any "Always" choice that made this app the default for a file type (an app may clear its own),
     * so tapping an mp3 or a photo goes back to the phone's player or viewer, or asks again.
     */
    @Suppress("DEPRECATION")
    fun clearDefaults(context: Context) {
        runCatching { context.packageManager.clearPackagePreferredActivities(context.packageName) }
    }

    /** Opens [uri] in another app, never this one. Returns false when nothing could be started. */
    fun openElsewhere(activity: Activity, uri: Uri, mime: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(view, activity.getString(R.string.open_with))
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ownViewers(activity))
        return try {
            activity.startActivity(chooser)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }
}
