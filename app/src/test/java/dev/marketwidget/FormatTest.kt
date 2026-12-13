package dev.marketwidget

import dev.marketwidget.widget.Format
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatTest {
    private val us = Locale.US

    @Test
    fun `missing values render as a dash`() {
        assertEquals("—", Format.price("AAPL", null, us))
        assertEquals("—", Format.price("AAPL", Double.NaN, us))
        assertEquals("—", Format.change("AAPL", null, us))
        assertEquals("—", Format.percent(null, us))
        assertEquals("—", Format.volume(null, us))
        assertEquals("—", Format.range("AAPL", 1.0, null, us))
    }

    @Test
    fun `prices use symbol-aware decimals`() {
        assertEquals("261.35", Format.price("AAPL", 261.35, us))
        assertEquals("97,420.15", Format.price("BTC-USD", 97420.15, us))
        assertEquals("1.3456", Format.price("USDSGD=X", 1.34561, us))
        assertEquals("0.4321", Format.price("XYZ", 0.43212, us))
    }

    @Test
    fun `changes carry a sign`() {
        assertEquals("+2.45", Format.change("AAPL", 2.45, us))
        assertEquals("−8.50", Format.change("MC.PA", -8.5, us))
        assertEquals("+0.95%", Format.percent(0.9463, us))
        assertEquals("−1.31%", Format.percent(-1.306, us))
        assertEquals("0.00%", Format.percent(0.0, us))
    }

    @Test
    fun `ranges and volume are compact`() {
        assertEquals("258.10–262.40", Format.range("AAPL", 258.1, 262.4, us))
        assertEquals("6,770–6,831", Format.range("^GSPC", 6770.12, 6830.55, us))
        assertEquals("48.2M", Format.volume(48_200_000, us))
        assertEquals("2.9B", Format.volume(2_930_000_000, us))
        assertEquals("412K", Format.volume(412_000, us))
        assertEquals("950", Format.volume(950, us))
    }

    @Test
    fun `as-of shows the weekday for an earlier session`() {
        val sgt = java.time.ZoneId.of("Asia/Singapore")
        fun t(iso: String) = java.time.ZonedDateTime.parse(iso).toInstant().toEpochMilli()
        val now = t("2026-12-13T10:00+08:00[Asia/Singapore]") // a Sunday
        assertEquals("09:41", Format.asOf(t("2026-12-13T09:41+08:00[Asia/Singapore]"), now, sgt, us))
        // NYSE close on Friday is Saturday 05:00 in Singapore.
        assertEquals("Sat 05:00", Format.asOf(t("2026-12-11T16:00-05:00[America/New_York]"), now, sgt, us))
        assertEquals("1 Dec", Format.asOf(t("2026-12-01T17:00+08:00[Asia/Singapore]"), now, sgt, us))
    }
}
