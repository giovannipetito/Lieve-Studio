package com.petito.lievestudio.ui.compression

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.petito.lievestudio.ui.components.Panel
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
import com.petito.lievestudio.ui.theme.LocalLieveColors

private val VideoThumbWidth = 128.dp
private val VideoThumbHeight = 72.dp

@Composable
fun CompressScreen(controller: CompressController) {
    val state by controller.state.collectAsState()
    TabScaffold(
        title = "Comprimi video",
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
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Il registro occupa lo spazio rimanente; sotto una certa altezza l'insieme scorre.
            val logHeight = maxOf(maxHeight - 250.dp, 120.dp)
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp)) {
                VideoCard(state, controller)
                state.toolProblem?.let { StatusLine(it, MessageKind.ERROR, Modifier.padding(top = LieveDimens.s)) }
                Spacer(Modifier.height(LieveDimens.m))
                Progress(state)
                Spacer(Modifier.height(LieveDimens.m))
                LogSection(state, controller, logHeight)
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
                Text("Trascina qui un video\ndella cartella", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.width(LieveDimens.l))
        Column(Modifier.weight(1.2f)) {
            FieldLabel(if (state.hasFolder) "Video in ${state.folderName}" else "Nessuna cartella")
            Spacer(Modifier.height(LieveDimens.xs))
            Box {
                SelectField(
                    text = state.selectedName ?: state.emptyMessage ?: "Scegli un video",
                    onClick = { expanded = true },
                    accessibleLabel = "Video selezionato: ${state.selectedName ?: "nessuno"}",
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
                                    v.detail + if (v.compressedCopy) " · Copia compressa" else "",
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
            val headline = listOf(state.sizeText, state.durationText).filter { it.isNotBlank() }.joinToString("  ·  ")
            Text(headline.ifBlank { "—" }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(state.availableText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Progress(state: CompressUiState) {
    val stats = state.stats
    Subheader("Avanzamento") {
        Text(stats.percentText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Stat("Tempo trascorso", stats.elapsed, Modifier.weight(1f))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat("Tempo residuo", stats.remainingTime, Modifier.weight(1f).padding(start = LieveDimens.m))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat("Input residuo", stats.remainingInput, Modifier.weight(1f).padding(start = LieveDimens.m))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Stat("Output scritto", stats.outputWritten, Modifier.weight(1f).padding(start = LieveDimens.m))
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
    val status = state.statusText.ifBlank {
        if (!state.hasFolder) "Scegli una cartella con dei video." else if (state.selectedId == null) "Scegli un video." else ""
    }
    Column {
        Text(status, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        state.resultText?.takeIf { it != state.statusText }?.let {
            StatusLine(it, state.resultKind, maxLines = 1)
        }
    }
}

@Composable
private fun CompressActions(state: CompressUiState, controller: CompressController) {
    when {
        state.canCancel || state.phase == CompressPhase.FINALIZING ->
            SecondaryButton("Annulla", controller::cancel, enabled = state.canCancel)
        state.canReveal ->
            PrimaryButton(state.revealLabel, controller::reveal)
        else ->
            PrimaryButton(
                "Comprimi", controller::start,
                enabled = state.canStart || (state.phase == CompressPhase.CANCELLED && state.selectedId != null),
            )
    }
}

@Composable
private fun LogSection(state: CompressUiState, controller: CompressController, height: androidx.compose.ui.unit.Dp) {
    Subheader("Registro di compressione") {
        SecondaryButton("Copia registro", controller::copyLog, enabled = state.log.isNotBlank())
    }
    Spacer(Modifier.height(LieveDimens.xs))
    val scroll = rememberScrollState()
    // Segue la coda solo se l'utente è già in fondo: non si forza lo scorrimento durante la lettura.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(scroll.value, scroll.maxValue) {
        if (!scroll.isScrollInProgress) follow = scroll.value >= scroll.maxValue - 24
    }
    LaunchedEffect(state.log) {
        if (follow) scroll.scrollTo(scroll.maxValue)
    }
    Panel(Modifier.fillMaxWidth().height(height).background(LocalLieveColors.current.tableHeader.copy(alpha = 0.4f))) {
        Box(Modifier.fillMaxSize()) {
            SelectionContainer {
                Text(
                    state.log.ifBlank { "Il registro mostrerà origine, destinazione, preset, CRF, versione di FFmpeg, avvisi e codice di uscita." },
                    style = LieveTextStyles.mono,
                    color = if (state.log.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().verticalScroll(scroll).padding(LieveDimens.m),
                )
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
        }
    }
}
