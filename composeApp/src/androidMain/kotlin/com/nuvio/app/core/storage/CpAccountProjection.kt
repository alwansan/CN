package com.nuvio.app.core.storage

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryStoragePayloadCodec
import com.nuvio.app.features.library.StoredLibraryPayload
import com.nuvio.app.features.localaccount.AccountEntry
import com.nuvio.app.features.localaccount.AccountList
import com.nuvio.app.features.localaccount.CinemanaAccountState
import com.nuvio.app.features.watched.StoredWatchedPayload
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.StoredWatchProgressPayload
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressCodec
import kotlinx.serialization.json.Json
import com.nuvio.app.core.storage.CpLocalAccount.Section
import org.json.JSONObject

/** Project CP's library and play history into the initial CN profile. Keep other CP sections intact. */
internal object CpAccountProjection {
    private val json = Json { encodeDefaults = true }
    private val numeric = Regex("[1-9][0-9]*")
    private const val prefix = "alwan.cinemana:"

    fun localAccount(account: CpLocalAccount): CinemanaAccountState {
        fun entry(row: CpLocalAccount.Row, parent: String? = null): AccountEntry? {
            if (!row.id.matches(numeric)) return null
            val meta = Metadata(row)
            return AccountEntry(
                id = parent ?: meta.parentId, type = if (parent != null) "series" else meta.type,
                title = meta.title, artwork = meta.episodeArtwork ?: meta.poster,
                videoId = (prefix + row.id).takeIf { it != (parent ?: meta.parentId) },
                season = meta.season, episode = meta.episode,
                released = meta.data.optString("publishDate").takeIf(String::isNotBlank),
            )
        }
        fun rows(section: Section) = account.lists[section].orEmpty().mapIndexedNotNull { index, row ->
            entry(row)?.copy(added = index.toLong())
        }
        return CinemanaAccountState(
            name = account.name,
            lists = mapOf(
                AccountList.Favorites to rows(Section.FAVORITE).map { it.copy(videoId = null, season = null, episode = null) }.distinctBy(AccountEntry::key).asReversed(),
                AccountList.Later to rows(Section.WATCH_LATER).asReversed(),
                AccountList.Watched to rows(Section.WATCHED).asReversed(),
                AccountList.Subscriptions to account.lists[Section.SUBSCRIPTION].orEmpty().mapIndexedNotNull { index, row ->
                    entry(row, prefix + row.id)?.copy(
                        videoId = null, added = index.toLong(), needsBaseline = true,
                        importedKnownEpisodes = account.known[row.id].orEmpty().filter(numeric::matches)
                            .mapTo(mutableSetOf()) { prefix + it },
                    )
                }.asReversed(),
                AccountList.Notifications to account.inbox.entries.mapIndexedNotNull { index, (key, row) ->
                    entry(row, prefix + key.substringBefore(':'))?.copy(added = index.toLong())
                }.asReversed(),
            ),
        )
    }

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

    fun snapshotLocalLists(account: CpLocalAccount, local: CinemanaAccountState): CpLocalAccount {
        fun records(list: AccountList): List<CpLocalAccount.Row> = local.entries(list).asReversed().mapNotNull { item ->
            val root = list == AccountList.Favorites || list == AccountList.Subscriptions
            row(
                if (root) item.id else item.videoId ?: item.id,
                item.id, item.title, item.type, item.artwork,
                item.season.takeUnless { root }, item.episode.takeUnless { root },
            )
        }.distinctBy { it.id }
        val inbox = local.entries(AccountList.Notifications).asReversed().mapNotNull { item ->
            val root = item.id.removePrefix(prefix).takeIf { it.matches(numeric) } ?: return@mapNotNull null
            val video = item.videoId ?: return@mapNotNull null
            val notification = row(video, item.id, item.title, item.type, item.artwork, item.season, item.episode)
                ?: return@mapNotNull null
            val data = JSONObject(notification.payload)
            item.released?.let { data.put("publishDate", it.take(64)) }
            "$root:${notification.id}" to notification.copy(payload = data.toString())
        }.toMap()
        return account.copy(
            lists = account.lists + mapOf(
                Section.FAVORITE to records(AccountList.Favorites),
                Section.WATCH_LATER to records(AccountList.Later),
                Section.WATCHED to records(AccountList.Watched),
                Section.SUBSCRIPTION to records(AccountList.Subscriptions),
            ),
            inbox = inbox,
        )
    }

