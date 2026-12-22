package com.petito.lievestudio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LieveShapes
import com.petito.lievestudio.ui.theme.LocalLieveColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Path
import java.util.LinkedHashMap

// ------------------------------------------------------------------ Controlli segmentati

data class Segment<T>(val value: T, val label: String?, val icon: ImageVector?, val accessibleName: String)

/** Selezione esclusiva con segmento attivo pieno: testo oltre all'icona, stato esplicito. */
@Composable
fun <T> SegmentedControl(
    segments: List<Segment<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = LieveDimens.controlHeight,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    equalWidth: Boolean = true,
    iconSize: Dp = LieveDimens.iconSmall,
) {
    val shape = LieveShapes.control
    Row(
        modifier
            .height(height)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .alpha(if (enabled) 1f else 0.5f),
    ) {
        segments.forEachIndexed { index, seg ->
            val isSelected = seg.value == selected
            if (index > 0 && !isSelected && segments[index - 1].value != selected) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            }
            val bg = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
            val fg = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            Row(
                (if (equalWidth) Modifier.weight(1f) else Modifier)
                    .fillMaxHeight()
                    .background(bg)
                    .selectable(selected = isSelected, enabled = enabled, role = Role.Tab, onClick = { onSelect(seg.value) })
                    .semantics { contentDescription = seg.accessibleName }
                    .padding(horizontal = if (seg.label == null) 4.dp else LieveDimens.buttonPaddingH),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                seg.icon?.let { Icon(it, null, tint = fg, modifier = Modifier.size(iconSize)) }
                if (seg.icon != null && seg.label != null) Spacer(Modifier.width(6.dp))
                seg.label?.let { Text(it, color = fg, style = textStyle, maxLines = 1) }
            }
        }
    }
}

// ------------------------------------------------------------------ Grafica

