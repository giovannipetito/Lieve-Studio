// Servizi del sistema: selettore cartelle, Finder/Esplora file, appunti, directory per utente.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    implementation(project(":application"))
    implementation(libs.kotlinx.coroutines.swing)
}
