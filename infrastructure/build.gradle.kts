// Adattatori: NIO, processi, JSON, miniature, preferenze, strumenti esterni, registro di recupero.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    implementation(project(":application"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(project(":test-support"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
