package com.nuvio.app.core.storage

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.serialization.json.Json
import org.json.JSONObject

/** Project CP's library and play history into the initial CN profile. Keep other CP sections intact. */
internal object CpAccountProjection {
    private val json = Json { encodeDefaults = true }
    private val numeric = Regex("[1-9][0-9]*")
    private const val prefix = "alwan.cinemana:"

    fun preferences(account: CpLocalAccount, xml: (String, String) -> ByteArray): Map<String, ByteArray> = buildMap {
        val library = (account.lists[CpLocalAccount.Section.FAVORITE].orEmpty() +
            account.lists[CpLocalAccount.Section.WATCH_LATER].orEmpty()).filter { it.id.matches(numeric) }
            .distinctBy { it.id }.map { row ->
                val metadata = Metadata(row)
                LibraryItem(prefix + row.id, metadata.type, metadata.title, poster = metadata.poster, savedAtEpochMs = 0)
            }
        if (library.isNotEmpty()) {
            put("nuvio_library", xml("library_payload_1", json.encodeToString(StoredLibraryPayload.serializer(), StoredLibraryPayload(library))))
        }
        val watched = account.lists[CpLocalAccount.Section.WATCHED].orEmpty().filter { it.id.matches(numeric) }
            .map { row ->
                val metadata = Metadata(row)
                WatchedItem(
                    id = metadata.parentId, type = metadata.type, name = metadata.title, poster = metadata.poster,
                    season = metadata.season, episode = metadata.episode,
                    videoId = prefix + row.id, markedAtEpochMs = 0,
                )
            }
        if (watched.isNotEmpty()) {
            put("nuvio_watched", xml("watched_payload_1", json.encodeToString(StoredWatchedPayload.serializer(), StoredWatchedPayload(watched))))
        }
        val progress = account.lists[CpLocalAccount.Section.PROGRESS].orEmpty().filter { it.id.matches(numeric) && it.positionMs > 0 }
            .mapNotNull { row ->
                val metadata = Metadata(row)
                // CP stores the catalogue duration in seconds (including fractions), and the resume position in milliseconds.
                val seconds = metadata.data.optDouble("duration")
                if (!seconds.isFinite() || seconds <= 0 || seconds > 86_400) return@mapNotNull null
                val duration = (seconds * 1000).toLong()
                if (row.positionMs > duration) return@mapNotNull null
                WatchProgressEntry(
                    contentType = metadata.type, parentMetaId = metadata.parentId, parentMetaType = metadata.type,
                    videoId = prefix + row.id, title = metadata.title, poster = metadata.poster,
                    seasonNumber = metadata.season, episodeNumber = metadata.episode,
                    lastPositionMs = row.positionMs, durationMs = duration, lastUpdatedEpochMs = 0,
                )
            }
        if (progress.isNotEmpty()) {
            put("nuvio_watch_progress", xml(
                "watch_progress_payload_1",
                json.encodeToString(StoredWatchProgressPayload.serializer(), StoredWatchProgressPayload(progress)),
            ))
        }
    }

    private class Metadata(row: CpLocalAccount.Row) {
        val data = runCatching { JSONObject(row.payload) }.getOrElse { JSONObject() }
        private val series = data.optString("rootSeries").takeIf(numeric::matches)
        val parentId = prefix + (series ?: row.id)
        val type = if (series != null || data.optString("kind") == "2") "series" else "movie"
        val title = row.title.ifBlank { data.optString("ar_title", row.id) }
        val poster = data.optString("imgObjUrl").takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val season = if (series != null) data.optInt("season", -1).takeIf { it >= 0 } else null
        val episode = if (series != null) data.optInt("episodeNummer", -1).takeIf { it >= 0 } else null
    }
}
