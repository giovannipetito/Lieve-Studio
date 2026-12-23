rootProject.name = "Lieve Studio"

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Clean Architecture (§7.1): le dipendenze puntano verso l'interno.
include(":domain")
include(":strings")
include(":application")
include(":infrastructure")
include(":platform-desktop")
include(":presentation")
include(":ui-desktop")
include(":desktopApp")
include(":test-support")
