// Stato osservabile, intenzioni e controller dei tab. Nessuna dipendenza da Compose UI.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":application"))

    testImplementation(project(":test-support"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
