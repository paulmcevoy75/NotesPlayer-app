package com.clickwheel.app.data

import android.content.Context

/**
 * When the small tip card may show: after music was really listened to on five different days, then again two weeks
 * after each "Maybe later", and never again after "Leave a tip" or "Don't ask again". Kept on the phone only.
 */
data class TipTimes(val days: Int = 0, val lastDay: Long = 0, val notBefore: Long = 0, val off: Boolean = false) {
    fun usedOn(day: Long) = if (day == lastDay) this else copy(days = days + 1, lastDay = day)
    fun due(today: Long) = !off && days >= DAYS && today >= notBefore
    fun later(today: Long) = copy(notBefore = today + WAIT)

    companion object { const val DAYS = 5; const val WAIT = 14L }
}

class Tips(context: Context) {
    private val sp = context.getSharedPreferences("clickwheel", Context.MODE_PRIVATE)
    private var t = TipTimes(sp.getInt("tipDays", 0), sp.getLong("tipLastDay", 0), sp.getLong("tipNotBefore", 0), sp.getBoolean("tipOff", false))
    private fun today() = java.time.LocalDate.now().toEpochDay()

    private fun save(n: TipTimes) {
        if (n == t) return
        t = n
        sp.edit().putInt("tipDays", n.days).putLong("tipLastDay", n.lastDay).putLong("tipNotBefore", n.notBefore).putBoolean("tipOff", n.off).apply()
    }

    /** A song was listened to. */
    fun used() = save(t.usedOn(today()))
    fun due() = t.due(today())
    fun later() = save(t.later(today()))
    fun off() = save(t.copy(off = true))

    companion object {
        val AMOUNTS = listOf(5, 10, 20)
        fun link(amount: Int?) = "https://paypal.me/paulmcevoyguitars" + (amount?.let { "/${it}USD" } ?: "")
    }
}
