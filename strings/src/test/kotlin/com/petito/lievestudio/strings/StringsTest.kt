package com.petito.lievestudio.strings

import com.petito.lievestudio.domain.text.Language
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StringsTest {
    private fun read(folder: String): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/composeResources/$folder/strings.xml")).getElementsByTagName("string")
        return (0 until nodes.length).map(nodes::item).associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
    }

    private fun parameters(text: String) = Regex("%(\\d+)\\\$s").findAll(text).map { it.groupValues[1].toInt() }.toSortedSet().toList()

    /** Ogni testo esiste nelle due lingue, con gli stessi parametri numerati da 1 senza salti. */
    @Test
    fun bothLanguagesHaveTheSameTexts() {
        val italian = read("values")
        val english = read("values-en")
        assertEquals(italian.keys, english.keys)
        italian.forEach { (key, text) ->
            assertEquals(parameters(text), parameters(english.getValue(key)), key)
            assertEquals((1..parameters(text).size).toList(), parameters(text), key)
        }
    }

    /** Ciò che l'app mostra è esattamente ciò che è scritto in strings.xml. */
    @Test
    fun textsComeFromTheXmlFiles() {
        val files = mapOf(Language.IT to read("values"), Language.EN to read("values-en"))
        assertTrue(Res.allStringResources.size > 200)
        for ((language, texts) in files) {
            assertEquals(texts.keys, Res.allStringResources.keys)
            for ((key, resource) in Res.allStringResources) {
                val placeholders = parameters(texts.getValue(key)).map { "%$it\$s" }
                assertEquals(texts.getValue(key).replace("\\n", "\n"), resource.text(*placeholders.toTypedArray())[language], key)
            }
        }
    }

    @Test
    fun languageDoesNotDependOnTheSystem() {
        val system = Locale.getDefault()
        try {
            for (locale in listOf(Locale.FRANCE, Locale.UK, Locale.ITALY)) {
                Locale.setDefault(locale)
                assertEquals("Annulla", Res.string.cancel.text().it)
                assertEquals("Cancel", Res.string.cancel.text().en)
                assertEquals(locale, Locale.getDefault())
            }
        } finally {
            Locale.setDefault(system)
        }
    }

    @Test
    fun valuesUseTheLanguageOfTheTextAndAreInsertedLiterally() {
        val update = Res.string.update_files.text(Res.string.files_other.text(3))
        assertEquals("Aggiorna 3 file" to "Redate 3 files", update.it to update.en)
        // Un nome di file può contenere caratteri speciali o somigliare a un segnaposto.
        assertEquals("Comprimi 100% \$1 %2\$s", Res.string.compress_files.text("100% \$1 %2\$s").it)
    }

    @Test
    fun percentSpacesAndQuotesAreKept() {
        assertEquals("Compressione 2 di 5  ·  100%.mov", Res.string.compress_running.text(2, 5, "100%.mov").it)
        assertEquals("    attributi filesystem: x", Res.string.dates_log_filesystem.text("x").it)
        assertEquals("Applicare l'ordine \"Nome (A–Z)\"?", Res.string.rename_order_confirm_title.text(Res.string.order_name.text()).it)
    }
}
