package com.petito.lievestudio

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.petito.lievestudio.application.folder.LoadThumbnail
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.OsFamily
import com.petito.lievestudio.application.port.ThemePreference
import androidx.compose.runtime.remember
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.loc
import com.petito.lievestudio.di.MainWindowScope
import com.petito.lievestudio.di.WindowFrameHolder
import com.petito.lievestudio.di.appModules
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.WindowController
import com.petito.lievestudio.ui.components.LieveIcons
import com.petito.lievestudio.ui.components.LocalThumbnails
import com.petito.lievestudio.ui.components.ThumbnailCache
import com.petito.lievestudio.ui.theme.LieveTheme
import com.petito.lievestudio.ui.window.MainContent
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.awt.Dimension
import java.util.Locale
import java.awt.GraphicsEnvironment

fun main(args: Array<String>) {
    val host = HostPlatform.current()
    if (host.os == OsFamily.MAC) {
        // Prima dell'inizializzazione di AWT: nome nel menu dell'app e barra dei menu di sistema.
        System.setProperty("apple.awt.application.name", "Lieve Studio")
        System.setProperty("apple.laf.useScreenMenuBar", "true")
    }

    // Grafo DI costruito in un solo punto. Solo l'avvio conosce le implementazioni concrete.
    val koin = startKoin { modules(appModules(host)) }.koin
    val windowScope = koin.createScope<MainWindowScope>("main-window")
    val controller = windowScope.get<WindowController>()
    val numbering = windowScope.get<NumberingController>()
    val dates = windowScope.get<DatesController>()
    val compress = windowScope.get<CompressController>()
    val messages = windowScope.get<MessageCenter>()
    val clipboard = koin.get<ClipboardPort>()
    val frameHolder = koin.get<WindowFrameHolder>()
    val loadThumbnail = koin.get<LoadThumbnail>()
    val thumbnails = ThumbnailCache({ path, kind -> loadThumbnail(path, kind, 240) })

    fun shutdown() {
        numbering.close(); dates.close(); compress.close(); controller.close()
        windowScope.close()
        stopKoin()
    }

    // Una cartella passata all'avvio (es. "Apri con") viene aperta come un rilascio sulla testata.
    args.firstOrNull { !it.startsWith("-psn") }?.let { arg ->
        runCatching { java.nio.file.Path.of(arg) }.getOrNull()?.let { controller.dropOnHeader(listOf(it)) }
    }

    application {
        val windowState = rememberWindowState(size = initialSize(), position = WindowPosition(Alignment.Center))
        val ui by controller.state.collectAsState()
        val exit = { shutdown(); exitApplication() }

        Window(
            onCloseRequest = { if (controller.requestClose()) exit() },
            title = "Lieve Studio",
            state = windowState,
            icon = rememberVectorPainter(LieveIcons.Logo),
        ) {
            val uiScope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(MIN_WIDTH, MIN_HEIGHT)
                frameHolder.frame = window
                if (host.os == OsFamily.MAC) {
                    // Pulsanti nativi del Mac sopra la testata; su Windows resta la barra standard.
                    window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                    window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                    window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                }
            }
            LaunchedEffect(ui.exitNow) { if (ui.exitNow) exit() }

            val lang = ui.language
            // Testi e calendario dei componenti di sistema (selettore data, menu contestuali) nella stessa lingua.
            remember(lang) { Locale.setDefault(if (lang == Language.EN) Locale.UK else Locale.ITALY) }
            val primary = host.os == OsFamily.MAC
            MenuBar {
                Menu("File", mnemonic = 'F') {
                    Item(loc("Apri cartella…", "Open folder…")[lang], shortcut = KeyShortcut(Key.O, meta = primary, ctrl = !primary), onClick = controller::browse)
                    Item(loc("Aggiorna cartella", "Refresh folder")[lang], shortcut = KeyShortcut(Key.R, meta = primary, ctrl = !primary), onClick = controller::refresh)
                }
                Menu(loc("Vista", "View")[lang], mnemonic = 'V') {
                    Item(Tab.NUMBERING.label[lang], shortcut = KeyShortcut(Key.One, meta = primary, ctrl = !primary)) { controller.selectTab(Tab.NUMBERING) }
                    Item(Tab.DATES.label[lang], shortcut = KeyShortcut(Key.Two, meta = primary, ctrl = !primary)) { controller.selectTab(Tab.DATES) }
                    Item(Tab.COMPRESS.label[lang], shortcut = KeyShortcut(Key.Three, meta = primary, ctrl = !primary)) { controller.selectTab(Tab.COMPRESS) }
                    Separator()
                    Item(loc("Tema chiaro", "Light theme")[lang]) { controller.setTheme(ThemePreference.LIGHT) }
                    Item(loc("Tema scuro", "Dark theme")[lang]) { controller.setTheme(ThemePreference.DARK) }
                }
            }

            // Tema letto prima del primo disegno: nessun lampo del tema opposto.
            val dark = when (ui.theme) {
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
                null -> isSystemInDarkTheme()
            }
            LieveTheme(dark) {
                CompositionLocalProvider(LocalThumbnails provides thumbnails) {
                    MainContent(
                        window = controller,
                        numbering = numbering,
                        dates = dates,
                        compress = compress,
                        copyText = { text ->
                            clipboard.copy(text)
                            messages.show(loc("Percorso copiato.", "Path copied."))
                        },
                        leadingInset = 0.dp,
                        // Mac: la testata sta sotto la barra del titolo trasparente, quindi ne assume i
                        // comportamenti: trascinamento della finestra e doppio clic come da Impostazioni.
                        onHeaderDoubleClick = if (host.os == OsFamily.MAC) {
                            { uiScope.launch { onTitleBarDoubleClick(window, windowState) } }
                        } else {
                            null
                        },
                        headerContainer = if (host.os == OsFamily.MAC) {
                            { content -> WindowDraggableArea { content() } }
                        } else {
                            { content -> content() }
                        },
                    )
                }
            }
        }
    }
}

