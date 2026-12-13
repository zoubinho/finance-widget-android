package dev.marketwidget.data

/** Failures a [QuoteProvider] reports on purpose. Network failures stay plain `IOException`s. */
sealed class MarketDataException(message: String) : Exception(message)

/** HTTP 429. [retryAfterSec] is the server's Retry-After header, when it sends one. */
class RateLimitedException(val retryAfterSec: Long?) :
    MarketDataException("Rate limited by the data source (HTTP 429)")

/** The provider says the symbol does not exist or has no data (delisted, typo). */
class SymbolNotFoundException(val symbol: String, detail: String?) :
    MarketDataException("$symbol: ${detail ?: "not found"}")

class HttpStatusException(val code: Int, endpoint: String) :
    MarketDataException("HTTP $code from $endpoint")

/** The response arrived but did not have the expected shape. */
class BadResponseException(detail: String) : MarketDataException("Unexpected response: $detail")
