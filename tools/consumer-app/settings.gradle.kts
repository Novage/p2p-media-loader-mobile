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
        // After a release, -PfromMavenCentral takes the published one.
        if (!providers.gradleProperty("fromMavenCentral").isPresent) {
            exclusiveContent {
                forRepository { maven { url = uri("../../build/maven") } }
                filter { includeGroup("ua.com.novage") }
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "consumer-app"
