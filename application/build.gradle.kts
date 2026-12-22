// Casi d'uso e porte verso gli adattatori. Dipende solo dal dominio e dalle Coroutines.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":domain"))
    api(libs.kotlinx.coroutines.core)

    testImplementation(project(":test-support"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
