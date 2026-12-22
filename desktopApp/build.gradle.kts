import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    // Solo l'avvio conosce le implementazioni concrete (§7.1).
    implementation(project(":ui-desktop"))
    implementation(project(":presentation"))
    implementation(project(":application"))
    implementation(project(":infrastructure"))
    implementation(project(":platform-desktop"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.koin.core)

    testImplementation(libs.koin.test)
    testImplementation(libs.kotlin.test.junit)
}

// Solo per lo sviluppo: cartella con ffmpeg, ffprobe ed exiftool usata dal task `run`
// quando gli strumenti non sono ancora nelle risorse del pacchetto. Mai nei pacchetti.
val devToolsDir: String? = rootProject.file("local.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }.getProperty("lieve.devTools")
}

compose.desktop {
    application {
        mainClass = "com.petito.lievestudio.MainKt"

        nativeDistributions {
            // DMG per Mac, MSI per Windows (§10.1). Build native separate per sistema e CPU.
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "Lieve Studio"
            packageVersion = "1.0.0"
            description = "Organizza. Ricorda. Libera."
            vendor = "Lieve Studio"
            copyright = "© 2026 Lieve Studio"

            // Risorse per sistema e CPU: resources/<os-arch>/tools/... (vedi resources/README.md).
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))

            // Runtime ridotto con i moduli realmente richiesti (preferenze, desktop, filesystem).
            modules("java.desktop", "java.prefs", "java.management", "java.naming", "jdk.unsupported", "jdk.zipfs")

            macOS {
                // Affiancabile a Lieve 1.2 (local.lieve.compressore): identificativo distinto.
                bundleID = "com.petito.lievestudio"
                dockName = "Lieve Studio"
                minimumSystemVersion = "12.0"
                iconFile.set(project.file("icons/LieveStudio.icns"))
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSHumanReadableCopyright</key>
                        <string>Organizza. Ricorda. Libera.</string>
                    """.trimIndent()
                }
            }
            windows {
                menuGroup = "Lieve Studio"
                perUserInstall = true
                dirChooser = true
                shortcut = true
                // UUID stabile per aggiornamenti e disinstallazione dell'MSI.
                upgradeUuid = "6f7c1f9e-2a4b-4c55-9a3e-0e4b9a1d7c21"
                iconFile.set(project.file("icons/LieveStudio.ico"))
            }
            linux {
                iconFile.set(project.file("icons/LieveStudio.png"))
            }
        }
    }
}

// Le proprietà di sviluppo valgono solo per `./gradlew :desktopApp:run`, mai per DMG/MSI.
// Compose configura il task `run` a fine valutazione: gli argomenti si aggiungono all'esecuzione.
val openAtStartup: String? = providers.gradleProperty("lieve.open").orNull
tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
    doFirst {
        val exec = this as JavaExec
        if (devToolsDir != null) exec.jvmArgs("-Dlieve.devTools=$devToolsDir")
        if (openAtStartup != null) exec.args(openAtStartup)
    }
}

tasks.test {
    // Rendering delle schermate su richiesta: -Plieve.screenshots=<out> -Plieve.fixture=<cartella>.
    listOf("lieve.screenshots", "lieve.fixture").forEach { key ->
        providers.gradleProperty(key).orNull?.let { systemProperty(key, it) }
    }
    // -Plieve.resourcesDir=<app>/Contents/app/resources: prova con i soli strumenti del pacchetto.
    val packaged = providers.gradleProperty("lieve.resourcesDir").orNull
    if (packaged != null) systemProperty("compose.application.resources.dir", packaged)
    else if (devToolsDir != null) systemProperty("lieve.devTools", devToolsDir)
}

// Compose copia le risorse dell'app senza il bit di esecuzione: senza questo passaggio
// ffmpeg/ffprobe nel pacchetto Mac non sarebbero avviabili. Il DMG è creato da questa app-image.
tasks.matching { it.name == "createDistributableImpl" || it.name == "createReleaseDistributableImpl" }.configureEach {
    doLast {
        val toolNames = setOf("ffmpeg", "ffprobe", "exiftool")
        outputs.files.forEach { out ->
            out.walkTopDown()
                .filter { it.isFile && it.name in toolNames && it.parentFile.path.contains("/resources/tools") }
                .forEach { tool ->
                    check(tool.setExecutable(true, false)) { "Impossibile rendere eseguibile $tool" }
                    logger.lifecycle("Eseguibile: ${tool.relativeTo(out)}")
                }
        }
    }
}
