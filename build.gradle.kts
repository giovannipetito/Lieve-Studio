import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    // Caricati una sola volta nel classloader radice.
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
}

// Runtime di riferimento JDK 17 LTS (§2.1): toolchain unica per tutti i moduli.
subprojects {
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            jvmToolchain(17)
        }
    }
    tasks.withType<Test>().configureEach {
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
