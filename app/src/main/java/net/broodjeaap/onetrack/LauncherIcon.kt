package net.broodjeaap.onetrack

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ComponentEnabledSetting
import net.broodjeaap.onetrack.data.Parcel

/**
 * Opens the Eye (launcher alias LauncherActive) while any parcel is expected, else LauncherIdle.
 * Callers switch only while the app is out of sight: on some launchers a switch restarts the app.
 */
fun updateLauncherIcon(context: Context, parcels: List<Parcel>) {
    val active = parcels.any { it.expected }
    val pm = context.packageManager
    val idle = ComponentName(context, "$packageName.LauncherIdle")
    val awake = ComponentName(context, "$packageName.LauncherActive")
    val (on, off) = if (active) awake to idle else idle to awake
    val state = pm.getComponentEnabledSetting(on)
    // DEFAULT is the manifest state: idle enabled, active disabled.
    if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && !active)) return
    pm.setComponentEnabledSettings(
        listOf(
            ComponentEnabledSetting(on, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP),
            ComponentEnabledSetting(off, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP),
        )
    )
}

private val packageName = MainActivity::class.java.packageName
