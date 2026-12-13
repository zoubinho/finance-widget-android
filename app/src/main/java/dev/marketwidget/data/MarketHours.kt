package dev.marketwidget.data

import dev.marketwidget.model.Quote
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Simple weekday/hours table keyed by Yahoo's `exchangeTimezoneName`, used to skip background
 * refreshes of closed markets. No holidays: on a holiday the periodic refresh just fetches an
 * unchanged price.
 */
object MarketHours {
    data class Session(val open: LocalTime, val close: LocalTime)

    private fun s(open: String, close: String) = Session(LocalTime.parse(open), LocalTime.parse(close))

    /** Regular sessions in exchange-local time, Monday to Friday. Lunch breaks are ignored. */
    private val sessions: Map<String, Session> = mapOf(
        "America/New_York" to s("09:30", "16:00"),
        "America/Chicago" to s("08:30", "15:00"),
        "America/Toronto" to s("09:30", "16:00"),
        "America/Sao_Paulo" to s("10:00", "17:00"),
        "Europe/London" to s("08:00", "16:30"),
        "Europe/Paris" to s("09:00", "17:30"),
        "Europe/Berlin" to s("09:00", "17:30"),
        "Europe/Amsterdam" to s("09:00", "17:30"),
        "Europe/Brussels" to s("09:00", "17:30"),
        "Europe/Madrid" to s("09:00", "17:30"),
        "Europe/Rome" to s("09:00", "17:30"),
        "Europe/Zurich" to s("09:00", "17:30"),
        "Europe/Stockholm" to s("09:00", "17:30"),
        "Asia/Singapore" to s("09:00", "17:00"),
        "Asia/Hong_Kong" to s("09:30", "16:00"),
        "Asia/Tokyo" to s("09:00", "15:30"),
        "Asia/Shanghai" to s("09:30", "15:00"),
        "Asia/Seoul" to s("09:00", "15:30"),
        "Asia/Taipei" to s("09:00", "13:30"),
        "Asia/Kolkata" to s("09:15", "15:30"),
        "Australia/Sydney" to s("10:00", "16:00"),
    )

    /** Fetch a little before the open, and keep fetching after the close for delayed feeds. */
    private const val LEAD_MINUTES = 5L
    const val GRACE_MINUTES = 20L

    private val crypto = Regex("^[A-Z0-9]{2,10}-(USD|USDT|EUR|GBP|SGD|JPY|BTC|ETH)$")

    /** FX, crypto and futures trade (nearly) around the clock: always refresh them. */
    fun isAlwaysOn(symbol: String, instrumentType: String?): Boolean = when (instrumentType) {
        "CURRENCY", "CRYPTOCURRENCY", "FUTURE" -> true
        null -> symbol.endsWith("=X") || symbol.endsWith("=F") || crypto.matches(symbol)
        else -> false
    }

    fun sessionFor(timezone: String?): Pair<ZoneId, Session>? {
        val zone = timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
        val session = sessions[zone.id] ?: return null
        return zone to session
    }

    /** True while the exchange is in its regular session (with the lead and grace margins). */
    fun isOpen(timezone: String?, nowMillis: Long): Boolean? {
        val (zone, session) = sessionFor(timezone) ?: return null
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        return inSession(now, session)
    }

    private fun inSession(now: ZonedDateTime, session: Session): Boolean {
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        val t = now.toLocalTime()
        return !t.isBefore(session.open.minusMinutes(LEAD_MINUTES)) && t.isBefore(session.close.plusMinutes(GRACE_MINUTES))
    }

    /** End (close + grace) of the most recent weekday session that has finished before [now]. */
    internal fun lastSessionEnd(now: ZonedDateTime, session: Session): ZonedDateTime {
        var day = now.toLocalDate()
        while (true) {
            val end = day.atTime(session.close).plusMinutes(GRACE_MINUTES).atZone(now.zone)
            val weekday = day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY
            if (weekday && !end.isAfter(now)) return end
            day = day.minusDays(1)
        }
    }

    /** The spec's staleness threshold: data older than this during market hours is greyed out. */
    const val STALE_AFTER_MS = 30 * 60_000L

    /**
     * True when [quote] was last fetched more than 30 minutes ago while its market is trading
     * (always, for FX, crypto and futures; unknown exchanges count as trading).
     */
    fun isStale(symbol: String, quote: Quote?, nowMillis: Long): Boolean {
        if (quote == null || nowMillis - quote.fetchedAtMillis <= STALE_AFTER_MS) return false
        if (isAlwaysOn(symbol, quote.instrumentType)) return true
        return isOpen(quote.exchangeTimezone, nowMillis) ?: true
    }

    /**
     * Whether a background refresh should fetch [symbol]: always if we know nothing about it or it
     * trades around the clock; during its session; and once after the session ends, to pick up
     * the closing price.
     */
    fun shouldRefresh(symbol: String, cached: Quote?, nowMillis: Long): Boolean {
        if (cached == null) return true
        if (isAlwaysOn(symbol, cached.instrumentType)) return true
        val (zone, session) = sessionFor(cached.exchangeTimezone) ?: return true
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        if (inSession(now, session)) return true
        return cached.fetchedAtMillis < lastSessionEnd(now, session).toInstant().toEpochMilli()
    }
}
