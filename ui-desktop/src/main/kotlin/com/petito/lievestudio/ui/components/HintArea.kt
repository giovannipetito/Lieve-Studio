package com.petito.lievestudio.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import com.petito.lievestudio.ui.theme.LieveShapes

/** Suggerimento al passaggio del cursore; funziona anche sopra un controllo disattivato. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HintArea(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = {
            Surface(shape = LieveShapes.small, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(6.dp))
            }
        },
        modifier = modifier,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
        content = content,
    )
}
