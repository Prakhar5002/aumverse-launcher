package com.prakhar.calmlauncher

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import java.util.Calendar

/**
 * Double-tap to lock. Android only lets a launcher turn the screen off through an accessibility
 * service. This one subscribes to a single rare event type and reads no screen content,
 * so it sits idle until the launcher asks it to lock.
 */
class LockService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    companion object {
        @Volatile private var instance: LockService? = null
        val isEnabled get() = instance != null
        fun lock(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
    }
}

/**
 * Notification dots. Disabled in the manifest by default; the launcher enables this component only
 * when the user turns dots on, so nothing is bound (and no battery is used) otherwise.
 * It keeps just a set of package names, and is woken only when a notification is posted/removed.
 */
class NotificationDots : NotificationListenerService() {
    override fun onListenerConnected() = update()
    override fun onListenerDisconnected() { publish(emptySet()) }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = update()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = update()

    private fun update() {
        val pkgs = try {
            activeNotifications.orEmpty()
                .filter { it.isClearable && !it.isOngoing }
                .map { it.packageName }
                .toSet()
        } catch (e: Exception) {
            emptySet()
        }
        publish(pkgs)
    }

    companion object {
        @Volatile var packages: Set<String> = emptySet()
            private set
        /** Set by the launcher only while it is on screen. */
        @Volatile var onChange: (() -> Unit)? = null
        private val main = Handler(Looper.getMainLooper())

        fun publish(p: Set<String>) {
            if (p == packages) return
            packages = p
            main.post { onChange?.invoke() }
        }
    }
}

/** Battery and screen time for the home screen. Read once each time home appears; nothing is polled. */
object HomeInfo {
    fun battery(context: Context): String {
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (bm.isCharging) "$pct% charging" else "$pct%"
    }

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    /** Foreground time today across all apps except this launcher, from the system's usage events. */
    fun screenTimeToday(context: Context): Long {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(start, now) ?: return 0
        val e = UsageEvents.Event()
        val resumedAt = HashMap<String, Long>()
        val seen = HashSet<String>()
        var total = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.packageName == context.packageName) continue
            val key = e.packageName + "/" + e.className
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> resumedAt[key] = e.timeStamp
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    // A pause with no resume today means it was opened before midnight.
                    val from = resumedAt.remove(key) ?: if (key !in seen) start else null
                    if (from != null) total += e.timeStamp - from
                }
            }
            seen += key
        }
        resumedAt.values.forEach { total += now - it }
        return total
    }

    fun formatDuration(ms: Long): String {
        val mins = ms / 60_000
        return if (mins < 60) "${mins}m" else "${mins / 60}h ${mins % 60}m"
    }
}