/** Icona della testata: quadrato blu con fotografie sovrapposte. */
@Composable
fun AppBadge(size: Dp = LieveDimens.appBadge) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.24f))
            .background(Brush.verticalGradient(listOf(Color(0xFF2B95FF), Color(0xFF0062F0)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(LieveIcons.Photos, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

/** Cartella in stile sistema, colorata. */
@Composable
fun FolderGlyph(modifier: Modifier = Modifier) {
    val c = LocalLieveColors.current
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val r = CornerRadius(w * 0.08f)
        drawRoundRect(c.folderBack, Offset(0f, h * 0.08f), Size(w * 0.45f, h * 0.3f), r)
        drawRoundRect(c.folderBack, Offset(0f, h * 0.18f), Size(w, h * 0.78f), r)
        drawRoundRect(
            Brush.verticalGradient(listOf(c.folderFront, c.folderBack), startY = h * 0.3f, endY = h),
            Offset(0f, h * 0.3f), Size(w, h * 0.66f), r,
        )
    }
}

/** Bordo tratteggiato della zona di rilascio. */
fun Modifier.dashedBorder(color: Color, radius: Dp, width: Dp = 1.dp): Modifier = this.drawBehind {
    val stroke = Stroke(width = width.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f))
    drawRoundRect(color = color, style = stroke, cornerRadius = CornerRadius(radius.toPx()))
}

// ------------------------------------------------------------------ Trascinamento file

/**
 * Bersaglio di rilascio per file e cartelle dal Finder o da Esplora file. Restituisce i percorsi
 * così come forniti dal sistema; la validazione spetta ai casi d'uso.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun Modifier.fileDropTarget(onHover: (Boolean) -> Unit, onDrop: (List<Path>) -> Unit): Modifier {
    val hover by rememberUpdatedState(onHover)
    val drop by rememberUpdatedState(onDrop)
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) = hover(true)
            override fun onExited(event: DragAndDropEvent) = hover(false)
            override fun onEnded(event: DragAndDropEvent) = hover(false)
            override fun onDrop(event: DragAndDropEvent): Boolean {
                hover(false)
                val t = event.awtTransferable
                if (!t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
                @Suppress("UNCHECKED_CAST")
                val files = runCatching { t.getTransferData(DataFlavor.javaFileListFlavor) as List<File> }.getOrNull() ?: return false
                drop(files.map { it.toPath() })
                return true
            }
        }
    }
    return this.dragAndDropTarget(shouldStartDragAndDrop = { true }, target = target)
}

// ------------------------------------------------------------------ Miniature

/**
 * Cache in memoria delle miniature con limite in byte; la chiave è legata a file, dimensione,
 * mtime e sessione, quindi si invalida dopo ogni modifica.
 */
class ThumbnailCache(
    private val loader: suspend (Path, MediaKind) -> ByteArray?,
    private val maxBytes: Long = 96L * 1024 * 1024,
) {
    private val map = LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true)
    private var bytes = 0L

    @Synchronized
    private fun cached(key: String): Pair<Boolean, ImageBitmap?> =
        if (map.containsKey(key)) true to map[key] else false to null

    @Synchronized
    private fun put(key: String, image: ImageBitmap?) {
        map.put(key, image)?.let { bytes -= weight(it) }
        bytes += image?.let { weight(it) } ?: 0
        val it = map.entries.iterator()
        while (bytes > maxBytes && it.hasNext()) {
            val e = it.next()
            bytes -= e.value?.let { v -> weight(v) } ?: 0
            it.remove()
        }
    }

    private fun weight(i: ImageBitmap): Long = i.width.toLong() * i.height * 4

    fun peek(key: String): ImageBitmap? = cached(key).second

    suspend fun load(key: String, path: Path, kind: MediaKind): ImageBitmap? {
        val (hit, value) = cached(key)
        if (hit) return value
        val encoded = loader(path, kind)
        val image = encoded?.let {
            withContext(Dispatchers.Default) {
                runCatching { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull()
            }
        }
        put(key, image)
        return image
    }
}

val LocalThumbnails = staticCompositionLocalOf<ThumbnailCache?> { null }

private sealed interface ThumbState {
    data object Loading : ThumbState
    data object Missing : ThumbState
    data class Ready(val image: ImageBitmap) : ThumbState
}

/** Miniatura con proporzioni preservate e "play" sui video; segnaposto esplicito se manca il decoder. */
@Composable
fun MediaThumbnail(
    key: String,
    path: Path,
    kind: MediaKind,
    modifier: Modifier = Modifier,
    playSize: Dp = 14.dp,
) {
    val cache = LocalThumbnails.current
    val state by produceState<ThumbState>(cache?.peek(key)?.let { ThumbState.Ready(it) } ?: ThumbState.Loading, key) {
        if (value is ThumbState.Ready) return@produceState
        val img = cache?.load(key, path, kind)
        value = if (img != null) ThumbState.Ready(img) else ThumbState.Missing
    }
    Box(modifier.clip(LieveShapes.small).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        when (val s = state) {
            is ThumbState.Ready -> Image(s.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            ThumbState.Loading -> Unit
            ThumbState.Missing -> Icon(
                LieveIcons.Image, contentDescription = "Anteprima non disponibile",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(LieveDimens.iconSmall),
            )
        }
        if (kind == MediaKind.VIDEO) {
            Box(
                Modifier.align(if (playSize < 30.dp) Alignment.BottomEnd else Alignment.Center)
                    .padding(if (playSize < 30.dp) 2.dp else 0.dp)
                    .size(playSize).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(LieveIcons.Play, contentDescription = "Video", tint = Color.White, modifier = Modifier.size(playSize * 0.62f))
            }
        }
    }
}

// ------------------------------------------------------------------ Campi compatti

/**
 * Campo compatto con icona, testo modificabile e frecce su/giù. Le frecce da tastiera
 * incrementano; il testo errato resta visibile ma il bordo segnala l'errore.
 */
@Composable
fun StepperField(
    value: String,
    onValueChange: (String) -> Unit,
    onStep: (Int) -> Unit,
    accessibleLabel: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    onLeadingClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    numeric: Boolean = false,
    placeholder: String = "",
) {
    val colors = MaterialTheme.colorScheme
    val borderColor = when {
        isError -> colors.error
        else -> colors.outline
    }
    val shape = LieveShapes.control
    Row(
        modifier
            .height(LieveDimens.controlHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .border(if (isError) 1.5.dp else 1.dp, borderColor, shape)
            .background(colors.surface)
            .padding(start = LieveDimens.s, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                leadingIcon, contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(LieveDimens.iconSmall).then(
                    if (onLeadingClick != null && enabled) Modifier.clickable(onClick = onLeadingClick) else Modifier,
                ),
            )
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
                modifier = Modifier
                    .semantics { contentDescription = accessibleLabel }
                    .onPreviewKeyEvent { ev ->
                        if (!enabled || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.DirectionUp -> { onStep(1); true }
                            Key.DirectionDown -> { onStep(-1); true }
                            else -> false
                        }
                    },
            )
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, color = colors.onSurfaceVariant.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Column(Modifier.width(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                LieveIcons.ChevronUp, contentDescription = "Aumenta $accessibleLabel",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(12.dp).clickable(enabled = enabled) { onStep(1) },
            )
            Icon(
                LieveIcons.ChevronDown, contentDescription = "Diminuisci $accessibleLabel",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(12.dp).clickable(enabled = enabled) { onStep(-1) },
            )
        }
    }
}

// ------------------------------------------------------------------ Testi di stato

/** Esito con icona e testo: lo stato non è affidato al solo colore. */
@Composable
fun StatusLine(text: String, kind: MessageKind, modifier: Modifier = Modifier, maxLines: Int = 2) {
    val c = LocalLieveColors.current
    val (icon, tint) = when (kind) {
        MessageKind.SUCCESS -> LieveIcons.CheckCircle to c.success
        MessageKind.WARNING -> LieveIcons.Warning to c.warning
        MessageKind.ERROR -> LieveIcons.Error to c.danger
        MessageKind.INFO -> LieveIcons.Info to MaterialTheme.colorScheme.primary
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(LieveDimens.iconStatus))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun TableHeaderCell(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
}

/** Piccolo pulsante quadrato con icona (＋ / −). */
@Composable
fun SquareIconButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = LieveShapes.control,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.size(LieveDimens.controlHeight).alpha(if (enabled) 1f else 0.45f)
            .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(LieveDimens.iconSmall))
        }
    }
}

/** Stato di trascinamento per la zona di rilascio. */
class HoverState {
    var hovering by mutableStateOf(false)
}
