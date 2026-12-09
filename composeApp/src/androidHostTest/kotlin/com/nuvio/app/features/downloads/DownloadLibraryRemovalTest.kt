package com.nuvio.app.features.downloads

import com.nuvio.app.core.storage.CinemanaDocuments
import com.nuvio.app.core.storage.CinemanaStorage
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import java.io.File
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadLibraryRemovalTest {
    @Test
    fun newItemAppearanceDefaultsDoNotOverrideTheSavedDetailsChoice() {
        DownloadsStorage.initialize(RuntimeEnvironment.getApplication())
        DownloadsStorage.savePresentation(6, """{"showEpisode":true}""")

        val saved = DownloadsPresentation.load(6)
        val fresh = DownloadsPresentation.load(7)
        assertTrue(saved.showEpisode)
        assertFalse(fresh.showEpisode)
        assertEquals(75, saved.itemScrollbarOpacity)
        assertEquals(75, fresh.itemScrollbarOpacity)
        assertEquals(DownloadEpisodeRating.White, saved.episodeRating)
        assertEquals(DownloadEpisodeRating.White, fresh.episodeRating)

        DownloadsPresentation.save(7, fresh.copy(itemScrollbarOpacity = 0, episodeRating = DownloadEpisodeRating.Yellow))
        assertEquals(saved, DownloadsPresentation.load(6))
        assertEquals(0, DownloadsPresentation.load(7).itemScrollbarOpacity)
        assertEquals(DownloadEpisodeRating.Yellow, DownloadsPresentation.load(7).episodeRating)
    }

    @Test
    fun episodeIdentityIsIndependentOfQualityAndRecognizesOlderEpisodeIds() {
        val item = episode("saved-at-720p", 3).copy(cinemanaVariantKey = "720p")
        assertTrue(item.matchesCinemanaEntry("fixture", "different-provider-id-for-480p", 1, 3))
        assertFalse(item.matchesCinemanaEntry("fixture", "episode-in-another-season", 2, 3))
        assertFalse(item.matchesCinemanaEntry("other-work", item.videoId, 1, 3))
    }

    @Test
    fun savedAndRecoveredEpisodeImagesTakePriorityOverTheWorkPoster() {
        val item = episode("episode-3", 3).copy(poster = "work", background = "background")
        val meta = MetaDetails("fixture", "series", "Fixture", videos = listOf(
            MetaVideo("new-episode-3", "Episode 3", season = 1, episode = 3, thumbnail = "episode"),
        ))
        assertEquals(listOf("episode", "work", "background"), item.downloadArtwork(meta))
        assertEquals(listOf("saved", "work", "background"), item.copy(episodeThumbnail = "saved").downloadArtwork(null))
    }

    @Test
    fun removeGroupLeavesTheItemsAndNewDownloadsCanFormAGroupAgain() {
        val existing = listOf(episode("a", 1), episode("b", 2))
        val original = DownloadsPresentation()
        val group = original.groups(existing).single()
        val withoutGroup = original.forgetGroups(listOf(group))

        assertTrue(withoutGroup.groups(existing).isEmpty())
        assertEquals(existing.toSet(), withoutGroup.ordered(existing).toSet())
        val next = episode("c", 3)
        assertEquals(listOf(next), withoutGroup.groups(existing + next).single().items)
    }

    @Test
    fun directStoragePrunesOnlyAfterTheLastFileOfEachSeasonAndWork() {
        val context = RuntimeEnvironment.getApplication()
        val storage = CinemanaDocuments(context.contentResolver, CinemanaStorage.location)
        val work = "Delete fixture"
        val first = File(checkNotNull(storage.folder(listOf(work, "Season 1"), create = true).path))
        val second = File(checkNotNull(storage.folder(listOf(work, "Season 2"), create = true).path))
        val episode1 = File(first, "1.mkv").apply { writeText("episode one") }
        val episode2 = File(first, "2.mkv").apply { writeText("episode two") }
        val last = File(second, "3.mkv").apply { writeText("episode three") }
        val workDirectory = checkNotNull(first.parentFile)

        assertTrue(episode1.delete())
        storage.pruneEmptyMediaFolders(listOf(work, "Season 1"))
        assertTrue(episode2.isFile)
        assertTrue(episode2.delete())
        storage.pruneEmptyMediaFolders(listOf(work, "Season 1"))
        assertFalse(first.exists())
        assertTrue(last.isFile)
        assertTrue(last.delete())
        storage.pruneEmptyMediaFolders(listOf(work, "Season 2"))
        assertFalse(workDirectory.exists())
        assertTrue(CinemanaStorage.root.isDirectory)
    }

    private fun episode(id: String, number: Int) = DownloadItem(
        id = id, contentType = "series", parentMetaId = "fixture", parentMetaType = "series",
        videoId = id, title = "Fixture", seasonNumber = 1, episodeNumber = number,
        streamTitle = "720p", providerName = "Fixture", sourceUrl = "",
        fileName = "$id.mkv", status = DownloadStatus.Completed, createdAtEpochMs = number.toLong(),
        updatedAtEpochMs = number.toLong(),
    )
}
