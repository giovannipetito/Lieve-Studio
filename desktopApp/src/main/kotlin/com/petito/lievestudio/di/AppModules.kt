package com.petito.lievestudio.di

import com.petito.lievestudio.application.conversion.ConvertFiles
import com.petito.lievestudio.application.port.MediaConverter
import com.petito.lievestudio.infrastructure.conversion.ToolMediaConverter
import com.petito.lievestudio.presentation.conversion.ConvertController
import com.petito.lievestudio.application.compression.CompressFiles
import com.petito.lievestudio.application.compression.ProbeVideo
import com.petito.lievestudio.application.dates.ApplyDates
import com.petito.lievestudio.application.dates.PreviewDates
import com.petito.lievestudio.application.dates.ReadMediaDetails
import com.petito.lievestudio.application.folder.ClassifyFolderDrop
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.folder.LoadThumbnail
import com.petito.lievestudio.application.folder.PickFolder
import com.petito.lievestudio.application.numbering.ApplyRenamePlan
import com.petito.lievestudio.application.numbering.BuildRenamePlan
import com.petito.lievestudio.application.numbering.RecoverInterruptedRename
import com.petito.lievestudio.application.numbering.RenameHistory
import com.petito.lievestudio.application.numbering.TwoPhaseRenamer
import com.petito.lievestudio.application.numbering.UndoRenames
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.DesktopShell
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.FileTimeWriter
import com.petito.lievestudio.application.port.FolderPicker
import com.petito.lievestudio.application.port.FolderWatcher
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.MediaCatalog
import com.petito.lievestudio.application.port.MetadataReader
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.application.port.MonotonicClock
import com.petito.lievestudio.application.port.OsFamily
import com.petito.lievestudio.application.port.PhotoCompressor
import com.petito.lievestudio.application.port.PathPolicy
import com.petito.lievestudio.application.port.PreferencesStore
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.application.port.ThumbnailProvider
import com.petito.lievestudio.application.port.ToolInventory
import com.petito.lievestudio.application.port.VideoEncoder
import com.petito.lievestudio.application.port.VideoProbePort
import com.petito.lievestudio.application.port.ZoneProvider
import com.petito.lievestudio.application.preferences.CopyOperationLog
import com.petito.lievestudio.application.preferences.LanguageSettings
import com.petito.lievestudio.application.preferences.ThemeSettings
import com.petito.lievestudio.infrastructure.filesystem.NioFileOperations
import com.petito.lievestudio.infrastructure.filesystem.NioFileTimeWriter
import com.petito.lievestudio.infrastructure.filesystem.NioFolderWatcher
import com.petito.lievestudio.infrastructure.filesystem.NioMediaCatalog
import com.petito.lievestudio.infrastructure.filesystem.NioPathPolicy
import com.petito.lievestudio.infrastructure.filesystem.SystemMonotonicClock
import com.petito.lievestudio.infrastructure.filesystem.SystemZoneProvider
import com.petito.lievestudio.infrastructure.journal.FileRenameJournal
import com.petito.lievestudio.infrastructure.metadata.ExifToolMetadataReader
import com.petito.lievestudio.infrastructure.metadata.ExifToolMetadataWriter
import com.petito.lievestudio.infrastructure.photo.ToolPhotoCompressor
import com.petito.lievestudio.infrastructure.preferences.JavaPreferencesStore
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.thumbnail.CompositeThumbnailProvider
import com.petito.lievestudio.infrastructure.tools.ToolInventoryImpl
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.infrastructure.video.FfmpegVideoEncoder
import com.petito.lievestudio.infrastructure.video.FfprobeVideoProbe
import com.petito.lievestudio.platform.AppDirectories
import com.petito.lievestudio.platform.AwtClipboard
import com.petito.lievestudio.platform.AwtFolderPicker
import com.petito.lievestudio.platform.SystemDesktopShell
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.Navigation
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.WindowController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.swing.Swing
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.awt.Frame

/** Tipo che identifica lo scope Koin della finestra principale. */
class MainWindowScope

/** Riferimento alla finestra AWT per i dialoghi nativi; impostato dall'avvio. */
class WindowFrameHolder {
    @Volatile
    var frame: Frame? = null
}

private val WINDOW_SCOPE = named("windowCoroutineScope")

/** Durata applicazione: preferenze, risolutore strumenti, runner, dispatcher. */
val coreModule = module {
    single { HostPlatform.current() }
    single { AppDispatchers(main = Dispatchers.Swing, io = Dispatchers.IO, default = Dispatchers.Default) }
    single { ProcessRunner(get<AppDispatchers>().io) }
    single { ToolLocator(get()) }
    single<ToolInventory> { ToolInventoryImpl(get(), get(), get()) }
    single<PreferencesStore> { JavaPreferencesStore() }
    single { ThemeSettings(get()) }
    single { LanguageSettings(get()) }
    single<ZoneProvider> { SystemZoneProvider() }
    single<MonotonicClock> { SystemMonotonicClock() }
}

