// Dominio: solo Kotlin e tipi di valore della JDK. Nessuna dipendenza da Compose, Koin,
// strumenti esterni o accesso al disco (§7.1).
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    testImplementation(libs.kotlin.test.junit)
}
