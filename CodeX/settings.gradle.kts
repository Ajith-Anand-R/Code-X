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

rootProject.name = "CodeX"
include(":app")
include(":core:model")
include(":core:security")
include(":core:database")
include(":feature:authentication")
include(":feature:dashboard")
include(":feature:device_management")
include(":feature:local_server")
include(":feature:webrtc_receiver")
