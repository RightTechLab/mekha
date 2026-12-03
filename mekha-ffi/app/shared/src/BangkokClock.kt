package com.mekha.app

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Now on the shop's clock (Bangkok, UTC+7). */
data class BangkokNow(val time: String, val dayLabel: String)

private val WEEKDAYS = listOf("พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์", "จันทร์", "อังคาร", "พุธ")

@OptIn(ExperimentalTime::class)
fun bangkokNow(): BangkokNow {
    val seconds = Clock.System.now().epochSeconds + 7 * 3600
    val days = seconds.floorDiv(86_400L)
    val rest = seconds.mod(86_400L)
    // Civil date from days since 1970-01-01 (Howard Hinnant), same as mekha-core's date.rs.
    val z = days + 719_468
    val era = z.floorDiv(146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if (mp < 10) mp + 3 else mp - 9
    val weekday = WEEKDAYS[days.mod(7L).toInt()]
    fun two(n: Long) = n.toString().padStart(2, '0')
    return BangkokNow(time = "${two(rest / 3600)}:${two(rest % 3600 / 60)}", dayLabel = "${two(d)}/${two(m)} · $weekday")
}
