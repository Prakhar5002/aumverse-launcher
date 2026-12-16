package com.prakhar.calmlauncher

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast

/**
 * Pomodoro end alert even when Focus isn't on screen (screen asleep, another app open).
 * Whoever notices the end first — this alarm or the open Focus screen — advances the timer and alerts, once.
 */
class PomodoroAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        val p = Pomodoro.decode(prefs.focusPomodoro)
        if (!p.finished(System.currentTimeMillis())) return // paused/reset/already handled
        prefs.focusPomodoro = p.next().encode()
        alert(context, p.mode == 0)
    }

    companion object {
        private var chime: android.media.Ringtone? = null

        private fun pending(ctx: Context) = PendingIntent.getBroadcast(
            ctx, 7303, Intent(ctx, PomodoroAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Arm an alarm for a running timer's end; cancel it otherwise. Inexact (no special permission), within a minute or so. */
        fun schedule(ctx: Context, p: Pomodoro) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            try {
                if (p.running) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, p.endAt, pending(ctx)) else am.cancel(pending(ctx))
            } catch (e: Exception) {}
        }

        /** Buzz + chime + a short message. */
        fun alert(ctx: Context, wasFocus: Boolean) {
            try {
                // Marked as an alarm: Android drops plain vibration from apps that aren't on screen.
                ctx.getSystemService(Vibrator::class.java)?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 500), -1),
                    android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM),
                )
            } catch (e: Exception) {}
            // Kept in a field so it isn't cut short once the receiver returns.
            try { chime = RingtoneManager.getRingtone(ctx.applicationContext, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.also { it.play() } } catch (e: Exception) {}
            Toast.makeText(ctx, if (wasFocus) "Focus session done · time for a break" else "Break over · ready to focus", Toast.LENGTH_LONG).show()
        }
    }
}
