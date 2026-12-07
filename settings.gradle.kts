pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FieldCapture"

// Pure-Kotlin/JVM domain + eval modules build without the Android SDK.
include(":domain")
include(":eval")

// The Android app: a thin DAT host that runs the :domain core loop live,
// fed by the mock camera (prerecorded video) on the emulator.
include(":app")