    /** Mirror the active CN profile into CP's native sections. Other CN profiles remain in STATE. */
    fun snapshot(account: CpLocalAccount, library: String?, watched: String?, progress: String?): CpLocalAccount {
        val sections = account.lists.toMutableMap()
        if (library != null) {
            val records = LibraryStoragePayloadCodec.decode(library).items.mapNotNull { item ->
                row(item.id, item.id, item.name, item.type, item.poster)
            }.distinctBy { it.id }
            // CN has one library. Keep the Watch Later membership of rows previously imported from CP.
            val laterIds = sections[Section.WATCH_LATER].orEmpty().mapTo(mutableSetOf()) { it.id }
            val favoriteIds = sections[Section.FAVORITE].orEmpty().mapTo(mutableSetOf()) { it.id }
            sections[Section.FAVORITE] = records.filter { it.id !in laterIds || it.id in favoriteIds }
            sections[Section.WATCH_LATER] = records.filter { it.id in laterIds }
        }
        if (watched != null) {
            val payload = runCatching { json.decodeFromString(StoredWatchedPayload.serializer(), watched) }.getOrNull()
            if (payload != null) {
                sections[Section.WATCHED] = payload.items.mapNotNull { item ->
                    row(item.videoId ?: item.id, item.id, item.name, item.type, item.poster, item.season, item.episode)
                }.distinctBy { it.id }
            }
        }
        if (progress != null) {
            val items = WatchProgressCodec.decodeEntries(progress).filter { it.lastPositionMs > 0 && !it.isEffectivelyCompleted }
            sections[Section.PROGRESS] = items.mapNotNull { item ->
                row(
                    item.videoId, item.parentMetaId, item.title, item.contentType, item.poster, item.seasonNumber,
                    item.episodeNumber, item.lastPositionMs, item.durationMs,
                )
            }.distinctBy { it.id }
        }
        return account.copy(lists = sections)
    }

    private fun row(
        videoId: String,
        parentId: String,
        title: String,
        type: String,
        poster: String?,
        season: Int? = null,
        episode: Int? = null,
        position: Long = 0,
        durationMs: Long = 0,
    ): CpLocalAccount.Row? {
        val id = videoId.removePrefix(prefix)
        if (id == videoId || !id.matches(numeric)) return null
        val root = parentId.removePrefix(prefix)
        val payload = JSONObject().put("nb", id).put("ar_title", title.take(1024))
            .put("kind", if (type == "series") "2" else "1")
        if (root != id && root != parentId && root.matches(numeric)) payload.put("rootSeries", root)
        if (season != null) payload.put("season", season)
        if (episode != null) payload.put("episodeNummer", episode)
        if (poster != null) payload.put("imgObjUrl", poster.take(4000))
        if (durationMs > 0) payload.put("duration", durationMs / 1000.0)
        return CpLocalAccount.Row(id, title.take(1024), position, payload.toString())
    }

    private class Metadata(row: CpLocalAccount.Row) {
        val data = runCatching { JSONObject(row.payload) }.getOrElse { JSONObject() }
        private val series = data.optString("rootSeries").takeIf(numeric::matches)
        val parentId = prefix + (series ?: row.id)
        val type = if (series != null || data.optString("kind") == "2") "series" else "movie"
        val title = row.title.ifBlank { data.optString("ar_title", row.id) }
        val poster = data.optString("imgObjUrl").takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val episodeArtwork = sequenceOf("imgMediumThumbObjUrl", "imgThumbObjUrl").map { data.optString(it) }
            .firstOrNull { it.startsWith("https://") || it.startsWith("http://") }
        val season = if (series != null) data.optInt("season", -1).takeIf { it >= 0 } else null
        val episode = if (series != null) data.optInt("episodeNummer", -1).takeIf { it >= 0 } else null
    }
}
