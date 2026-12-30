pluginManagement {
    repositories {
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        // The library, from publishAllPublicationsToBuildRepository, and never from Maven Central.
        exclusiveContent {
            forRepository { maven { url = uri("../../build/maven") } }
            filter { includeGroup("ua.com.novage") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "consumer-app"
