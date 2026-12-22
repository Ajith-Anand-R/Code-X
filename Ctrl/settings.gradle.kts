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

rootProject.name = "Ctrl"
include(":app")
include(":core:model")
include(":core:security")
include(":core:database")
include(":feature:device_registration")
include(":feature:local_connection")
include(":feature:screen_capture")
include(":feature:webrtc_sender")
include(":feature:session_management")
