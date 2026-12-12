package dev.marketwidget.data

import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.Quote
import dev.marketwidget.model.QuoteWithSeries
import dev.marketwidget.model.SymbolMatch

/**
 * Network-facing market data source. v1 will be Yahoo; a paid provider can replace it later.
 * Only workers and the config screen call this. The widget never does: it renders from
 * [WidgetDataSource], which is local-only.
 */
interface QuoteProvider {
    suspend fun quote(symbol: String, range: ChartRange): QuoteWithSeries
    suspend fun quotes(symbols: List<String>): List<Quote> // list rows, no series needed
    suspend fun search(query: String): List<SymbolMatch>
}
