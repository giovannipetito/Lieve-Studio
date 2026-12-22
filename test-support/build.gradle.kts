// Fixture e implementazioni finte. Nessun modulo di produzione dipende da qui.
plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    implementation(project(":application"))
}
