import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

// Tutti i testi per l'utente: src/main/res/values/strings.xml (italiano) e values-en/strings.xml (inglese).
// La compilazione ne ricava l'oggetto `Strings`, con una voce tipizzata per ogni chiave.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":domain"))

    testImplementation(libs.kotlin.test.junit)
}

/** Genera Strings.kt e si ferma se una chiave manca in una lingua o se i parametri non coincidono. */
@CacheableTask
abstract class GenerateStrings : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val italian: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val english: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val it = read(italian.get().asFile)
        val en = read(english.get().asFile)
        val problems = (it.keys - en.keys).map { key -> "\"$key\" manca in values-en/strings.xml" } +
            (en.keys - it.keys).map { key -> "\"$key\" manca in values/strings.xml" } +
            it.keys.filter { key -> key in en && indexes(it.getValue(key)) != indexes(en.getValue(key)) }
                .map { key -> "\"$key\": i parametri (%1\$s…) non coincidono nelle due lingue" } +
            it.keys.filter { key -> indexes(it.getValue(key)).let { n -> n != (1..n.size).toSet() } }
                .map { key -> "\"$key\": i parametri devono essere numerati da %1\$s senza salti" }
        if (problems.isNotEmpty()) throw GradleException("Testi non validi:\n" + problems.joinToString("\n") { "  - $it" })

        val code = buildString {
            appendLine("// Generato da strings.xml: non modificare a mano.")
            appendLine("@file:Suppress(\"ObjectPropertyName\", \"FunctionName\", \"RedundantVisibilityModifier\")")
            appendLine()
            appendLine("package com.petito.lievestudio.strings")
            appendLine()
            appendLine("import com.petito.lievestudio.domain.text.Localized")
            appendLine()
            appendLine("object Strings {")
            it.forEach { (key, text) ->
                val count = indexes(text).size
                appendLine("    /** ${text.replace("*/", "* /").replace("\n", " ")} */")
                if (count == 0) {
                    appendLine("    val $key: Localized = Localized(${literal(text)}, ${literal(en.getValue(key))})")
                } else {
                    val params = (1..count).joinToString { n -> "arg$n: Any?" }
                    val values = (1..count).joinToString { n -> "arg$n" }
                    appendLine("    fun $key($params): Localized = format(${literal(text)}, ${literal(en.getValue(key))}, $values)")
                }
            }
            appendLine("}")
        }
        val dir = output.get().asFile
        dir.deleteRecursively()
        dir.resolve("com/petito/lievestudio/strings").apply { mkdirs() }.resolve("Strings.kt").writeText(code)
    }

    private fun indexes(text: String): Set<Int> = Regex("%(\\d+)\\\$s").findAll(text.replace("%%", "")).map { it.groupValues[1].toInt() }.toSet()

    private fun read(file: File): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as Element
            val key = node.getAttribute("name")
            if (!Regex("[a-z][a-z0-9_]*").matches(key)) throw GradleException("${file.path}: chiave non valida \"$key\"")
            if (out.put(key, value(node.textContent)) != null) throw GradleException("${file.path}: chiave ripetuta \"$key\"")
        }
        return out
    }

    /** Regole di Android: spazi ridotti salvo testo tra virgolette; \n, \", \' e \\ sono sequenze di escape. */
    private fun value(raw: String): String {
        val t = raw.trim()
        val quoted = t.length >= 2 && t.startsWith('"') && t.endsWith('"')
        val body = if (quoted) t.substring(1, t.length - 1) else t.replace(Regex("\\s+"), " ")
        return Regex("\\\\(.)").replace(body) { m -> if (m.groupValues[1] == "n") "\n" else m.groupValues[1] }
    }

    private fun literal(text: String): String =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("$", "\\$") + "\""
}

val generateStrings = tasks.register<GenerateStrings>("generateStrings") {
    italian = layout.projectDirectory.file("src/main/res/values/strings.xml")
    english = layout.projectDirectory.file("src/main/res/values-en/strings.xml")
    output = layout.buildDirectory.dir("generated/strings/kotlin")
}

kotlin.sourceSets.named("main") { kotlin.srcDir(generateStrings) }
