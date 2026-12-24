// Tutti i testi per l'utente, con le risorse ufficiali di Compose Multiplatform:
// src/main/composeResources/values/strings.xml (italiano) e values-en/strings.xml (inglese).
plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    api(project(":domain"))
    api(libs.compose.resources)
    implementation(libs.compose.runtime)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlin.test.junit)
    testRuntimeOnly(compose.desktop.currentOs)
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.petito.lievestudio.strings"
}
