package com.petito.lievestudio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LieveShapes
import com.petito.lievestudio.ui.theme.LocalLieveColors

// ------------------------------------------------------------------ Struttura comune dei tab

/**
 * Struttura unica dei tre tab: riga dei controlli sempre alla stessa altezza (controlli a
 * sinistra, eventuale testo di stato o azione secondaria a destra), contenuto, barra delle azioni fissa in basso
 * (stato a sinistra, pulsanti a destra con il primario per ultimo).
 */
@Composable
fun TabScaffold(
    modifier: Modifier = Modifier,
    /** false: il contenuto parte subito sotto la zona di rilascio e dispone da sé la prima riga di controlli. */
    toolbar: Boolean = true,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    /** Avvisi nello spazio tra i controlli e la tabella: uno solo non la sposta. */
    notices: @Composable ColumnScope.() -> Unit = {},
    status: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().padding(horizontal = LieveDimens.screenPadding)) {
        if (toolbar) {
            Row(
                Modifier.padding(top = LieveDimens.folderBarGap).fillMaxWidth().height(LieveDimens.controlHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = leading)
                Spacer(Modifier.width(LieveDimens.m))
                Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
            }
            Column(
                Modifier.fillMaxWidth().padding(bottom = LieveDimens.contentGap).heightIn(min = LieveDimens.addRowHeight),
                verticalArrangement = Arrangement.Center,
                content = notices,
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(bottom = LieveDimens.actionBarGap),
            verticalArrangement = Arrangement.spacedBy(LieveDimens.contentGap),
            content = content,
        )
        Row(
            Modifier.fillMaxWidth().height(LieveDimens.actionBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = status)
            Spacer(Modifier.width(LieveDimens.m))
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** Spazio orizzontale standard tra pulsanti affiancati. */
@Composable
fun ButtonGap() = Spacer(Modifier.width(LieveDimens.s))

// ------------------------------------------------------------------ Pulsanti compatti

private val ButtonPadding = PaddingValues(horizontal = LieveDimens.buttonPaddingH, vertical = 0.dp)

/** Pulsante primario compatto (28 dp). */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = LieveShapes.control,
        contentPadding = ButtonPadding,
        modifier = modifier.height(LieveDimens.controlHeight),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** Pulsante secondario con bordo, opzionalmente con icona. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = LieveShapes.control,
        contentPadding = ButtonPadding,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = modifier.height(LieveDimens.controlHeight),
    ) {
        icon?.let {
            Icon(it, null, Modifier.size(LieveDimens.iconSmall))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Pulsante testuale compatto (dialoghi, azioni minori). */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = LieveShapes.control,
        contentPadding = ButtonPadding,
        modifier = Modifier.height(LieveDimens.controlHeight),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** Selettore a tendina chiuso: testo e frecce su/giù, stessa altezza degli altri controlli. */
@Composable
fun SelectField(
    text: String,
    onClick: () -> Unit,
    accessibleLabel: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = LieveShapes.control,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.height(LieveDimens.controlHeight).alpha(if (enabled) 1f else 0.45f)
            .semantics { contentDescription = accessibleLabel },
    ) {
        Row(Modifier.padding(start = LieveDimens.s, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(LieveIcons.ChevronUp, null, Modifier.size(10.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(LieveIcons.ChevronDown, null, Modifier.size(10.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Voce di menu compatta. */
@Composable
fun MenuItem(onClick: () -> Unit, selected: Boolean = false, content: @Composable () -> Unit) {
    DropdownMenuItem(
        text = content,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = LieveDimens.m),
        modifier = Modifier.height(30.dp)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent),
    )
}

// ------------------------------------------------------------------ Tabelle e pannelli

/** Telaio comune delle tabelle: bordo, raggio, intestazione e divisore identici ovunque. */
@Composable
fun TableFrame(
    modifier: Modifier = Modifier,
    header: @Composable RowScope.() -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalLieveColors.current
    Column(
        modifier.clip(LieveShapes.panel).border(1.dp, MaterialTheme.colorScheme.outlineVariant, LieveShapes.panel),
    ) {
        Row(
            Modifier.fillMaxWidth().background(c.tableHeader).height(LieveDimens.tableHeaderHeight)
                .padding(horizontal = LieveDimens.m),
            verticalAlignment = Alignment.CenterVertically,
            content = header,
        )
        HorizontalDivider(color = c.rowDivider)
        body()
    }
}

/** Spazio a destra per la barra di scorrimento: sta dentro le righe, che arrivano fino al bordo della tabella. */
val ScrollbarSpace = 8.dp

/** Larghezza dell'ultima colonna: casella di selezione o, in Rinominare, numero. */
val CheckColumnWidth = 40.dp

/** "Tutti i file": stessa casella in Convertire, Comprimere e Datare. */
@Composable
fun AllFilesCheckbox(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.height(LieveDimens.controlHeight).clip(LieveShapes.small)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.size(20.dp).scale(0.8f))
        Spacer(Modifier.width(4.dp))
        Text(Res.string.all_files.localized(), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

/** Casella di una riga: si può premere in tutta l'altezza della colonna. */
@Composable
fun FileCheckbox(fileName: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val description = Res.string.select_file.localized(fileName)
    Box(
        Modifier.width(CheckColumnWidth).fillMaxHeight()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.size(20.dp).scale(0.8f))
    }
}

/** Pannello con bordo per contenuti non tabellari (risultati, registro). */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(LieveShapes.panel).border(1.dp, MaterialTheme.colorScheme.outlineVariant, LieveShapes.panel),
        content = content,
    )
}

@Composable
fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Invito iniziale senza cartella: al centro dell'area del tab, quindi nello stesso punto in ogni tab che lo mostra. */
@Composable
fun NoFolderHint() = EmptyHint(Res.string.folder_start_hint.localized())
