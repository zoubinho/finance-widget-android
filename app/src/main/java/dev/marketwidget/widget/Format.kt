package dev.marketwidget.widget

import dev.marketwidget.model.ChartRange
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Text formatting for the widget. Any missing value renders as an em dash, never a crash. */
object Format {
    const val MISSING = "—"

    private fun decimalsFor(symbol: String, value: Double): Int = when {
        symbol.endsWith("=X") -> 4 // FX pairs
        abs(value) < 1.0 -> 4
        else -> 2
    }

    fun price(symbol: String, value: Double?, locale: Locale = Locale.getDefault()): String {
        if (value == null || value.isNaN()) return MISSING
        val d = decimalsFor(symbol, value)
        return NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = d
            maximumFractionDigits = d
            isGroupingUsed = true
        }.format(value)
    }

    fun change(symbol: String, value: Double?, locale: Locale = Locale.getDefault()): String {
        if (value == null || value.isNaN()) return MISSING
        val sign = if (value > 0) "+" else if (value < 0) "−" else ""
        return sign + price(symbol, abs(value), locale)
    }

    fun percent(value: Double?, locale: Locale = Locale.getDefault()): String {
        if (value == null || value.isNaN()) return MISSING
        val sign = if (value > 0) "+" else if (value < 0) "−" else ""
        val body = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(abs(value))
        return "$sign$body%"
    }

    fun volume(value: Long?, locale: Locale = Locale.getDefault()): String {
        if (value == null || value < 0) return MISSING
        val nf = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
        return when {
            value >= 1_000_000_000 -> nf.format(value / 1e9) + "B"
            value >= 1_000_000 -> nf.format(value / 1e6) + "M"
            value >= 1_000 -> nf.format(value / 1e3) + "K"
            else -> value.toString()
        }
    }

    /** Low–high range. Values of 1,000 or more drop their decimals so the stat fits its column. */
    fun range(symbol: String, low: Double?, high: Double?, locale: Locale = Locale.getDefault()): String {
        if (low == null || high == null) return MISSING
        return compact(symbol, low, locale) + "–" + compact(symbol, high, locale)
    }

    private fun compact(symbol: String, value: Double, locale: Locale): String {
        if (abs(value) < 1000) return price(symbol, value, locale)
        return NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 0 }.format(value)
    }

    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    /** "HH:mm" in device local time. */
    /** Time of a tapped chart point, in phone time: "14:35" (1D), "Tue 14:35" (5D), "Tue 10 Dec" (1M), "10 Dec 2025" (1Y). */
    fun probeTime(
        epochSec: Long,
        range: ChartRange,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val pattern = when (range) {
            ChartRange.D1 -> "HH:mm"
            ChartRange.D5 -> "EEE HH:mm"
            ChartRange.M1 -> "EEE d MMM"
            ChartRange.Y1 -> "d MMM yyyy"
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochSecond(epochSec).atZone(zone))
    }

    fun time(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        clock.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    /**
     * "HH:mm" in device local time when [epochMillis] is today, else with the weekday
     * ("Fri 16:00") within the last week, else the date ("12 Dec"). A closed market's price is
     * then never mistaken for today's.
     */
    fun asOf(
        epochMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val at = Instant.ofEpochMilli(epochMillis).atZone(zone)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(at.toLocalDate(), today)
        val pattern = when {
            days <= 0L -> "HH:mm"
            days < 7L -> "EEE HH:mm"
            else -> "d MMM"
        }
        return DateTimeFormatter.ofPattern(pattern, locale).format(at)
    }
}
