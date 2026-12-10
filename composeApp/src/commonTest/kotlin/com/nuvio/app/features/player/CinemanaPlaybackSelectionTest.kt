package com.nuvio.app.features.player

import com.nuvio.app.features.cinemana.CINEMANA_STREAM_ADDON_ID
import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class CinemanaPlaybackSelectionTest {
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
    fun enhancedEmbeddedChoiceSurvivesDifferentQualityAndTrackOrder() {
        val old = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "2", "عربية محسّنة", "ara", true))
        val regular = CinemanaSubtitleChoice(internal = SubtitleTrack(0, "2", "عربي", "ara", false))
        val enhanced = CinemanaSubtitleChoice(internal = SubtitleTrack(1, "3", "عربية محسّنة", "ara", false))
        assertEquals(enhanced, findCinemanaSubtitleAfterSourceChange(old, listOf(regular, enhanced)))
        assertNull(findCinemanaSubtitleAfterSourceChange(old, listOf(regular)))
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

    private fun stream(height: Int?, addonId: String = CINEMANA_STREAM_ADDON_ID) = StreamItem(
        url = "https://example.test/${height ?: "original"}.mp4",
        addonName = "Cinemana",
        addonId = addonId,
        cinemanaHeight = height,
    )
}
