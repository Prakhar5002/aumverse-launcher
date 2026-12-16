package com.prakhar.calmlauncher

/**
 * Pomodoro timer state, pure and immutable. Time is stored as an end timestamp while running
 * (so it stays right even if Focus is closed and reopened) and as the time left while paused.
 */
data class Pomodoro(val mode: Int = 0, val endAt: Long = 0L, val left: Long = DURATIONS[0]) {
    val running get() = endAt > 0L

    fun remaining(now: Long): Long = if (running) (endAt - now).coerceAtLeast(0L) else left
    fun start(now: Long) = if (running) this else copy(endAt = now + left)
    fun pause(now: Long) = if (!running) this else copy(endAt = 0L, left = remaining(now))
    fun reset() = copy(endAt = 0L, left = DURATIONS[mode])
    fun withMode(m: Int) = Pomodoro(m.coerceIn(DURATIONS.indices), 0L, DURATIONS[m.coerceIn(DURATIONS.indices)])
    fun finished(now: Long) = running && now >= endAt

    /** After a focus session comes a short break; after any break, focus again. Not started. */
    fun next() = withMode(if (mode == 0) 1 else 0)

    fun encode() = "$mode|$endAt|$left"

    companion object {
        val NAMES = listOf("Pomodoro", "Short Break", "Long Break")
        val DURATIONS = listOf(25 * 60_000L, 5 * 60_000L, 15 * 60_000L)

        fun decode(s: String?): Pomodoro {
            val p = s?.split('|') ?: return Pomodoro()
            if (p.size != 3) return Pomodoro()
            val mode = p[0].toIntOrNull()?.takeIf { it in DURATIONS.indices } ?: return Pomodoro()
            val end = p[1].toLongOrNull() ?: return Pomodoro()
            val left = p[2].toLongOrNull()?.takeIf { it >= 0 } ?: return Pomodoro()
            return Pomodoro(mode, end, left)
        }
    }
}
