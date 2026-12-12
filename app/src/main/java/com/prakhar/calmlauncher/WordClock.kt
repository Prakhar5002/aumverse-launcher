package com.prakhar.calmlauncher

/** "9:41" → "nine\nforty-one", "9:00" → "nine\no'clock", "9:05" → "nine\noh five". */
object WordClock {
    private val ones = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty")

    private fun number(n: Int): String =
        if (n < 20) ones[n] else tens[n / 10] + if (n % 10 == 0) "" else "-" + ones[n % 10]

    fun format(hour24: Int, minute: Int, is24h: Boolean): String {
        val h = if (is24h) hour24 else (hour24 % 12).let { if (it == 0) 12 else it }
        val hourWord = if (is24h && h == 0) "midnight" else number(h)
        val minWord = when {
            minute == 0 -> "o'clock"
            minute < 10 -> "oh " + ones[minute]
            else -> number(minute)
        }
        return "$hourWord\n$minWord"
    }
}
