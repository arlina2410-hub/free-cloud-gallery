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

rootProject.name = "free-cloud-gallery"

include(
    ":core:model",
    ":core:security",
    ":core:telegram-api",
    ":core:telegram-tdlib",
    ":core:database",
    ":core:data",
    ":core:media",
    ":core:work",
    ":app",
)
