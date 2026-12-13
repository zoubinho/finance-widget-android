package dev.marketwidget.data

import dev.marketwidget.model.Quote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class MarketHoursTest {
    private fun at(iso: String) = ZonedDateTime.parse(iso).toInstant().toEpochMilli()

    private fun quote(symbol: String, tz: String?, type: String?, fetchedAt: Long) =
        Quote(symbol = symbol, exchangeTimezone = tz, instrumentType = type, fetchedAtMillis = fetchedAt)

    private val nyFetchedMorning = quote("AAPL", "America/New_York", "EQUITY", at("2026-12-11T10:00-05:00[America/New_York]"))

    @Test
    fun `US equity refreshes in session and not overnight`() {
        assertTrue(MarketHours.shouldRefresh("AAPL", nyFetchedMorning, at("2026-12-11T11:00-05:00[America/New_York]")))
        val fetchedAfterClose = nyFetchedMorning.copy(fetchedAtMillis = at("2026-12-11T16:30-05:00[America/New_York]"))
        assertFalse(MarketHours.shouldRefresh("AAPL", fetchedAfterClose, at("2026-12-11T22:00-05:00[America/New_York]")))
    }

    @Test
    fun `one fetch after the close picks up the closing price`() {
        // Last fetched at 15:50, the device slept through the close: fetch once in the evening.
        val q = nyFetchedMorning.copy(fetchedAtMillis = at("2026-12-11T15:50-05:00[America/New_York]"))
        assertTrue(MarketHours.shouldRefresh("AAPL", q, at("2026-12-11T19:00-05:00[America/New_York]")))
        // Still inside the 20-minute grace after the close: keep fetching.
        assertTrue(MarketHours.shouldRefresh("AAPL", q, at("2026-12-11T16:10-05:00[America/New_York]")))
    }

    @Test
    fun `weekend skips equities once Friday's close is in`() {
        val friEvening = nyFetchedMorning.copy(fetchedAtMillis = at("2026-12-11T17:00-05:00[America/New_York]"))
        assertFalse(MarketHours.shouldRefresh("AAPL", friEvening, at("2026-12-12T12:00-05:00[America/New_York]")))
        assertFalse(MarketHours.shouldRefresh("AAPL", friEvening, at("2026-12-14T09:00-05:00[America/New_York]")))
        assertTrue(MarketHours.shouldRefresh("AAPL", friEvening, at("2026-12-14T09:26-05:00[America/New_York]")))
    }

    @Test
    fun `fx crypto and futures always refresh`() {
        val sat = at("2026-12-12T12:00Z")
        assertTrue(MarketHours.shouldRefresh("USDSGD=X", quote("USDSGD=X", "Europe/London", "CURRENCY", sat), sat))
        assertTrue(MarketHours.shouldRefresh("BTC-USD", quote("BTC-USD", "UTC", "CRYPTOCURRENCY", sat), sat))
        assertTrue(MarketHours.shouldRefresh("GC=F", quote("GC=F", "America/New_York", "FUTURE", sat), sat))
        assertTrue(MarketHours.isAlwaysOn("ETH-USD", null))
        assertFalse(MarketHours.isAlwaysOn("D05.SI", null))
    }

    @Test
    fun `unknown symbol or exchange refreshes`() {
        val now = at("2026-12-12T12:00Z")
        assertTrue(MarketHours.shouldRefresh("AAPL", null, now))
        assertTrue(MarketHours.shouldRefresh("X.XX", quote("X.XX", "Mars/Olympus", "EQUITY", now), now))
    }

    @Test
    fun `singapore and tokyo sessions in local time`() {
        assertEquals(true, MarketHours.isOpen("Asia/Singapore", at("2026-12-14T16:30+08:00[Asia/Singapore]")))
        assertEquals(false, MarketHours.isOpen("Asia/Singapore", at("2026-12-14T17:30+08:00[Asia/Singapore]")))
        assertEquals(true, MarketHours.isOpen("Asia/Tokyo", at("2026-12-14T15:25+09:00[Asia/Tokyo]")))
        assertEquals(null, MarketHours.isOpen("Nowhere/Land", 0))
    }

    @Test
    fun `stale means over 30 minutes old while the market trades`() {
        val open = at("2026-12-14T11:00-05:00[America/New_York]")    // Monday, NYSE open
        val closed = at("2026-12-14T20:00-05:00[America/New_York]")
        val q = quote("AAPL", "America/New_York", "EQUITY", open - 31 * 60_000)
        assertTrue(MarketHours.isStale("AAPL", q, open))
        assertFalse(MarketHours.isStale("AAPL", q.copy(fetchedAtMillis = open - 29 * 60_000), open))
        assertFalse(MarketHours.isStale("AAPL", q.copy(fetchedAtMillis = closed - 3 * 3600_000), closed))
        assertFalse(MarketHours.isStale("AAPL", null, open))
        val sat = at("2026-12-12T12:00Z")
        assertTrue(MarketHours.isStale("BTC-USD", quote("BTC-USD", "UTC", "CRYPTOCURRENCY", sat - 3600_000), sat))
    }
}
