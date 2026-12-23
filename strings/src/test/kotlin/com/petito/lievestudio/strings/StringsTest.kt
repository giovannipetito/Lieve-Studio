package com.petito.lievestudio.strings

import com.petito.lievestudio.domain.text.Localized
import kotlin.test.Test
import kotlin.test.assertEquals

class StringsTest {
    @Test
    fun placeholdersUseTheLanguageOfTheText() {
        assertEquals(Localized("Rinomina 3 file", "Rename 3 files"), Strings.rename_apply(Strings.files_other(3)))
        assertEquals(Localized("Video selezionato: nessuno", "Selected video: none"), Strings.compress_selected_video(Strings.none))
    }

    @Test
    fun valuesAreInsertedLiterally() {
        // Un nome di file può contenere caratteri speciali o somigliare a un segnaposto.
        assertEquals("Cartella: 100% \$1 %2\$s", Strings.folder_named("100% \$1 %2\$s").it)
        assertEquals("Applicare l'ordine \"Manuale\"?", Strings.rename_order_confirm_title(Strings.order_manual).it)
    }

    @Test
    fun percentSpacesAndLinesAreKept() {
        assertEquals(Localized("42%  ·  58% rimanente", "42%  ·  58% remaining"), Strings.compress_progress(42, 58))
        assertEquals("0%  ·  100% rimanente", Strings.compress_progress_start.it)
        assertEquals("Trascina qui un video\ndella cartella", Strings.compress_drop_video_here.it)
        assertEquals("Origine        A/b.mov", Strings.compress_log_source("A", "b.mov").it)
    }
}
