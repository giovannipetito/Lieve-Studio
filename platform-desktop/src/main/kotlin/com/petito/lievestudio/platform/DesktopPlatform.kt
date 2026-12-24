package com.petito.lievestudio.platform

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.DesktopShell
import com.petito.lievestudio.application.port.FolderPicker
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.OsFamily
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.UIManager

/** Directory per utente per i dati di recupero, fuori dalla cartella dei media (§9.1). */
object AppDirectories {
    fun dataDirectory(host: HostPlatform): Path {
        val home = Path.of(System.getProperty("user.home"))
        return when (host.os) {
            OsFamily.MAC -> home.resolve("Library/Application Support/Lieve Studio")
            OsFamily.WINDOWS -> (System.getenv("LOCALAPPDATA")?.let { Path.of(it) } ?: home.resolve("AppData/Local"))
                .resolve("Lieve Studio")
            OsFamily.OTHER -> home.resolve(".local/share/lieve-studio")
        }
    }

    fun recoveryDirectory(host: HostPlatform): Path = dataDirectory(host).resolve("recovery")
}

/** Dialogo nativo per directory. Su Mac il FileDialog di sistema, su Windows quello di Swing con aspetto di sistema. */
class AwtFolderPicker(
    private val host: HostPlatform,
    private val language: () -> Language,
    private val parent: () -> Frame?,
) : FolderPicker {
    override suspend fun pickFolder(initial: Path?): Path? = withContext(Dispatchers.Swing) {
        val title = Res.string.choose_folder.text()[language()]
        if (host.os == OsFamily.MAC) {
            val previous = System.getProperty("apple.awt.fileDialogForDirectories")
            System.setProperty("apple.awt.fileDialogForDirectories", "true")
            try {
                val dialog = FileDialog(parent(), title, FileDialog.LOAD)
                initial?.let { dialog.directory = it.toString() }
                dialog.isVisible = true
                val dir = dialog.directory
                val file = dialog.file
                if (dir == null || file == null) null else Path.of(dir, file)
            } finally {
                if (previous == null) System.clearProperty("apple.awt.fileDialogForDirectories")
                else System.setProperty("apple.awt.fileDialogForDirectories", previous)
            }
        } else {
            runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
            val chooser = JFileChooser(initial?.toFile()).apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = title
                isAcceptAllFileFilterUsed = false
            }
            if (chooser.showOpenDialog(parent()) == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.toPath() else null
        }
    }
}

/** "Mostra nel Finder" / "Mostra in Esplora file" con selezione del file. Nessuna shell. */
class SystemDesktopShell(private val host: HostPlatform) : DesktopShell {
    override val revealLabel: Localized
        get() = when (host.os) {
            OsFamily.MAC -> Res.string.show_in_finder.text()
            OsFamily.WINDOWS -> Res.string.show_in_explorer.text()
            OsFamily.OTHER -> Res.string.show_in_folder.text()
        }

    override fun reveal(file: Path): Boolean {
        if (!Files.exists(file)) return false
        val command = when (host.os) {
            OsFamily.MAC -> listOf("/usr/bin/open", "-R", file.toString())
            OsFamily.WINDOWS -> listOf(
                (System.getenv("SystemRoot") ?: "C:\\Windows") + "\\explorer.exe", "/select,", file.toString(),
            )
            OsFamily.OTHER -> listOf("xdg-open", file.parent.toString())
        }
        return start(command)
    }

    override fun openFolder(folder: Path): Boolean {
        if (!Files.isDirectory(folder)) return false
        return when (host.os) {
            // Finder esplicito: riusa la finestra già aperta e non avvia mai una cartella che sembra un'app.
            OsFamily.MAC -> start(listOf("/usr/bin/open", "-a", "Finder", folder.toString()))
            // L'apertura di sistema riusa la finestra esistente; explorer.exe ne creerebbe sempre una nuova.
            OsFamily.WINDOWS -> runCatching { Desktop.getDesktop().open(folder.toFile()); true }.getOrDefault(false)
            OsFamily.OTHER -> start(listOf("xdg-open", folder.toString()))
        }
    }

    private fun start(command: List<String>): Boolean = runCatching {
        ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        true
    }.getOrDefault(false)
}

class AwtClipboard : ClipboardPort {
    override fun copy(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}
