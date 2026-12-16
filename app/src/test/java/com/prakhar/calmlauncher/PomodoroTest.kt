package com.prakhar.calmlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PomodoroTest {
    private val min = 60_000L

    @Test
    fun startPauseResumeKeepsRemainingTime() {
        var p = Pomodoro()
        assertEquals(25 * min, p.remaining(0))
        p = p.start(1_000)
        assertTrue(p.running)
        assertEquals(25 * min - 10_000, p.remaining(11_000))
        p = p.pause(11_000)
        assertFalse(p.running)
        assertEquals(25 * min - 10_000, p.remaining(999_999)) // paused: time stands still
        p = p.start(100_000)
        assertEquals(25 * min - 10_000 - 5_000, p.remaining(105_000))
    }

    @Test
    fun modesAndReset() {
        val s = Pomodoro().withMode(1)
        assertEquals(5 * min, s.remaining(0))
        assertEquals(15 * min, Pomodoro().withMode(2).remaining(0))
        assertEquals(5 * min, s.start(0).reset().remaining(60_000))
        assertFalse(s.start(0).reset().running)
    }

    @Test
    fun finishingMovesToTheNextSession() {
        val p = Pomodoro().start(0)
        assertFalse(p.finished(25 * min - 1))
        assertTrue(p.finished(25 * min))
        assertEquals(0L, p.remaining(30 * min))
        val next = p.next()
        assertEquals(1, next.mode)          // focus → short break
        assertFalse(next.running)
        assertEquals(0, next.next().mode)   // break → focus
    }

    @Test
    fun encodeRoundTripAndGarbage() {
        val p = Pomodoro().withMode(2).start(5_000)
        assertEquals(p, Pomodoro.decode(p.encode()))
        assertEquals(Pomodoro(), Pomodoro.decode("nonsense"))
        assertEquals(Pomodoro(), Pomodoro.decode(null))
        assertEquals(Pomodoro(), Pomodoro.decode("9|0|5"))
    }
}
