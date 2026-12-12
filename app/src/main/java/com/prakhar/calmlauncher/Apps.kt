package com.prakhar.calmlauncher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.text.Collator

/** One launchable app. Only the label is read; icons are never loaded (saves memory and CPU). */
data class AppEntry(
    val key: String,            // "pkg/cls#userSerial", stable id used in prefs
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
) {
    val isMainUser: Boolean get() = user == Process.myUserHandle()
}

class AppRepo(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)

    /** Reads the installed launchable apps. Called only on start and after a package change event. */
    fun load(): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val me = Process.myUserHandle()
        return userManager.userProfiles.flatMap { user ->
            val serial = userManager.getSerialNumberForUser(user)
            launcherApps.getActivityList(null, user).map { info ->
                val cn = info.componentName
                val base = info.label.toString().trim()
                AppEntry(
                    key = "${cn.flattenToShortString()}#$serial",
                    label = if (user == me) base else "$base (work)",
                    component = cn,
                    user = user,
                )
            }
        }
            .filter { it.component.packageName != context.packageName }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}
