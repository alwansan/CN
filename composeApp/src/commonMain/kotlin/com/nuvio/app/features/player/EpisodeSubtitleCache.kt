package com.nuvio.app.features.player

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val LocalEpisodeSubtitles = staticCompositionLocalOf { EpisodeSubtitleCache() }

/** Owned by the episode, not by the decoder or the currently selected track. */
internal class EpisodeSubtitleCache {
    private data class Key(val url: String, val headers: Map<String, String>)
    private val entries = linkedMapOf<Key, String>()
    private val lock = Mutex()

    suspend fun load(url: String, headers: Map<String, String>, fetch: suspend () -> String): String {
        val key = Key(url, headers.toMap())
        lock.withLock { entries[key] }?.let { return it }
        repeat(3) { attempt ->
            try {
                val body = fetch().removePrefix("\uFEFF")
                val start = body.trimStart().take(128)
                require(start.isNotEmpty() && !start.startsWith("<html", true) &&
                    !start.startsWith("<!doctype html", true) && !start.startsWith("{\""))
                val timed = "-->" in body || body.contains("Dialogue:", ignoreCase = true) ||
                    body.contains("<tt", ignoreCase = true)
                if (timed && body.length <= 4_000_000) lock.withLock {
                    entries[key] = body
                    while (entries.size > 6 || entries.values.sumOf { it.length } > 6_000_000) {
                        entries.remove(entries.keys.first())
                    }
                }
                return body
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (attempt == 2) throw error
                delay(300L shl attempt)
            }
        }
        error("Subtitle unavailable")
    }
}
