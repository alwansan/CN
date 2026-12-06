package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.details.components.ImdbRatingSourceLabel
import com.nuvio.app.features.details.components.formatOneDecimal

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosterMetadataRow(
    detailLine: String?,
    imdbRating: String?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
) {
    val rating = imdbRating?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }
    val color = MaterialTheme.nuvio.colors.textMuted
    if (rating == null) {
        if (!detailLine.isNullOrBlank()) Text(
            detailLine, modifier = modifier, style = style, color = color,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        return
    }
    BoxWithConstraints(modifier) {
        val logoWidth = minOf(with(LocalDensity.current) { style.fontSize.toDp() } * 2f, maxWidth * 0.28f)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(if (maxWidth < 100.dp) 3.dp else 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!detailLine.isNullOrBlank()) {
                Text(
                    text = detailLine,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    style = style,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ImdbRatingSourceLabel(style, logoWidth = logoWidth, fallbackColor = color)
                Text(
                    text = formatOneDecimal(rating),
                    style = style.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}
