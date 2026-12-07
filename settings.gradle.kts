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

// The Android app module is wired in once the Android SDK is available
// (requires Android Studio / sdkmanager). Until then it stays out of the
// build so the domain logic can be developed and tested on the JDK alone.
// include(":app")
