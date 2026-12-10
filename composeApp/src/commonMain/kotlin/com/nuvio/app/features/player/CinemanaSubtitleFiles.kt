package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import kotlinx.serialization.Serializable

@Serializable
internal data class FollowedSubtitleFolder(
    val tree: String? = null,
    val name: String? = null,
    val enabled: Boolean = false,
    val delayMs: Int = 0,
)

internal data class SubtitleFolderEntry(val documentId: String, val filename: String, val directories: List<String>)

internal interface CinemanaSubtitleFiles {
    fun chooseFile()
    fun chooseFolder()
    fun load(workId: String): FollowedSubtitleFolder
    fun save(workId: String, settings: FollowedSubtitleFolder)
    fun loadImported(workId: String, videoId: String): AddonSubtitle?
    fun saveImported(workId: String, videoId: String, subtitle: AddonSubtitle)
    suspend fun find(settings: FollowedSubtitleFolder, season: Int?, episode: Int, revision: Int): AddonSubtitle?
    suspend fun readLocalSubtitle(url: String): String?
}

@Composable
internal expect fun rememberCinemanaSubtitleFiles(
    onImported: (AddonSubtitle?) -> Unit,
    onFolderChosen: (String, String) -> Unit,
): CinemanaSubtitleFiles?

internal val supportedSubtitleFileExtensions = setOf("ass", "ssa", "srt", "vtt", "webvtt", "ttml", "dfxp", "xml")

private val seasonEpisodePattern = Regex(
    """(?i)(?<![\p{L}\d])s(?:eason)?[ ._-]*0*(\d{1,3})[ ._-]*e(?:p(?:isode)?)?[ ._-]*0*(\d{1,4})(?!\d)""",
)
private val seasonCrossPattern = Regex("""(?i)(?<![\p{L}\d])(\d{1,3})x0*(\d{1,4})(?!\d)""")
private val seasonPattern = Regex("""(?i)(?<![\p{L}\d])(?:s(?:eason)?|الموسم)[ ._-]*0*(\d{1,3})(?!\d)""")
private val episodePattern = Regex("""(?i)(?<![\p{L}\d])(?:e(?:p(?:isode)?)?|الحلقة)[ ._-]*0*(\d{1,4})(?!\d)""")
private val standaloneEpisodePattern = Regex("""(?i)(?<![\p{L}\d])(\d{1,4})(?:v\d+)?(?![\p{L}\d])""")
private val nonEpisodeNumber = Regex("""(?i)(?:\[|\()(?:\s*\d{4}\s*|[^)\]]*(?:p|bit|x\d{3})[^)\]]*)(?:\]|\))|\b(?:x|h)[ ._-]*26[45]\b""")

private fun String.normalizeSubtitleNumbers(): String =
    map { char -> char.digitToIntOrNull()?.digitToChar() ?: char }.joinToString("")

internal fun matchingSubtitleFiles(
    files: List<SubtitleFolderEntry>,
    season: Int?,
    episode: Int,
): List<SubtitleFolderEntry> {
    return files.mapNotNull { file ->
        val extension = file.filename.substringAfterLast('.', "").lowercase()
        if (extension !in supportedSubtitleFileExtensions) return@mapNotNull null
        val stem = file.filename.substringBeforeLast('.').normalizeSubtitleNumbers()
        val combined = seasonEpisodePattern.find(stem) ?: seasonCrossPattern.find(stem)
        val seasonMatch = seasonPattern.find(stem)
        val folderSeason = file.directories.asReversed().firstNotNullOfOrNull {
            seasonPattern.find(it.normalizeSubtitleNumbers())?.groupValues?.get(1)?.toIntOrNull()
        }
        val fileSeason = combined?.groupValues?.get(1)?.toIntOrNull()
            ?: seasonMatch?.groupValues?.get(1)?.toIntOrNull() ?: folderSeason
        if (fileSeason != null && season != null && fileSeason != season) return@mapNotNull null
        val explicitEpisode = combined?.groupValues?.get(2)?.toIntOrNull()
            ?: episodePattern.find(stem)?.groupValues?.get(1)?.toIntOrNull()
        val cleaned = nonEpisodeNumber.replace(
            if (seasonMatch == null) stem else stem.removeRange(seasonMatch.range),
            " ",
        )
        val number = explicitEpisode ?: standaloneEpisodePattern.findAll(cleaned)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filterNot { it in 1900..2099 }.lastOrNull()
        if (number != episode) return@mapNotNull null
        val priority = (if (fileSeason != null && fileSeason == season) 4 else 0) +
            (if (explicitEpisode != null) 2 else 0) + if (extension == "ass" || extension == "ssa") 1 else 0
        file to priority
    }.sortedWith(compareByDescending<Pair<SubtitleFolderEntry, Int>> { it.second }
        .thenBy { (file) -> file.directories.size }
        .thenBy { (file) -> file.filename.lowercase() })
        .map { it.first }
}
