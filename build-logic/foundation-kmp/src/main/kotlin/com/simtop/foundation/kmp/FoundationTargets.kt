package com.simtop.foundation.kmp

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.Project
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

open class FoundationTargets(private val project: Project) {
  @OptIn(ExperimentalWasmDsl::class)
  fun configure(
    jvmTarget: JvmTarget,
    jvm: Boolean = true,
    apple: Boolean = false,
    browser: Boolean = false,
    namespacePrefix: String? = null,
    compileSdk: Int? = null,
    compileSdkMinor: Int = 0,
    minSdk: Int? = null,
    metroRuntime: Any? = null,
  ) {
    require(jvm || apple || browser || namespacePrefix != null) { "Select at least one KMP target" }
    if (namespacePrefix != null) {
      require(namespacePrefix.isNotBlank() && compileSdk != null && minSdk != null) {
        "Android requires a namespace prefix, compileSdk and minSdk"
      }
      project.pluginManager.apply("com.android.kotlin.multiplatform.library")
    }
    val kotlin = project.extensions.getByType<KotlinMultiplatformExtension>()
    with(kotlin) {
      if (jvm) jvm { compilerOptions.jvmTarget.set(jvmTarget) }
      if (apple) {
        iosArm64()
        iosSimulatorArm64()
        applyDefaultHierarchyTemplate()
      }
      if (namespacePrefix != null) {
        targets.withType<KotlinMultiplatformAndroidLibraryTarget>().configureEach {
          compilerOptions.jvmTarget.set(jvmTarget)
          namespace = "$namespacePrefix.${namespaceSuffix(project)}"
          compileSdk {
            version = release(requireNotNull(compileSdk)) { minorApiLevel = compileSdkMinor }
          }
          this.minSdk = requireNotNull(minSdk)
          withHostTest {}
        }
      }
      if (browser) wasmJs { browser() }
      if (metroRuntime != null) project.dependencies.add("commonMainImplementation", metroRuntime)
      sourceSets.getByName("commonTest").dependencies { implementation(kotlin("test")) }
    }
  }
}

fun namespaceSuffix(project: Project): String =
  project.path.split(':').filter(String::isNotEmpty).ifEmpty { listOf(project.name) }
    .joinToString(".") { segment ->
      val normalized = segment.lowercase().replace(Regex("[^a-z0-9_]"), "_")
      if (normalized.firstOrNull()?.isDigit() == true) "_$normalized" else normalized
    }
