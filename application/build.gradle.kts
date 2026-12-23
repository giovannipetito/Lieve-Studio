// Casi d'uso e porte verso gli adattatori. Dipende solo dal dominio, dai testi e dalle Coroutines.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    api(project(":strings"))
    api(libs.kotlinx.coroutines.core)

    testImplementation(project(":test-support"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
