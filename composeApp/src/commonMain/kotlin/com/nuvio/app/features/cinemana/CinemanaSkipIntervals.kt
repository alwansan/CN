package com.nuvio.app.features.cinemana

import com.nuvio.app.features.player.skip.SkipInterval
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal fun JsonObject.cinemanaSkipIntervals(): List<SkipInterval> =
    (get("cinemanaSkipIntervals") as? JsonArray).orEmpty().mapNotNull { item ->
        val interval = item as? JsonObject ?: return@mapNotNull null
        val start = (interval["start"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        val end = (interval["end"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        if (!start.isFinite() || !end.isFinite() || start < 0 || end <= start) return@mapNotNull null
        SkipInterval(start, end, "intro", "Cinemana")
    }.distinct().sortedBy { it.startTime }
