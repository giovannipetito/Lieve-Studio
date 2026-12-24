package com.petito.lievestudio.ui.window

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.application.port.ThemePreference
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.components.LieveIcons
import com.petito.lievestudio.ui.components.MenuItem
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.SelectField
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LieveShapes

private val LanguageFieldWidth = 136.dp

/** Ingranaggio della testata: apre il pannello con tema e lingua. Le scelte hanno effetto immediato. */
@Composable
internal fun SettingsMenu(
    theme: ThemePreference?,
    onTheme: (ThemePreference) -> Unit,
    language: Language,
    onLanguage: (Language) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val title = Res.string.settings_title.localized()
    Box {
        Surface(
            onClick = { open = true },
            shape = LieveShapes.control,
            color = if (open) colors.primaryContainer else Color.Transparent,
            contentColor = if (open) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.size(LieveDimens.controlHeight).semantics { contentDescription = title },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(LieveIcons.Settings, contentDescription = null, modifier = Modifier.size(LieveDimens.iconSettings))
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            offset = DpOffset(0.dp, 6.dp),
            shape = MaterialTheme.shapes.large,
            containerColor = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outline),
        ) {
            Column(Modifier.width(LieveDimens.settingsMenuWidth).padding(horizontal = LieveDimens.m, vertical = LieveDimens.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(LieveDimens.s))
                SettingRow(Res.string.settings_theme.localized()) { ThemeSwitch(theme, onTheme) }
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = colors.outlineVariant)
                SettingRow(Res.string.settings_language.localized()) { LanguageSelect(language, onLanguage) }
            }
        }
    }
}

@Composable
private fun SettingRow(label: String, control: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(LieveDimens.controlHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        control()
    }
}

@Composable
private fun ThemeSwitch(theme: ThemePreference?, onTheme: (ThemePreference) -> Unit) {
    val dark = theme == ThemePreference.DARK || (theme == null && isSystemInDarkTheme())
    SegmentedControl(
        segments = listOf(
            Segment(ThemePreference.LIGHT, null, LieveIcons.Sun, Res.string.settings_theme_light.localized()),
            Segment(ThemePreference.DARK, null, LieveIcons.Moon, Res.string.settings_theme_dark.localized()),
        ),
        selected = if (dark) ThemePreference.DARK else ThemePreference.LIGHT,
        onSelect = onTheme,
        modifier = Modifier.width(64.dp),
    )
}

@Composable
private fun LanguageSelect(language: Language, onLanguage: (Language) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        SelectField(
            text = language.nativeName,
            onClick = { expanded = true },
            accessibleLabel = Res.string.settings_language.localized() + ": ${language.nativeName}",
            modifier = Modifier.width(LanguageFieldWidth),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(LanguageFieldWidth),
            shape = LieveShapes.control,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Language.entries.forEach { option ->
                MenuItem(onClick = { expanded = false; onLanguage(option) }, selected = option == language) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(option.nativeName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (option == language) {
                            Icon(LieveIcons.Check, contentDescription = Res.string.selected.localized(), modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
    }
}
