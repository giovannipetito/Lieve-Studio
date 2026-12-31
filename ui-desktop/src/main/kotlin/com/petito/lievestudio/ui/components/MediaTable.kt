package com.petito.lievestudio.ui.components

import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.presentation.common.MediaRowUi
import com.petito.lievestudio.presentation.common.ProgressUi
import com.petito.lievestudio.presentation.common.RowResultUi
import com.petito.lievestudio.presentation.common.SummaryUi
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LocalLieveColors

/** In basso a sinistra, uguale in tutti i tab: avanzamento durante il lavoro, poi l'esito. */
@Composable
fun OperationStatus(progress: ProgressUi?, cancelling: Boolean, summary: SummaryUi?) {
    if (progress != null) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                if (cancelling) Res.string.cancelling.localized() else progress.text.localized(),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                drawStopIndicator = {}, // senza il punto colorato che Material mette sempre in fondo alla barra
            )
        }
    } else {
        summary?.let { StatusLine(it.text.localized(), it.kind) }
    }
}

/** Tabella di Convertire e Comprimere: file, valore attuale, valore nuovo e casella. */
@Composable
fun MediaTable(rows: List<MediaRowUi>, currentTitle: String, newTitle: String, onToggle: (MediaId) -> Unit) {
    val listState = rememberLazyListState()
    TableFrame(
        modifier = Modifier.fillMaxSize(),
        header = {
            TableHeaderCell(Res.string.file.localized(), Modifier.weight(1.1f).padding(end = LieveDimens.columnGap))
            TableHeaderCell(currentTitle, Modifier.weight(1f).padding(end = LieveDimens.columnGap))
            TableHeaderCell(newTitle, Modifier.weight(1f))
            Spacer(Modifier.width(CheckColumnWidth + ScrollbarSpace)) // casella e barra di scorrimento
        },
    ) {
        if (rows.isEmpty()) {
            EmptyHint(Res.string.no_media_in_folder.localized())
            return@TableFrame
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.id.value }) { row ->
                    MediaRow(row) { onToggle(row.id) }
                    HorizontalDivider(color = LocalLieveColors.current.rowDivider)
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
        }
    }
}

@Composable
private fun MediaRow(row: MediaRowUi, onToggle: () -> Unit) {
    val c = LocalLieveColors.current
    Row(
        Modifier.fillMaxWidth().height(LieveDimens.rowHeight).padding(start = LieveDimens.m, end = LieveDimens.m + ScrollbarSpace),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1.1f).padding(end = LieveDimens.columnGap), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(row.thumbnailKey, row.path, row.kind, Modifier.size(LieveDimens.thumbWidth, LieveDimens.thumbHeight))
            Spacer(Modifier.width(LieveDimens.m))
            Text(row.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.weight(1f).padding(end = LieveDimens.columnGap), verticalAlignment = Alignment.CenterVertically) {
            Text(row.current.localized(), style = MaterialTheme.typography.bodyMedium, color = if (row.currentWarning) c.warning else Color.Unspecified, maxLines = 1)
            if (row.currentWarning) {
                Spacer(Modifier.width(6.dp))
                Icon(LieveIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(LieveDimens.iconStatus))
            }
        }
        Box(Modifier.weight(1f)) {
            if (row.result.kind == RowResultUi.Kind.RUNNING) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Text(
                    row.result.text.localized(),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (row.result.kind == RowResultUi.Kind.DONE) FontWeight.SemiBold else FontWeight.Normal),
                    color = when (row.result.kind) {
                        RowResultUi.Kind.DONE -> c.newValue
                        RowResultUi.Kind.FAILED -> c.danger
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = if (row.result.kind == RowResultUi.Kind.FAILED) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FileCheckbox(row.fileName, row.checked, row.checkable, onToggle)
    }
}
