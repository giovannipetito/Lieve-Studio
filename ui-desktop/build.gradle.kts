// Schermate e componenti Material 3. Riceve stato e callback dalla presentazione.
plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    api(project(":presentation"))
    api(libs.compose.runtime)
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.ui)
    implementation(libs.compose.uiToolingPreview)
    implementation(compose.desktop.common)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.compose.uiTest)
    testImplementation(compose.desktop.currentOs)
}
