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
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.topjohnwu.libsu")
            }
        }
    }
}

rootProject.name = "moyorie"

include(":app")

include(":core:model")
include(":core:ui")
include(":core:common")
include(":core:database")
include(":core:network")
include(":core:engine")
include(":core:location")
include(":core:map")
include(":core:privilege")
include(":core:updater")

include(":impl:location-play")
include(":impl:map-play")
include(":impl:privilege-privileged")
include(":impl:updater-github")

include(":feature:tracking")
include(":feature:home")
include(":feature:records")
include(":feature:settings")
