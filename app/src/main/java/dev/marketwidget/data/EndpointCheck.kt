package dev.marketwidget.data

import dev.marketwidget.data.yahoo.YahooQuoteProvider
import dev.marketwidget.model.ChartRange
import kotlinx.coroutines.CancellationException

/**
 * Calls each Yahoo endpoint the app uses once and reports what came back, so a phone (or the CI
 * emulator) shows whether the data source works from its network. In debug builds the raw
 * responses are also kept for parser fixtures (see `RecordingHttp`).
 */
object EndpointCheck {
    const val DONE_MARKER = "Endpoint check finished"

    suspend fun run(provider: YahooQuoteProvider, report: (String) -> Unit) {
        check(report, "chart 1D AAPL") {
            val r = provider.quote("AAPL", ChartRange.D1)
            "OK · ${r.series.points.size} points · price ${r.quote.price ?: "—"} · prev ${r.quote.previousClose ?: "—"}"
        }
        check(report, "chart 1Y AAPL") {
            val r = provider.quote("AAPL", ChartRange.Y1)
            "OK · ${r.series.points.size} points"
        }
        check(report, "spark ^GSPC,D05.SI,BTC-USD") {
            val r = provider.sparkQuotes(listOf("^GSPC", "D05.SI", "BTC-USD"))
            "OK · ${r.size}/3 quotes"
        }
        check(report, "search \"dbs\"") {
            val r = provider.search("dbs")
            "OK · ${r.size} matches · first ${r.firstOrNull()?.symbol ?: "—"}"
        }
        check(report, "chart unknown symbol") {
            try {
                provider.quote("NOTAREALSYMBOLX", ChartRange.D1)
                "unexpected: returned data"
            } catch (e: SymbolNotFoundException) {
                "OK · reported as not found (${e.message})"
            }
        }
        report(DONE_MARKER)
    }

    private suspend fun check(report: (String) -> Unit, name: String, block: suspend () -> String) {
        val line = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "FAILED · ${YahooQuoteProvider.describe(e)}"
        }
        report("$name: $line")
    }
}