val filesystemModule = module {
    single<MediaCatalog> { NioMediaCatalog() }
    single<FolderWatcher> { NioFolderWatcher() }
    single<PathPolicy> { NioPathPolicy() }
    single<FileOperations> { NioFileOperations(get<AppDispatchers>().io) }
    single<FileTimeWriter> { NioFileTimeWriter(get<AppDispatchers>().io) }
    single<RenameJournal> { FileRenameJournal(AppDirectories.recoveryDirectory(get()), get<AppDispatchers>().io) }
}

val mediaToolsModule = module {
    single<MetadataReader> { ExifToolMetadataReader(get(), get()) }
    single<MetadataWriter> { ExifToolMetadataWriter(get(), get()) }
    single<VideoProbePort> { FfprobeVideoProbe(get(), get()) }
    single<VideoEncoder> { FfmpegVideoEncoder(get(), get(), get()) }
    single<PhotoCompressor> { ToolPhotoCompressor(get(), get(), get(), get<AppDispatchers>().io) }
    single<MediaConverter> { ToolMediaConverter(get(), get(), get(), get<AppDispatchers>().io) }
    single<ThumbnailProvider> { CompositeThumbnailProvider(get(), get(), get(), get<AppDispatchers>().io) }
}

/** Servizi di piattaforma selezionati per sistema operativo del runtime. */
fun platformModule(host: HostPlatform): Module = module {
    single { WindowFrameHolder() }
    single<ClipboardPort> { AwtClipboard() }
    single<DesktopShell> { SystemDesktopShell(get()) }
    single<FolderPicker> {
        val holder = get<WindowFrameHolder>()
        val settings = get<LanguageSettings>()
        AwtFolderPicker(get(), language = { settings.language.value }) { holder.frame }
    }
    if (host.os == OsFamily.OTHER) {
        // Linux non è un obiettivo del prodotto: stessi adattatori generici, nessuna garanzia.
    }
}

/** Fabbriche senza stato: nessun riferimento trattenuto a finestre o file selezionati. */
val useCasesModule = module {
    factory { BuildRenamePlan() }
    factory { PreviewDates(get()) }
    factory { ReadMediaDetails(get()) }
    factory { ProbeVideo(get()) }
    factory { PickFolder(get()) }
    factory { ClassifyFolderDrop(get()) }
    factory { LoadThumbnail(get()) }
    factory { CopyOperationLog(get()) }
    factory { TwoPhaseRenamer(get(), get()) }
}

/** Durata finestra: coordinatore, sessione di cartella, storico, controller dei quattro tab. */
val presentationModule = module {
    scope<MainWindowScope> {
        scoped(WINDOW_SCOPE) { CoroutineScope(SupervisorJob() + get<AppDispatchers>().main) }
        scoped { OperationCoordinator() }
        scoped { RenameHistory() }
        scoped { MessageCenter() }
        scoped { Navigation() }
        scoped { FolderSession(get(), get(), get(), get(), get(), get(WINDOW_SCOPE)) }
        scoped { MediaDetailsCache(get()) }
        scoped { ApplyRenamePlan(get(), get(), get(), get(), get()) }
        scoped { ConvertFiles(get(), get(), get(), get(), get(), get()) }
        scoped { UndoRenames(get(), get(), get(), get(), get()) }
        scoped { RecoverInterruptedRename(get(), get(), get()) }
        scoped { ApplyDates(get(), get(), get(), get(), get(), get()) }
        scoped { CompressFiles(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
        scoped { NumberingController(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
        scoped { DatesController(get(), get(), get(), get(), get(), get(), get(), get()) }
        scoped { ConvertController(get(), get(), get()) }
        scoped { CompressController(get(), get(), get(), get(), get()) }
        scoped {
            WindowController(
                session = get(),
                coordinator = get(),
                themeSettings = get(),
                languageSettings = get(),
                pickFolder = get(),
                shell = get(),
                classifyDrop = get(),
                history = get(),
                recovery = get(),
                tools = get(),
                navigation = get(),
                messages = get(),
                cancellers = listOf(get<ConvertController>(), get<CompressController>(), get<DatesController>()),
                pendingChanges = mapOf(
                    Tab.NUMBERING to get<NumberingController>().pending,
                    Tab.CONVERT to get<ConvertController>().pending,
                    Tab.COMPRESS to get<CompressController>().pending,
                    Tab.DATES to get<DatesController>().pending,
                ),
                dispatchers = get(),
            )
        }
    }
}

fun appModules(host: HostPlatform): List<Module> =
    listOf(coreModule, filesystemModule, mediaToolsModule, platformModule(host), useCasesModule, presentationModule)
