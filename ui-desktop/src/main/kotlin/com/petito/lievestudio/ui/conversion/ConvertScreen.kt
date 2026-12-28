package com.petito.lievestudio.ui.conversion

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.petito.lievestudio.presentation.conversion.ConvertController
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.components.AllFilesCheckbox
import com.petito.lievestudio.ui.components.ButtonGap
import com.petito.lievestudio.ui.components.MediaTable
import com.petito.lievestudio.ui.components.NoFolderHint
import com.petito.lievestudio.ui.components.OperationStatus
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.localized

@Composable
fun ConvertScreen(controller: ConvertController) {
    val state by controller.state.collectAsState()
    TabScaffold(
        leading = { AllFilesCheckbox(state.allFiles, state.editable, controller::setAll) },
        status = { OperationStatus(state.progress, state.cancelling, state.summary) },
        actions = {
            if (state.running) {
                SecondaryButton(Res.string.cancel.localized(), controller::cancel, enabled = !state.cancelling)
            } else {
                SecondaryButton(Res.string.discard_changes.localized(), controller::discardChanges, enabled = state.pending)
                ButtonGap()
                PrimaryButton(state.convertLabel.localized(), controller::start, enabled = state.canConvert)
            }
        },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.hasFolder) {
                MediaTable(state.rows, Res.string.convert_column_current.localized(), Res.string.convert_column_new.localized(), controller::toggleFile)
            } else {
                NoFolderHint()
            }
        }
    }
}
