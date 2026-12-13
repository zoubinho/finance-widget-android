package dev.marketwidget.data.http

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class HttpResult(val code: Int, val body: String, val retryAfterSec: Long? = null)

/** One GET. Implementations return any HTTP status as a result and throw only on network failure. */
fun interface HttpGet {
    suspend fun get(url: String): HttpResult
}

/** Plain `HttpURLConnection`: no extra dependency. Android adds and decodes gzip on its own. */
class UrlConnectionHttp(
    private val userAgent: String = BROWSER_USER_AGENT,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : HttpGet {
    override suspend fun get(url: String): HttpResult = runInterruptible(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "application/json, text/plain, */*")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.use { it.readCapped(MAX_BODY_BYTES) }.orEmpty()
            HttpResult(code, body, conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
        } finally {
            conn.disconnect()
        }
    }

    private fun InputStream.readCapped(max: Int): String {
        val bytes = readNBytes(max + 1)
        require(bytes.size <= max) { "response larger than $max bytes" }
        return String(bytes, Charsets.UTF_8)
    }

    companion object {
        /** The spec asks for a normal browser User-Agent. */
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16; Pixel Fold) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_BODY_BYTES = 4 * 1024 * 1024
    }
}

/**
 * Debug builds only: keeps the last raw response per endpoint in [dir], so real responses can be
 * pulled off a device or emulator and committed as parser fixtures. Records only while [dir]
 * exists, so it is opt-in.
 */
class RecordingHttp(private val delegate: HttpGet, private val dir: File) : HttpGet {
    override suspend fun get(url: String): HttpResult {
        val result = delegate.get(url)
        withContext(Dispatchers.IO) {
            if (!dir.isDirectory) return@withContext
            runCatching {
                val name = recordName(url)
                File(dir, "$name.json").writeText(result.body)
                File(dir, "$name.txt").writeText("GET $url\nHTTP ${result.code}\nretry-after: ${result.retryAfterSec}\n")
            }
        }
        return result
    }

    companion object {
        /** chart-AAPL-1d, chart-D05.SI-1y, spark, search, … Safe as a file name. */
        fun recordName(url: String): String {
            val path = url.substringBefore('?')
            val query = url.substringAfter('?', "")
            val range = Regex("(?:^|&)range=([^&]+)").find(query)?.groupValues?.get(1)
            val raw = when {
                "/v8/finance/chart/" in path ->
                    "chart-" + java.net.URLDecoder.decode(path.substringAfterLast('/'), "UTF-8") + "-" + (range ?: "na")
                "/finance/spark" in path -> "spark"
                "/finance/search" in path -> "search"
                else -> "other"
            }
            return raw.replace(Regex("[^A-Za-z0-9._=^-]"), "_")
        }
    }
}