private const val MIN_WIDTH = 760
private const val MIN_HEIGHT = 560

/** 920 × 710 dp iniziali (layout compatto), limitati allo spazio disponibile. */
private fun initialSize(): DpSize {
    val bounds = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
    val w = bounds?.width?.coerceAtMost(920) ?: 920
    val h = bounds?.height?.coerceAtMost(710) ?: 710
    return DpSize(w.dp, h.dp)
}

/** Azione del doppio clic sulla barra del titolo scelta in Impostazioni di Sistema → Scrivania e Dock. */
private enum class TitleBarAction { ZOOM, MINIMIZE, NONE }

private suspend fun titleBarAction(): TitleBarAction = withContext(Dispatchers.IO) {
    fun read(key: String): String? = runCatching {
        val p = ProcessBuilder("/usr/bin/defaults", "read", "-g", key).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0) out else null
    }.getOrNull()
    when (read("AppleActionOnDoubleClick")) {
        "Minimize" -> TitleBarAction.MINIMIZE
        "None" -> TitleBarAction.NONE
        "Maximize", "Fill" -> TitleBarAction.ZOOM
        // Chiave storica: 1 = riduci nel Dock. Senza preferenze macOS ingrandisce.
        else -> if (read("AppleMiniaturizeOnDoubleClick") == "1") TitleBarAction.MINIMIZE else TitleBarAction.ZOOM
    }
}

/**
 * Doppio clic sulla testata: ingrandisce o ripristina la finestra come la barra del titolo di
 * Android Studio. Se macOS ha già gestito il clic nella fascia nativa (dimensioni cambiate),
 * non si interviene, così non c'è un doppio ingrandimento.
 */
private suspend fun onTitleBarDoubleClick(frame: java.awt.Window, state: WindowState) {
    val before = frame.bounds
    val action = titleBarAction()
    delay(150)
    if (frame.bounds != before) return
    when (action) {
        TitleBarAction.ZOOM -> state.placement =
            if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized
        TitleBarAction.MINIMIZE -> state.isMinimized = true
        TitleBarAction.NONE -> Unit
    }
}
