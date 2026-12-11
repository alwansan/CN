package com.nuvio.app.features.player

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadStatus
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CinemanaPlaybackSelectionTest {
    @Test
    fun previewKeepsTheLastStartedRowUntilTheNextOneStarts() {
        val cues = listOf(
            SubtitleSyncCue(1_000, 1_800, "first"),
            SubtitleSyncCue(4_000, 4_700, "second"),
            SubtitleSyncCue(4_000, 5_000, "simultaneous"),
            SubtitleSyncCue(6_000, 7_000, "last"),
        )
        assertEquals(-1, cues.lastStartedPreviewRow(999))
        assertEquals(0, cues.lastStartedPreviewRow(1_000))
        assertEquals(0, cues.lastStartedPreviewRow(3_999))
        assertEquals(1, cues.lastStartedPreviewRow(4_000))
        assertEquals(1, cues.lastStartedPreviewRow(5_999))
        assertEquals(3, cues.lastStartedPreviewRow(20_000))
        assertEquals(0, cues.lastStartedPreviewRow(2_000))
    }

    @Test
    fun previewHandlesLiveAssTagsAndPreservesArabicDialogue() {
        assertEquals("النص\nالتالي", PlayerSubtitleCueParser.assDialogueText("""{\an7\pos(32,28)}النص\N{\i1}التالي{\i0}"""))
        assertEquals("النص\nالتالي", PlayerSubtitleCueParser.assDialogueText("""{\c&Hffffff&}</font>النص<FONT/>\Nالتالي<font />"""))
        assertEquals("Before {unterminated", PlayerSubtitleCueParser.assDialogueText("Before {unterminated"))
        val converted = "1\n00:00:01,000 --> 00:00:03,000\n{\\an7}إشارة {حرفية}\n"
        assertEquals("إشارة {حرفية}", PlayerSubtitleCueParser.parse(converted, "extracted.srt").single().text)
    }

    @Test
    fun offlineNavigationCrossesGapsAndSeasonsWithoutInheritingQuality() {
        val first = MetaVideo("e1", "First", season = 1, episode = 1)
        val missed = MetaVideo("e2", "Not downloaded", season = 1, episode = 2)
        val later = download("e9", 2, 3, 1080)
        val downloads = listOf(download("e1", 1, 1, 240), later)
        val episodes = episodesIncludingDownloads(listOf(first, missed), downloads)
        val offline = downloadedNavigationEpisodes(episodes, downloads, 1, 1)
        val next = PlayerNextEpisodeRules.resolveNextEpisode(offline, 1, 1)
        assertEquals(later.episode(), next)
        assertEquals(1080, offline.last().let { downloads.forEpisode(it).single().height })
        assertEquals(240, downloads.forEpisode(offline.first()).single().height)
    }

    @Test
    fun sourcesCanShowOnlyTheLocalQualityOrIncludeTheOtherOnlineQualities() {
        val local = download("e1", 1, 1, 1080).let { it.copy(item = it.item.copy(cinemanaVariantKey = "cp:archive")) }
        val state = StreamsUiState(groups = listOf(AddonStreamGroup(
            "Cinemana", CINEMANA_STREAM_ADDON_ID, listOf(stream(240), stream(1080).copy(cinemanaVariantKey = "mp4-1080")),
        )))
        assertEquals(listOf(local.uri), state.withPlayerDownloads(listOf(local), true, "Downloaded").allStreams.map { it.url })
        val all = state.withPlayerDownloads(listOf(local), false, "Downloaded").allStreams
        assertEquals(listOf(1080, 240), all.map { it.cinemanaHeight })
        assertEquals(listOf(PLAYER_DOWNLOAD_ADDON, CINEMANA_STREAM_ADDON_ID), all.map { it.addonId })
    }

    @Test
    fun downloadFiltersDefaultToAllDuringStreamingWithoutForgettingOfflinePreference() {
        val saved = CinemanaPlaybackSettings()
        assertTrue(onlyShowPlayerDownloads(true, saved.downloadedEpisodesOnly, true, false))
        assertFalse(onlyShowPlayerDownloads(true, saved.downloadedEpisodesOnly, false, false))
        assertTrue(onlyShowPlayerDownloads(true, saved.downloadedEpisodesOnly, false, true))
        assertFalse(onlyShowPlayerDownloads(false, saved.downloadedQualitiesOnly, true, false))
        assertFalse(onlyShowPlayerDownloads(false, saved.downloadedQualitiesOnly, false, true))
        assertFalse(onlyShowPlayerDownloads(true, false, true, false))
        val streamed = StreamsUiState(groups = listOf(AddonStreamGroup("Cinemana", CINEMANA_STREAM_ADDON_ID, listOf(stream(720)))))
        val onlyDownloaded = onlyShowPlayerDownloads(false, saved.downloadedQualitiesOnly, false, false)
        assertEquals(listOf(720), streamed.withPlayerDownloads(emptyList(), onlyDownloaded, "Downloaded").allStreams.map { it.cinemanaHeight })
    }

    @Test
    fun newLayoutDefaultsAndSavedPreviewChoicesAreIndependent() {
        val defaults = CinemanaPlaybackSettings.decode(null)
        assertTrue(defaults.cinemanaPlayerLayout && defaults.splitCinemanaTime && defaults.pinMultiSkip)
        assertTrue(defaults.downloadedQualitiesOnly && defaults.downloadedEpisodesOnly)
        assertTrue(defaults.volumeGesture)
        assertEquals(60, defaults.subtitlePreview.transparency)
        assertEquals(70, defaults.subtitlePreview.widthPercent)
        assertEquals(0xff000000.toInt(), defaults.subtitlePreview.background)
        assertFalse(CinemanaPlaybackSettings.decode("""{"volumeGesture":false}""").volumeGesture)
        val configured = defaults.copy(cinemanaPlayerLayout = false, subtitlePreview = CinemanaPreviewAppearance(
            widthPercent = 100, transparency = 72,
            time = CinemanaPreviewText(28, "mono", 0xff336699.toInt()),
        ))
        assertEquals(configured, CinemanaPlaybackSettings.decode(CinemanaPlaybackSettings.encode(configured)))
    }

    @Test
    fun rememberedHeightIsIndependentOfTheQualityAvailableToThisEpisode() {
        val settings = CinemanaPlaybackSettings(lastHeight = 1080)
        val limited = listOf(stream(2160), stream(240), stream(720), stream(360), stream(null), stream(1080, "another provider"))
        assertEquals(listOf(720, 360, 240, 2160, null), limited.cinemanaQualityOrder(settings.automaticHeight).map { it.cinemanaHeight })
        assertEquals(1080, (limited + stream(1080)).cinemanaQualityOrder(settings.automaticHeight).first().cinemanaHeight)
        val fixed = settings.copy(fixedQuality = true, fixedHeight = 360)
        assertEquals(360, limited.cinemanaQualityOrder(fixed.automaticHeight).first().cinemanaHeight)
        assertEquals(1080, fixed.copy(fixedQuality = false).automaticHeight)
    }

    @Test
    fun defaultQualityUsesTheLowestHigherHeightWhenNothingIsBelowIt() {
        val streams = listOf(stream(1080), stream(720), stream(480))
        assertEquals(480, streams.cinemanaQualityOrder(CINEMANA_DEFAULT_HEIGHT).first().cinemanaHeight)
        assertEquals(240, CinemanaPlaybackSettings.decode(null).automaticHeight)
        assertFalse(CinemanaPlaybackSettings.decode("""{"autoQuality":false,"future":true}""").autoQuality)
    }

    @Test
    fun folderSelectionHonorsSeasonAndUnderstandsNumeralsReleaseTagsAndFileExtensions() {
        val files = listOf(
            entry("Anime 008 [1080p].srt"),
            entry("Anime S01E08.ass"),
            entry("عمل الموسم ٢ الحلقة ٠٨.ass"),
            entry("Anime 08.ass", "Season 2"),
            entry("Anime 08.srt", "Season 3"),
            entry("Anime S02E80.ass"),
            entry("Anime S02E08.mp4"),
        )
        val matches = matchingSubtitleFiles(files, season = 2, episode = 8)
        assertEquals(listOf("عمل الموسم ٢ الحلقة ٠٨.ass", "Anime 08.ass", "Anime 008 [1080p].srt"), matches.map { it.filename })
        assertNull(matchingSubtitleFiles(files, season = 2, episode = 9).firstOrNull())
    }

    @Test
    fun assPreviewIncludesSimultaneousSignsButNotEditorComments() {
        val script = """
            [Script Info]
            [Events]
            Format: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text
            Dialogue: 0,0:15:08.00,0:15:08.04,Title,,0,0,0,,{\pos(120,240)}برج العذراء
            Dialogue: 1,0:15:08.00,0:15:10.00,Default,,0,0,0,,الحوار\Nالسطر الثاني
            Comment: 0,0:15:08.00,0:15:09.00,Title,,0,0,0,,ملاحظة
        """.trimIndent()
        val cues = PlayerSubtitleCueParser.parse(script, "test.ass")
        assertEquals(listOf("برج العذراء", "الحوار\nالسطر الثاني"), cues.map { it.text })
        assertEquals(listOf(908_040L, 910_000L), cues.map { it.endTimeMs })
    }

    @Test
    fun assTranscriptOmitsDrawingAndPositionedKaraokeFragmentsAndDeduplicatesLayers() {
        val script = """
            [Events]
            Format: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text
            Dialogue: 0,0:00:01.00,0:00:02.00,Logo,,0,0,0,,{\p1}m -3 2 b 1 2 3 4 5 6
            Dialogue: 0,0:00:01.00,0:00:02.00,Opening Romaji,,0,0,0,,{\pos(150,44)}tsu
            Dialogue: 0,0:00:01.00,0:00:02.00,Opening,,0,0,0,,{\bord2}اصطحبني معك وتقدم
            Dialogue: 1,0:00:01.00,0:00:02.00,Opening,,0,0,0,,{\bord0}اصطحبني معك وتقدم
            Dialogue: 2,0:00:01.00,0:00:02.00,Sign,,0,0,0,,{\p1}m 0 0 l 1 2{\p0\pos(200,80)}الحلقة 6
            Dialogue: 0,0:00:02.00,0:00:04.00,Ending Romaji,,0,0,0,,{\k12}ka{\k14}na
        """.trimIndent()
        assertEquals(
            listOf("اصطحبني معك وتقدم", "الحلقة 6", "kana"),
            PlayerSubtitleCueParser.parse(script, "test.ass").map { it.text },
        )
        assertEquals("", PlayerSubtitleCueParser.plainPreviewText("""{\an6}m 6 4 b 2 3 4 5 6 7"""))
        assertEquals("2026", PlayerSubtitleCueParser.plainPreviewText("2026"))
    }

    @Test
    fun matroskaAssSampleKeepsRelativeTimingAndPositionedText() {
        val fields = PlayerSubtitleCueParser.assFormatFields(
            "Format: Start, End, ReadOrder, Layer, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
        )
        val cue = PlayerSubtitleCueParser.parseAssSample(
            """Dialogue: 0:00:00:00,0:00:00:04,5,0,Sign,,0,0,0,,{\pos(50,30)}نص, إشارة""",
            fields, 46_000L,
        )
        assertEquals(SubtitleSyncCue(46_000L, 46_040L, "نص, إشارة"), cue)
    }

    @Test
    fun enhancedEmbeddedChoiceSurvivesDifferentQualityAndTrackOrder() {
        val old = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "2", "عربية محسّنة", "ara", true))
        val regular = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "2", "عربي", "ara", false))
        val enhanced = CinemanaSubtitleChoice(internal = SubtitleTrack(1, "3", "عربية محسّنة", "ara", false))
        assertEquals(enhanced, findCinemanaSubtitleAfterSourceChange(old, listOf(regular, enhanced)))
        assertNull(findCinemanaSubtitleAfterSourceChange(old, listOf(regular)))
    }

    @Test
    fun previewLockResolvesItsTrackIndependentlyFromTheActiveVideoSubtitle() {
        val arabic = CinemanaSubtitleChoice(internal = SubtitleTrack(1, "2", "Arabic", "ara", false))
        val english = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "1", "English", "eng", true))
        val lock = CinemanaPreviewTrackLock(arabic)
        assertEquals(arabic, lock.resolve(listOf(english, arabic)))
        val switched = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "1", "Arabic", "ara", false))
        assertEquals(switched, lock.resolve(listOf(switched, english)))
        assertNull(lock.resolve(listOf(english)))
        assertNull(CinemanaPreviewTrackLock(null).resolve(listOf(english, arabic)))
    }

    @Test
    fun qualitySwitchUsesTheFreshAddonUrlAndNeverSubstitutesAUserFile() {
        val original = AddonSubtitle("enhanced", "https://example.test/old.ass", "ara", "عربية محسنة")
        val refreshed = CinemanaSubtitleChoice(external = original.copy(url = "https://example.test/new.ass"))
        assertEquals(refreshed, findCinemanaSubtitleAfterSourceChange(
            CinemanaSubtitleChoice(external = original), listOf(refreshed),
        ))
        val imported = CinemanaSubtitleChoice(external = original.copy(id = "${CN_IMPORTED_SUBTITLE}one", url = "file:///one.ass"))
        val similar = imported.copy(external = imported.external?.copy(id = "${CN_IMPORTED_SUBTITLE}two", url = "file:///two.ass"))
        assertNull(findCinemanaSubtitleAfterSourceChange(imported, listOf(similar, refreshed)))
        assertEquals(imported, findCinemanaSubtitleAfterSourceChange(imported, listOf(similar, imported)))
    }

    private fun entry(name: String, dir: String? = null) = SubtitleFolderEntry(name, name, listOfNotNull(dir))

    private fun download(id: String, season: Int, episode: Int, height: Int) = PlayerDownload(
        DownloadItem(
            id = id, videoId = id, contentType = "series", parentMetaId = "show", parentMetaType = "series",
            title = "Show", seasonNumber = season, episodeNumber = episode,
            streamTitle = "CN • ${height}p", providerName = "Cinemana", sourceUrl = "https://example.test/$id",
            fileName = "$id.mkv", status = DownloadStatus.Completed, createdAtEpochMs = 0L, updatedAtEpochMs = 0L,
        ),
        "file:///$id.mkv",
    )

    private fun stream(height: Int?, addonId: String = CINEMANA_STREAM_ADDON_ID) = StreamItem(
        url = "https://example.test/${height ?: "original"}.mp4",
        addonName = "Cinemana",
        addonId = addonId,
        cinemanaHeight = height,
    )
}
