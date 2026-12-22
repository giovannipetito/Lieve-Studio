package com.petito.lievestudio.ui.compression

import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.components.tr
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.compression.CompressPhase
import com.petito.lievestudio.presentation.compression.CompressUiState
import com.petito.lievestudio.ui.components.FieldLabel
import com.petito.lievestudio.ui.components.MediaThumbnail
import com.petito.lievestudio.ui.components.MenuItem
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.SelectField
import com.petito.lievestudio.ui.components.StatusLine
import com.petito.lievestudio.ui.components.Subheader
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.fileDropTarget
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LieveShapes
import com.petito.lievestudio.ui.theme.LieveTextStyles

private val VideoThumbWidth = 128.dp
private val VideoThumbHeight = 72.dp

@Composable
fun CompressScreen(controller: CompressController) {
    val state by controller.state.collectAsState()
    TabScaffold(
        title = tr("Comprimi video", "Compress video"),
        trailing = {
            Text(state.profileLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(LieveDimens.s))
            // Medium a sinistra preselezionato, Slow a destra. Nessun campo CRF.
            SegmentedControl(
                segments = CompressionPreset.entries.map { Segment(it, it.label, null, "Preset ${it.label}") },
                selected = state.preset,
                onSelect = controller::setPreset,
                enabled = !state.presetLocked,
                modifier = Modifier.width(150.dp),
            )
        },
        status = { CompressStatus(state) },
        actions = { CompressActions(state, controller) },
    ) {
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp)) {
                VideoCard(state, controller)
                state.toolProblem?.let { StatusLine(it.localized(), MessageKind.ERROR, Modifier.padding(top = LieveDimens.s)) }
                Spacer(Modifier.height(LieveDimens.m))
                Progress(state)
                Spacer(Modifier.height(LieveDimens.l))
                ResultAndLog(state, controller)
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun VideoCard(state: CompressUiState, controller: CompressController) {
    var hovering by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val shape = LieveShapes.panel
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape)
            .background(if (hovering) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .border(if (hovering) 2.dp else 1.dp, if (hovering) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .fileDropTarget(onHover = { hovering = it }, onDrop = controller::dropVideo)
            .padding(LieveDimens.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val path = state.selectedPath
        val key = state.thumbnailKey
        if (path != null && key != null) {
            MediaThumbnail(key, path, MediaKind.VIDEO, Modifier.size(VideoThumbWidth, VideoThumbHeight), playSize = 24.dp)
        } else {
            Box(
                Modifier.size(VideoThumbWidth, VideoThumbHeight).clip(LieveShapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text(tr("Trascina qui un video\ndella cartella", "Drop a video from\nthe folder here"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.width(LieveDimens.l))
        Column(Modifier.weight(1.2f)) {
            FieldLabel(if (state.hasFolder) tr("Video in ${state.folderName}", "Videos in ${state.folderName}") else tr("Nessuna cartella", "No folder"))
            Spacer(Modifier.height(LieveDimens.xs))
            Box {
                SelectField(
                    text = state.selectedName ?: state.emptyMessage?.localized() ?: tr("Scegli un video", "Choose a video"),
                    onClick = { expanded = true },
                    accessibleLabel = tr("Video selezionato: ", "Selected video: ") + (state.selectedName ?: tr("nessuno", "none")),
                    enabled = state.videos.isNotEmpty() && !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Il menu contiene esclusivamente video della cartella attiva.
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                    state.videos.forEach { v ->
                        MenuItem(onClick = { expanded = false; controller.select(v.id) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    v.name, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (v.id == state.selectedId) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Spacer(Modifier.width(LieveDimens.m))
                                Text(
                                    v.detail.localized() + if (v.compressedCopy) tr(" · Copia compressa", " · Compressed copy") else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(LieveDimens.l))
        VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.width(LieveDimens.l))
        Column(Modifier.weight(1f)) {
            val headline = listOf(state.sizeText.localized(), state.durationText.localized()).filter { it.isNotBlank() }.joinToString("  ·  ")
            Text(headline.ifBlank { "—" }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(state.availableText.localized(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Progress(state: CompressUiState) {
    val stats = state.stats
    Subheader(tr("Avanzamento", "Progress")) {
        Text(stats.percentText.localized(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(LieveDimens.xs))
    val active = state.phase == CompressPhase.ENCODING || state.phase == CompressPhase.FINALIZING
    val barModifier = Modifier.fillMaxWidth().height(6.dp).clip(LieveShapes.small)
    if (active && stats.progress == null) {
        LinearProgressIndicator(barModifier)
    } else {
        LinearProgressIndicator(progress = { stats.progress ?: 0f }, modifier = barModifier, drawStopIndicator = {})
    }
    Spacer(Modifier.height(LieveDimens.m))
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Stat(tr("Tempo trascorso", "Elapsed time"), stats.elapsed, Modifier.weight(1f))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat(tr("Tempo residuo", "Time left"), stats.remainingTime.localized(), Modifier.weight(1f).padding(start = LieveDimens.m))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat(tr("Input residuo", "Input left"), stats.remainingInput.localized(), Modifier.weight(1f).padding(start = LieveDimens.m))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat(tr("Output scritto", "Output written"), stats.outputWritten.localized(), Modifier.weight(1f).padding(start = LieveDimens.m))
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        FieldLabel(label)
        Text(value, style = LieveTextStyles.stat, maxLines = 1)
    }
}

@Composable
private fun CompressStatus(state: CompressUiState) {
    val status = state.statusText.localized().ifBlank {
        if (!state.hasFolder) tr("Scegli una cartella con dei video.", "Choose a folder with videos.") else if (state.selectedId == null) tr("Scegli un video.", "Choose a video.") else ""
    }
    Text(status, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun CompressActions(state: CompressUiState, controller: CompressController) {
    when {
        state.canCancel || state.phase == CompressPhase.FINALIZING ->
            SecondaryButton(tr("Annulla", "Cancel"), controller::cancel, enabled = state.canCancel)
        state.canReveal ->
            PrimaryButton(state.revealLabel.localized(), controller::reveal)
        else ->
            PrimaryButton(
                tr("Comprimi", "Compress"), controller::start,
                enabled = state.canStart || (state.phase == CompressPhase.CANCELLED && state.selectedId != null),
            )
    }
}

/** Esito completo (anche su più righe) e copia del registro, che non è mostrato a schermo. */
@Composable
private fun ResultAndLog(state: CompressUiState, controller: CompressController) {
    val language = LocalLanguage.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            state.resultText?.let { StatusLine(it.localized(), state.resultKind, maxLines = 6) }
        }
        Spacer(Modifier.width(LieveDimens.m))
        SecondaryButton(
            tr("Copia registro di compressione", "Copy compression log"),
            { controller.copyLog(language) },
            enabled = state.log.isNotBlank(),
        )
    }
}
