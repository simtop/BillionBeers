pluginManagement {
    repositories {
        google()
        if (System.getenv("BB_KOTLIN_PLUGIN_MIRROR") == "true") {
            // The Kotlin DSL plugin also resolves dependencies outside org.jetbrains.kotlin.
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
include(":foundation")
include(":foundation-kmp")
