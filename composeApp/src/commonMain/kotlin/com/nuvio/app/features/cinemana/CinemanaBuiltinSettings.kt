package com.nuvio.app.features.cinemana
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
@Serializable internal data class CinemanaOptions(
    val language: String = "ar",
    val level: String = "0",
    val subtitleMode: String = "labels",
    val quality: String = "all",
    val hideVtt: Boolean = true,
) {
    fun valid() = language in listOf("ar","en") && (level.toIntOrNull() ?: -1) in 0..99 && subtitleMode in listOf("labels","iso") && quality in listOf("all","144","240","360","480","720","1080","2160")
}
internal object CinemanaBuiltinSettings {
    private val json=Json { ignoreUnknownKeys=true;encodeDefaults=true }
    val options=MutableStateFlow(CinemanaOptions())
    var persist:((String)->Unit)?=null
    fun serialized()=json.encodeToString(options.value)
    fun restore(value:String?) { options.value=value?.let { runCatching { json.decodeFromString<CinemanaOptions>(it) }.getOrNull() }?.takeIf { it.valid() } ?: CinemanaOptions() }
    fun save(value:CinemanaOptions) { require(value.valid());options.value=value;persist?.invoke(serialized()) }
}

internal fun includeCinemanaSubtitle(url: String, format: String? = null): Boolean =
    !CinemanaBuiltinSettings.options.value.hideVtt ||
        (!format.orEmpty().trim().trimStart('.').equals("vtt", ignoreCase = true) &&
            !url.substringBefore('#').substringBefore('?').endsWith(".vtt", ignoreCase = true))
