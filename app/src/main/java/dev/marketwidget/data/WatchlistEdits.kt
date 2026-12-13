package dev.marketwidget.data

import java.util.Locale

/** Yahoo symbol conventions, for manual entry in the add-symbol flow. */
object Symbols {
    /**
     * Upper bound for the watchlist. Every symbol costs a request when spark is unavailable, and
     * Yahoo rate-limits; past a screenful the widget list stops being glanceable anyway.
     */
    const val MAX_WATCHLIST = 30

    // AAPL, D05.SI, 0700.HK, 7203.T, MC.PA, ^GSPC, ^STI, USDSGD=X, BTC-USD, GC=F, M&M.NS
    private val PATTERN = Regex("""^\^?[A-Z0-9][A-Z0-9.\-=&]{0,19}$""")

    /** Trimmed and upper-cased if it looks like a Yahoo symbol, else null. */
    fun normalize(raw: String): String? {
        val s = raw.trim().uppercase(Locale.ROOT)
        return s.takeIf { PATTERN.matches(it) }
    }

    const val SUFFIX_HELP =
        "Yahoo symbols: AAPL (US) · D05.SI Singapore · 0700.HK Hong Kong · 7203.T Tokyo · " +
            "MC.PA Paris · ^GSPC indices · USDSGD=X currencies · BTC-USD crypto · GC=F futures"
}

enum class AddResult { ADDED, ALREADY_THERE, FULL, INVALID }

/** Pure watchlist edits. Order matters: the widget shows the list in this order. */
object WatchlistEdits {
    fun add(list: List<String>, raw: String): Pair<List<String>, AddResult> {
        val symbol = Symbols.normalize(raw) ?: return list to AddResult.INVALID
        return when {
            symbol in list -> list to AddResult.ALREADY_THERE
            list.size >= Symbols.MAX_WATCHLIST -> list to AddResult.FULL
            else -> (list + symbol) to AddResult.ADDED
        }
    }

    fun remove(list: List<String>, symbol: String): List<String> = list - symbol

    /** Put [symbol] back at [index] (undo of a remove), clamped to the list; no duplicates. */
    fun insert(list: List<String>, symbol: String, index: Int): List<String> {
        if (symbol in list || list.size >= Symbols.MAX_WATCHLIST) return list
        return list.toMutableList().apply { add(index.coerceIn(0, size), symbol) }
    }

    /** Move [symbol] to the position [target] holds now. Unknown symbols leave the list as is. */
    fun move(list: List<String>, symbol: String, target: String): List<String> {
        val from = list.indexOf(symbol)
        val to = list.indexOf(target)
        if (from < 0 || to < 0 || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    /**
     * The order the user dragged into, if it still holds the same symbols as the stored list;
     * otherwise (the list changed meanwhile) keep the stored one.
     */
    fun reorder(stored: List<String>, wanted: List<String>): List<String> =
        if (stored.size == wanted.size && stored.toSet() == wanted.toSet()) wanted else stored
}
