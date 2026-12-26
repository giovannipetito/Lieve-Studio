package com.petito.lievestudio.ui.compression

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.compression.CompressResultUi
import com.petito.lievestudio.presentation.compression.CompressRowUi
import com.petito.lievestudio.presentation.compression.CompressUiState
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.components.AllFilesCheckbox
import com.petito.lievestudio.ui.components.ButtonGap
import com.petito.lievestudio.ui.components.CheckColumnWidth
import com.petito.lievestudio.ui.components.EmptyHint
import com.petito.lievestudio.ui.components.FileCheckbox
import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.MediaThumbnail
import com.petito.lievestudio.ui.components.NoFolderHint
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.StatusLine
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.TableFrame
import com.petito.lievestudio.ui.components.TableHeaderCell
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LocalLieveColors

@Composable
fun CompressScreen(controller: CompressController) {
    val state by controller.state.collectAsState()
    val language = LocalLanguage.current
    TabScaffold(
        leading = {
            // Vale solo per i video: senza video nella cartella è disattivato.
            SegmentedControl(
                segments = CompressionPreset.entries.map { Segment(it, it.label, null, "Preset ${it.label}") },
                selected = state.preset,
                onSelect = controller::setPreset,
                enabled = state.hasVideos && !state.running,
                modifier = Modifier.width(150.dp),
            )
            ButtonGap()
            AllFilesCheckbox(state.allFiles, state.editable, controller::setAll)
        },
        trailing = {
            if (state.hasLog) SecondaryButton(Res.string.copy_log.localized(), { controller.copyLog(language) })
        },
        status = { CompressStatus(state) },
        actions = {
            if (state.running) {
                SecondaryButton(Res.string.cancel.localized(), controller::cancel, enabled = !state.cancelling)
            } else {
                SecondaryButton(Res.string.discard_changes.localized(), controller::discardChanges, enabled = state.pending)
                ButtonGap()
                PrimaryButton(state.compressLabel.localized(), controller::start, enabled = state.canCompress)
            }
        },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.hasFolder) CompressTable(state, controller) else NoFolderHint()
        }
    }
}

@Composable
private fun CompressStatus(state: CompressUiState) {
    val progress = state.progress
    if (progress != null) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                if (state.cancelling) Res.string.cancelling.localized() else progress.text.localized(),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    } else {
        state.summary?.let { StatusLine(it.text.localized(), it.kind) }
    }
}

@Composable
private fun CompressTable(state: CompressUiState, controller: CompressController) {
    val listState = rememberLazyListState()
    TableFrame(
        modifier = Modifier.fillMaxSize(),
        header = {
            TableHeaderCell(Res.string.file.localized(), Modifier.weight(1.1f))
            TableHeaderCell(Res.string.compress_column_current.localized(), Modifier.weight(1f))
            TableHeaderCell(Res.string.compress_column_new.localized(), Modifier.weight(1f))
            Spacer(Modifier.width(CheckColumnWidth + 8.dp)) // casella e barra di scorrimento
        },
    ) {
        if (state.rows.isEmpty()) {
            EmptyHint(Res.string.no_media_in_folder.localized())
            return@TableFrame
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 8.dp)) {
                items(state.rows, key = { it.id.value }) { row ->
                    CompressRow(row) { controller.toggleFile(row.id) }
                    HorizontalDivider(color = LocalLieveColors.current.rowDivider)
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
        }
    }
}

@Composable
private fun CompressRow(row: CompressRowUi, onToggle: () -> Unit) {
    val c = LocalLieveColors.current
    Row(
        Modifier.fillMaxWidth().height(LieveDimens.rowHeight).padding(horizontal = LieveDimens.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1.1f), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(row.thumbnailKey, row.path, row.kind, Modifier.size(LieveDimens.thumbWidth, LieveDimens.thumbHeight))
            Spacer(Modifier.width(LieveDimens.m))
            Text(row.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(row.size.localized(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        val done = row.result.kind == CompressResultUi.Kind.DONE
        Text(
            row.result.text.localized(), Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (done) FontWeight.SemiBold else FontWeight.Normal),
            color = when (row.result.kind) {
                CompressResultUi.Kind.DONE -> c.newValue
                CompressResultUi.Kind.FAILED -> c.danger
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = if (row.result.kind == CompressResultUi.Kind.FAILED) 2 else 1, overflow = TextOverflow.Ellipsis,
        )
        FileCheckbox(row.fileName, row.checked, row.checkable, onToggle)
    }
}
