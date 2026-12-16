package com.prakhar.calmlauncher

import java.util.Calendar

/** Pure helper for the Focus screen's month calendar. */
object MonthGrid {
    /** Sunday-first weeks; 0 = blank cell. Always whole weeks. */
    fun cells(year: Int, month: Int): List<Int> {
        val c = Calendar.getInstance().apply { clear(); set(year, month - 1, 1) }
        val lead = c.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
        val days = c.getActualMaximum(Calendar.DAY_OF_MONTH)
        val out = ArrayList<Int>(42)
        repeat(lead) { out += 0 }
        for (d in 1..days) out += d
        while (out.size % 7 != 0) out += 0
        return out
    }
}
