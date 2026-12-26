pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()

        // Only the serialization marker needs the Central fallback. The Plugin Portal
        // publishes a different POM from the one pinned by dependency verification.
        val serialization = "org.jetbrains.kotlin.plugin.serialization"
        if (System.getenv("BB_KOTLIN_PLUGIN_MIRROR") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/") {
                content { includeModule(serialization, "$serialization.gradle.plugin") }
            }
        }
        gradlePluginPortal {
            content { excludeModule(serialization, "$serialization.gradle.plugin") }
        }

        // The convention build already supplies the Compose compiler and KSP implementations.
        // Keep versioned marker lookups out of root configuration, even on warm runners.
        all {
            content {
                for (id in listOf("org.jetbrains.kotlin.plugin.compose", "com.google.devtools.ksp")) {
                    excludeModule(id, "$id.gradle.plugin")
                }
            }
        }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    // Kotlin/Wasm toolchain tasks add distribution Ivy repositories during task resolution.
    // Keep settings repositories authoritative while allowing those toolchain repositories.
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository {
                ivy("https://github.com/WebAssembly/binaryen/releases/download") {
                    name = "Binaryen distributions"
                    patternLayout {
                        artifact("version_[revision]/[module]-version_[revision]-[classifier].[ext]")
                    }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("com.github.webassembly") }
        }
        ivy {
            name = "Node.js distributions"
            url = uri("https://nodejs.org/dist")
            patternLayout {
                artifact("[revision]/[artifact]-v[revision]-[classifier].[ext]")
            }
            metadataSources { artifact() }
        }
    }
}

rootProject.name = "BillionBeers"

// Auto-discovers every module instead of requiring a manual include(...) line per module:
// walks the repo tree and includes any directory containing a build.gradle(.kts) file, at any
// depth (e.g. "core/designsystem" -> ":core:designsystem", "benchmark/baselineprofile" ->
// ":benchmark:baselineprofile"). New modules "just work" once they have a build script - no
// settings.gradle.kts edit needed. build-logic is excluded: it's a separate composite build
// (included above via includeBuild), not a subproject of this build.
val excludedDirNames =
    setOf(
        ".git", ".gradle", ".idea", ".kotlin", ".vscode", ".circleci", ".github", ".claude",
        "build", "src", "build-logic", "gradle", "gradle-user-home", "config", "docs", "scripts",
        "profile-out", "brain", "imagesForReadme", "rod",
    )

fun File.hasBuildScript() = resolve("build.gradle.kts").exists() || resolve("build.gradle").exists()

fun discoverModules(dir: File) {
    val children =
        dir.listFiles { file -> file.isDirectory && file.name !in excludedDirNames && !file.name.startsWith(".") }
            ?: return
    for (child in children) {
        if (child.hasBuildScript()) {
            val path = child.relativeTo(rootDir).path.replace(File.separatorChar, ':')
            include(":$path")
        }
        discoverModules(child)
    }
}

discoverModules(rootDir)
