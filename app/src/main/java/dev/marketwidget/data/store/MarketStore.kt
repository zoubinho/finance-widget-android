package dev.marketwidget.data.store

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/**
 * App-level storage: three typed DataStore files (watchlist, cache, settings), JSON-encoded with kotlinx.serialization. DataStore
 * writes atomically and survives reboots and app updates. The watchlist and the cache are separate
 * files so a cache write can never damage the watchlist.
 *
 * One instance per process (DataStore requires it): use [MarketRepository].
 */
class MarketStore(context: Context) {
    private val watchlistStore: DataStore<Watchlist> = DataStoreFactory.create(
        serializer = JsonSerializer(Watchlist.serializer(), Watchlist.Default),
        corruptionHandler = ReplaceFileCorruptionHandler { Watchlist.Default },
        produceFile = { context.dataStoreFile("watchlist.json") },
    )
    private val cacheStore: DataStore<MarketCache> = DataStoreFactory.create(
        serializer = JsonSerializer(MarketCache.serializer(), MarketCache()),
        corruptionHandler = ReplaceFileCorruptionHandler { MarketCache() },
        produceFile = { context.dataStoreFile("market_cache.json") },
    )

    private val settingsStore: DataStore<AppSettings> = DataStoreFactory.create(
        serializer = JsonSerializer(AppSettings.serializer(), AppSettings()),
        corruptionHandler = ReplaceFileCorruptionHandler { AppSettings() },
        produceFile = { context.dataStoreFile("settings.json") },
    )

    val snapshots: Flow<CacheSnapshot> =
        combine(watchlistStore.data, cacheStore.data) { w, c -> CacheSnapshot(w.symbols, c) }

    val settings: Flow<AppSettings> = settingsStore.data

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settingsStore.updateData { transform(it) }
    }

    suspend fun snapshot(): CacheSnapshot = snapshots.first()

    suspend fun watchlist(): List<String> = watchlistStore.data.first().symbols

    val watchlistFlow: Flow<List<String>> = watchlistStore.data.map { it.symbols }

    /** Atomic read-modify-write of the ordered watchlist; returns the stored result. */
    suspend fun updateWatchlist(transform: (List<String>) -> List<String>): List<String> =
        watchlistStore.updateData { Watchlist(transform(it.symbols)) }.symbols

    suspend fun updateCache(transform: (MarketCache) -> MarketCache) {
        cacheStore.updateData { transform(it) }
    }
}

private class JsonSerializer<T>(
    private val serializer: KSerializer<T>,
    override val defaultValue: T,
) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T = try {
        json.decodeFromString(serializer, input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("cannot read ${serializer.descriptor.serialName}", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("cannot read ${serializer.descriptor.serialName}", e)
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
    }

    private val json get() = storeJson
}

/** JSON settings for the stored files. coerceInputValues: an unknown enum value falls back to the default. */
internal val storeJson = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
