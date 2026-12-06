package com.nuvio.app.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.details.components.ImdbRatingSourceLabel
import com.nuvio.app.features.details.components.formatOneDecimal

@Composable
internal fun BoxScope.PosterImdbRating(rating: String?) {
    val value = rating?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 } ?: return
    val textStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
    Row(
        modifier = Modifier.align(Alignment.BottomEnd)
            .padding(4.dp)
            .background(Color.Black.copy(alpha = 0.86f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImdbRatingSourceLabel(textStyle, logoWidth = 23.dp, fallbackColor = Color.White)
        Text(formatOneDecimal(value), style = textStyle, color = Color(0xFFF5C518), maxLines = 1)
    }
}
