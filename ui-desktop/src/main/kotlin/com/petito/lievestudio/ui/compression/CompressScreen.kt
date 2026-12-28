package com.petito.lievestudio.ui.compression

import com.petito.lievestudio.ui.components.MediaTable
import com.petito.lievestudio.ui.components.OperationStatus
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.components.AllFilesCheckbox
import com.petito.lievestudio.ui.components.ButtonGap
import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.NoFolderHint
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.localized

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
        status = { OperationStatus(state.progress, state.cancelling, state.summary) },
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
            if (state.hasFolder) {
                MediaTable(state.rows, Res.string.compress_column_current.localized(), Res.string.compress_column_new.localized(), controller::toggleFile)
            } else {
                NoFolderHint()
            }
        }
    }
}
