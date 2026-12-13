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
        // Use the Maven Central canonical host so Gradle does not depend on the
        // repo1.maven.org endpoint that intermittently returns HTTP 429.
        maven { url = uri("https://repo.maven.apache.org/maven2") }
        mavenCentral()
    }
}

rootProject.name = "FelixVisionPlayerTV"
include(":app")
