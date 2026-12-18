pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // BRouter is only published via JitPack
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\.abrensch.*") }
        }
    }
}

rootProject.name = "Directions"
include(":app")
