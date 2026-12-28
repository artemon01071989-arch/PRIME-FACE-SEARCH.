pluginManagement {
    repositories {
        google()
        // Google-hosted Maven Central mirror reduces transient 429 throttling from repo.maven.apache.org.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Prefer the Google-hosted Maven Central mirror before the canonical endpoint.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}
rootProject.name = "PrimeFaceSearch"
include(":app")
