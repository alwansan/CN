package com.nuvio.app.features.details

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.nuvio.app.core.ui.CardDepthStyleUiState
import com.nuvio.app.core.ui.NuvioCardDepthSurface
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.SampledPixels
import com.nuvio.app.features.details.components.clampPosterPan
import com.nuvio.app.features.details.components.posterPreviewBounds
import com.nuvio.app.features.details.components.shouldThrowPoster
import com.nuvio.app.features.details.components.similarCinemanaCovers
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CinemanaDetailsOptionsTest {
    private val manual = MetaScreenSectionKey.entries.reversed().mapIndexed { index, key ->
        MetaScreenSectionItem(key, key.name, "", enabled = key != MetaScreenSectionKey.EPISODES, order = index, tabGroup = 1)
    }

    @Test
    fun cinemanaOrderDoesNotOverwriteSavedSectionsOrOtherTitles() {
        val settings = MetaScreenSettingsUiState(
            items = manual,
            tabLayout = true,
            cinemana = CinemanaDetailsOptions(sectionsEnabled = true, similarEnabled = false),
        )
        val effective = settings.forDetails(isCinemana = true)
        assertFalse(effective.tabLayout)
        assertEquals(
            listOf("ACTIONS", "OVERVIEW", "TRAILERS", "EPISODES", "CAST", "DETAILS"),
            effective.items.map { it.key.name },
        )
        assertTrue(effective.items.all { it.enabled && it.tabGroup == null })
        assertEquals(manual, settings.forDetails(isCinemana = false).items)
        val switchedOff = settings.copy(cinemana = settings.cinemana.copy(sectionsEnabled = false))
        assertTrue(switchedOff.forDetails(isCinemana = true).tabLayout)
        assertEquals(manual, switchedOff.forDetails(isCinemana = true).items)
    }

    @Test
    fun layoutAndTitleScaleAreIndependentOfSectionPreset() {
        val settings = MetaScreenSettingsUiState(
            items = manual,
            episodeCardStyle = MetaEpisodeCardStyle.Horizontal,
            cinemana = CinemanaDetailsOptions(sectionsEnabled = false, titleFontPercent = 130, contentFontPercent = 90),
        )
        val effective = settings.forDetails(isCinemana = true)
        assertEquals(manual, effective.items)
        assertEquals(MetaEpisodeCardStyle.Horizontal, effective.episodeCardStyle)
        assertEquals(130, effective.cinemana.titleFontPercent)
        assertEquals(90, effective.cinemana.contentFontPercent)
        assertEquals(MetaEpisodeCardStyle.Horizontal, settings.forDetails(isCinemana = false).episodeCardStyle)
        assertEquals(
            MetaEpisodeCardStyle.List,
            settings.copy(episodeCardStyle = MetaEpisodeCardStyle.List).forDetails(isCinemana = true).episodeCardStyle,
        )
    }

    @Test
    fun phoneLayoutDefaultsToEightSuggestionsAndKeepsHorizontalModeIndependent() {
        val defaults = CinemanaDetailsOptions()
        assertEquals(8, defaults.similarPreviewCount)
        assertEquals(75, defaults.titleFontPercent)
        assertTrue(defaults.sectionsEnabled)
        assertTrue(defaults.layoutEnabled)
        assertTrue(defaults.posterPreviewEnabled)
        assertFalse(defaults.showHeroMetadata)
        assertFalse(MetaScreenSettingsUiState().forDetails(isCinemana = false).cinemana.layoutEnabled)
        assertEquals(MetaEpisodeCardStyle.List, defaultEpisodeCardStyle(cinemanaAvailable = true))
        assertEquals(listOf(112, 168, 8), PosterCardStyleUiState().let { listOf(it.widthDp, it.heightDp, it.cornerRadiusDp) })
        assertTrue(NuvioCardDepthSurface.entries.all { CardDepthStyleUiState().isEnabledFor(it) })
        val settings = CinemanaDetailsOptions(similarPreviewCount = 8, similarHorizontal = true).normalized()
        assertEquals(8, settings.similarPreviewCount)
        assertTrue(settings.similarHorizontal)
        assertEquals(8, settings.copy(similarPreviewCount = 99).normalized().similarPreviewCount)
    }

    @Test
    fun recommendationPreviewBalancesAvailableTitlesAcrossTwoRows() {
        assertEquals(listOf(2, 3, 4, 5, 6), CinemanaSimilarPreviewCounts.map {
            cinemanaSimilarPreviewColumns(20, it)
        })
        assertEquals(3, cinemanaSimilarPreviewColumns(5, 10))
        assertEquals(1, cinemanaSimilarPreviewColumns(1, 6))
    }

    @Test
    fun savedCinemanaSettingsCanHideOneSectionAndOverrideEpisodePreferences() {
        val old = Json.decodeFromString<CinemanaDetailsOptions>("""{"sectionsEnabled":true,"similarPreviewCount":8}""")
        assertTrue(old.hiddenSections.isEmpty())
        assertNull(old.episodeCardStyle)
        assertTrue(old.seasonDetailsEnabled)
        val options = old.copy(
            hiddenSections = setOf(MetaScreenSectionKey.TRAILERS),
            episodeCardStyle = MetaEpisodeCardStyle.List,
            episodeShowAll = false,
            blurUnwatchedEpisodes = true,
        )
        val decoded = Json.decodeFromString<CinemanaDetailsOptions>(Json.encodeToString(options))
        val settings = MetaScreenSettingsUiState(items = manual, episodeCardStyle = MetaEpisodeCardStyle.Horizontal, cinemana = decoded)
        val cinemana = settings.forDetails(isCinemana = true)
        assertFalse(cinemana.items.first { it.key == MetaScreenSectionKey.TRAILERS }.enabled)
        assertTrue(cinemana.items.first { it.key == MetaScreenSectionKey.CAST }.enabled)
        assertEquals(MetaEpisodeCardStyle.List, cinemana.episodeCardStyle)
        assertFalse(cinemana.episodeShowAllEnabled)
        assertTrue(cinemana.blurUnwatchedEpisodes)
        val other = settings.forDetails(isCinemana = false)
        assertEquals(manual, other.items)
        assertEquals(MetaEpisodeCardStyle.Horizontal, other.episodeCardStyle)
        assertTrue(other.episodeShowAllEnabled)
        assertFalse(other.blurUnwatchedEpisodes)
    }

    @Test
    fun cinemanaCastKeepsNativeIdentityAndFilmographySplitsByType() {
        val detail = MetaDetailsParser.parse(
            """
            {"meta":{"id":"alwan.cinemana:1","type":"movie","name":"Film","cast":["Actor"],
              "app_extras":{"cast":[{"name":"Actor","cinemanaId":"alwan.cinemana:22","photo":"https://example.test/thumb.jpg"}]}}}
            """.trimIndent(),
        )
        val cast = detail.cast.single()
        assertEquals("alwan.cinemana:22", cast.cinemanaId)
        assertEquals("https://example.test/thumb.jpg", cast.photo)
        assertNull(cast.tmdbId)
        val payload = """
            {"person":{"id":"alwan.cinemana:22","name":"Actor","originalPhoto":"https://example.test/photo.jpg"},
              "metas":[{"id":"alwan.cinemana:1","type":"movie","name":"Film"},{"id":"alwan.cinemana:2","type":"series","name":"Show"}]}
        """.trimIndent()
        val person = requireNotNull(parseCinemanaPerson(payload, expectedId = requireNotNull(cast.cinemanaId)))
        assertEquals("https://example.test/photo.jpg", person.originalProfilePhoto)
        assertEquals("Film", person.movieCredits.single().name)
        assertEquals("Show", person.tvCredits.single().name)
        assertNull(parseCinemanaPerson(payload, "alwan.cinemana:33"))
    }

    @Test
    fun detailsKeepOriginalCinemanaArtworkSeparateFromTheThumbnail() {
        val details = MetaDetailsParser.parse(
            """
            {"meta":{"id":"alwan.cinemana:1","type":"movie","name":"Film",
              "poster":"https://example.test/thumbnail.jpg","originalArtwork":"https://example.test/original.jpg"}}
            """.trimIndent(),
        )
        assertEquals("https://example.test/original.jpg", details.cinemanaOriginalArtwork)
        assertEquals("https://example.test/thumbnail.jpg", details.poster)
    }

    @Test
    fun seasonSwipesRespectLayoutDirectionAndDoNotWrap() {
        val seasons = listOf(1, 2, 4)
        assertEquals(4, seasonAfterSwipe(seasons, 2, 70f, 48f, rtl = true))
        assertEquals(1, seasonAfterSwipe(seasons, 2, 70f, 48f, rtl = false))
        assertEquals(2, seasonAfterSwipe(seasons, 4, -70f, 48f, rtl = true))
        assertNull(seasonAfterSwipe(seasons, 4, 70f, 48f, rtl = true))
        assertNull(seasonAfterSwipe(seasons, 2, 30f, 48f, rtl = false))
        assertEquals(-1, seasonSlideDirection(seasons, 2, 4, rtl = true))
        assertEquals(1, seasonSlideDirection(seasons, 2, 4, rtl = false))
        assertEquals(1, seasonSlideDirection(seasons, 4, 2, rtl = true))
    }

    @Test
    fun seasonPresentationReplacesArtworkAndCastWithoutChangingPlaybackIdentity() {
        val series = MetaDetailsParser.parse(
            """
            {"meta":{"id":"alwan.cinemana:200","type":"series","name":"Wednesday","releaseInfo":"2022",
              "behaviorHints":{"defaultVideoId":"alwan.cinemana:200"},
              "videos":[{"id":"alwan.cinemana:200","title":"First","season":1,"episode":1},
                        {"id":"alwan.cinemana:210","title":"Second","season":2,"episode":1}],
              "cinemanaSeasonPreviews":{"2":{"episodeId":"alwan.cinemana:210","releaseInfo":"2025",
                "background":"https://example.test/season2.jpg","description":"Season two"},
                "3":{"episodeId":"alwan.cinemana:210","releaseInfo":"2030"}}}}
            """.trimIndent(),
        )
        assertNull(series.cinemanaSeasonPreviews[3])
        val preview = series.cinemanaSeasonPreviews.getValue(2)
        val payload = """
            {"seriesId":"alwan.cinemana:200","season":2,
             "meta":{"id":"alwan.cinemana:210","type":"series","name":"Episode","cast":["New actor"]}}
        """.trimIndent()
        val season = requireNotNull(parseCinemanaSeasonDetails(payload, series.id, 2, preview.episodeId))
        assertNull(parseCinemanaSeasonDetails(payload, series.id, 1, preview.episodeId))
        val displayed = series.withCinemanaSeason(preview, season)
        assertEquals(series.id, displayed.id)
        assertEquals(series.defaultVideoId, displayed.defaultVideoId)
        assertEquals(series.videos, displayed.videos)
        assertEquals("2025", displayed.releaseInfo)
        assertEquals("https://example.test/season2.jpg", displayed.background)
        assertEquals("Season two", displayed.description)
        assertEquals("New actor", displayed.cast.single().name)
    }

    @Test
    fun episodeWindowCentersByListPositionAndKeepsFiveAtEitherEnd() {
        val episodes = (1..9).map { MetaVideo(id = "cn:$it", title = "Episode $it", episode = it * 10) }
        assertEquals(EpisodePreviewWindow(episodes.take(5)), episodePreviewWindow(episodes, episodes[1].id, 5))
        assertEquals(EpisodePreviewWindow(episodes.subList(2, 7), 2), episodePreviewWindow(episodes, episodes[4].id, 5))
        assertEquals(EpisodePreviewWindow(episodes.takeLast(5), 4), episodePreviewWindow(episodes, episodes.last().id, 5))
        assertEquals(EpisodePreviewWindow(episodes.take(5)), episodePreviewWindow(episodes, "different-season", 5))
        assertEquals(EpisodePreviewWindow(episodes.take(3)), episodePreviewWindow(episodes.take(3), episodes[2].id, 5))
    }

    @Test
    fun episodeMotionLoadsDefaultsAndPersistsIndependentChoices() {
        val legacy = Json.decodeFromString<CinemanaDetailsOptions>("""{"centerEpisodePreview":false}""")
        assertFalse(legacy.centerEpisodePreview)
        assertEquals(CinemanaEpisodeMotion(), legacy.episodeMotion)
        val custom = legacy.copy(episodeMotion = CinemanaEpisodeMotion(
            style = CinemanaEpisodeMotionStyle.Off,
            speed = CinemanaEpisodeMotionSpeed.Slow,
            animateSelection = false,
        ))
        val restored = Json.decodeFromString<CinemanaDetailsOptions>(Json.encodeToString(custom))
        assertEquals(custom, restored)
        assertEquals(0, restored.episodeMotion.selectionMillis)
    }

    @Test
    fun similarCoverIgnoresSizeAndSmallColorChangesButDetectsDifferentArt() {
        fun cover(width: Int, height: Int, tint: Int = 0, reverse: Boolean = false): SampledPixels {
            val pixels = IntArray(width * height) { index ->
                val left = index % width < width / 2
                val red = (if (left != reverse) 180 else 40) + tint
                val blue = (if (left != reverse) 40 else 180) + tint
                0xff000000.toInt() or (red shl 16) or blue
            }
            return SampledPixels(pixels, width, height)
        }
        val original = cover(32, 48)
        assertTrue(similarCinemanaCovers(original, cover(24, 36, tint = 3)))
        assertFalse(similarCinemanaCovers(original, cover(32, 48, reverse = true)))
        assertFalse(similarCinemanaCovers(original, cover(32, 32)))
    }

    @Test
    fun episodeInfoLeavesArtworkAndSeriesSectionsIntact() {
        val episode = MetaVideo(id = "cn:2", title = "Episode", overview = "List synopsis", runtime = 24)
        val series = MetaDetails(
            id = "cn:1", type = "series", name = "Series", background = "series-cover", videos = listOf(episode),
        )
        val remote = series.copy(id = episode.id, description = "Exact synopsis", background = "episode-cover", videos = emptyList())
        val displayed = series.withCinemanaEpisodeInfo(episode, remote)
        assertEquals(series.copy(description = "Exact synopsis", runtime = "24 min"), displayed)
        assertEquals("List synopsis", series.withCinemanaEpisodeInfo(episode, null).description)
    }

    @Test
    fun posterHitAreaFollowsZoomAndPan() {
        val artwork = Size(300f, 450f)
        val viewport = Size(400f, 700f)
        val initial = posterPreviewBounds(artwork, viewport, 1f, Offset.Zero)
        assertFalse(initial.contains(Offset(25f, 350f)))
        assertTrue(initial.contains(Offset(200f, 350f)))

        val pan = clampPosterPan(Offset(220f, -200f), artwork, viewport, 2f)
        assertEquals(Offset(100f, -100f), pan)
        val zoomed = posterPreviewBounds(artwork, viewport, 2f, pan)
        assertTrue(zoomed.contains(Offset(25f, 350f)))
        assertFalse(zoomed.contains(Offset(200f, 710f)))
    }

    @Test
    fun onlyVerticalThrowsWithEnoughDistanceOrMatchingVelocityDismissThePoster() {
        assertTrue(shouldThrowPoster(Offset(12f, 140f), 0f, 120f, 28f, 900f))
        assertTrue(shouldThrowPoster(Offset(8f, -45f), -1100f, 120f, 28f, 900f))
        assertFalse(shouldThrowPoster(Offset(100f, 45f), 1100f, 120f, 28f, 900f))
        assertFalse(shouldThrowPoster(Offset(8f, -45f), 1100f, 120f, 28f, 900f))
        assertFalse(shouldThrowPoster(Offset(8f, 14f), 1100f, 120f, 28f, 900f))
    }
}
