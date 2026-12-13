package dev.marketwidget.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import dev.marketwidget.data.store.AppSettings
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.data.store.Watchlist
import dev.marketwidget.data.store.storeJson
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.WidgetKeys
import dev.marketwidget.widget.rangeOr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchlistEditsTest {
    private val list = listOf("^GSPC", "AAPL", "D05.SI", "USDSGD=X")

    @Test
    fun `every symbol convention in the spec is accepted, typed in any case`() {
        val spec = listOf("AAPL", "D05.SI", "0700.HK", "7203.T", "MC.PA", "^GSPC", "^STI", "USDSGD=X", "BTC-USD", "GC=F")
        for (s in spec) assertEquals(s, Symbols.normalize(s.lowercase()))
        assertEquals("D05.SI", Symbols.normalize("  d05.si "))
        assertEquals("M&M.NS", Symbols.normalize("m&m.ns"))
    }

    @Test
    fun `names, blanks and junk are not symbols`() {
        for (s in listOf("", "  ", "dbs group", "AAPL;DROP", ".SI", "^", "A".repeat(21), "€URO")) {
            assertNull("'$s'", Symbols.normalize(s))
        }
    }

    @Test
    fun `add appends, refuses duplicates and caps the list`() {
        assertEquals(list + "7203.T" to AddResult.ADDED, WatchlistEdits.add(list, "7203.t"))
        assertEquals(list to AddResult.ALREADY_THERE, WatchlistEdits.add(list, "aapl"))
        assertEquals(list to AddResult.INVALID, WatchlistEdits.add(list, "not a symbol"))
        val full = (1..Symbols.MAX_WATCHLIST).map { "S$it" }
        assertEquals(full to AddResult.FULL, WatchlistEdits.add(full, "AAPL"))
    }

    @Test
    fun `remove and undo put the symbol back where it was`() {
        val removed = WatchlistEdits.remove(list, "D05.SI")
        assertEquals(listOf("^GSPC", "AAPL", "USDSGD=X"), removed)
        assertEquals(list, WatchlistEdits.insert(removed, "D05.SI", 2))
        // Undo after the list shrank further: clamped, never out of bounds, never a duplicate.
        assertEquals(listOf("AAPL", "D05.SI"), WatchlistEdits.insert(listOf("AAPL"), "D05.SI", 9))
        assertEquals(list, WatchlistEdits.insert(list, "AAPL", 0))
    }

    @Test
    fun `move takes the target's place in both directions`() {
        assertEquals(listOf("AAPL", "D05.SI", "^GSPC", "USDSGD=X"), WatchlistEdits.move(list, "^GSPC", "D05.SI"))
        assertEquals(listOf("USDSGD=X", "^GSPC", "AAPL", "D05.SI"), WatchlistEdits.move(list, "USDSGD=X", "^GSPC"))
        assertEquals(list, WatchlistEdits.move(list, "AAPL", "AAPL"))
        assertEquals(list, WatchlistEdits.move(list, "GONE", "AAPL"))
    }

    @Test
    fun `a dragged order is stored only if the list still has the same symbols`() {
        val dragged = list.reversed()
        assertEquals(dragged, WatchlistEdits.reorder(list, dragged))
        assertEquals(list, WatchlistEdits.reorder(list, dragged.drop(1)))
        assertEquals(list, WatchlistEdits.reorder(list, dragged.drop(1) + "NEW"))
    }

    @Test
    fun `the default watchlist is valid and within the cap`() {
        val default = Watchlist.Default.symbols
        assertEquals(default, default.mapNotNull(Symbols::normalize))
        assertEquals(default.size, default.toSet().size)
        assert(default.size <= Symbols.MAX_WATCHLIST)
    }

    @Test
    fun `a widget follows the default range until its chips are tapped`() {
        val untouched = mutablePreferencesOf()
        assertEquals(ChartRange.M1, untouched.rangeOr(ChartRange.M1))
        val tapped = mutablePreferencesOf(WidgetKeys.Range to ChartRange.Y1.name)
        assertEquals(ChartRange.Y1, tapped.rangeOr(ChartRange.M1))
    }

    @Test
    fun `settings from earlier versions load with the default range`() {
        val phase3 = storeJson.decodeFromString(AppSettings.serializer(), """{"theme":"DARK"}""")
        assertEquals(AppSettings(theme = ThemeMode.DARK, defaultRange = ChartRange.D1), phase3)
        val bogus = storeJson.decodeFromString(AppSettings.serializer(), """{"defaultRange":"Y5"}""")
        assertEquals(ChartRange.D1, bogus.defaultRange)
        val saved = storeJson.encodeToString(AppSettings.serializer(), AppSettings(defaultRange = ChartRange.D5))
        assertEquals(ChartRange.D5, storeJson.decodeFromString(AppSettings.serializer(), saved).defaultRange)
    }
}
