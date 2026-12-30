package com.simtop.foundation.kmp

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class TargetsFunctionalTest {
  @TempDir lateinit var root: Path

  private fun fixture(options: String, assertions: String) {
    root.resolve("settings.gradle.kts").writeText("""
      dependencyResolutionManagement { repositories { google(); mavenCentral() } }
      rootProject.name = "targets"
      include(":3-tools")
    """.trimIndent())
    root.resolve("build.gradle.kts").writeText("""plugins { id("foundation.kmp.verification") }""")
    root.resolve("3-tools").createDirectories().resolve("build.gradle.kts").writeText("""
      import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
      import org.jetbrains.kotlin.gradle.dsl.JvmTarget
      plugins { id("foundation.kmp.library") }
      foundationTargets.configure(jvmTarget = JvmTarget.JVM_23, $options)
      check(!plugins.hasPlugin("org.jetbrains.compose"))
      check(!plugins.hasPlugin("org.jetbrains.kotlin.plugin.compose"))
      check(configurations.getByName("commonMainImplementation").dependencies.none {
        it.group?.startsWith("org.jetbrains.compose") == true || it.group == "dev.zacsweers.metro"
      })
      $assertions
      println("TARGETS_VERIFIED")
    """.trimIndent())
    val result = GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
      .withArguments("tasks", "--all").build()
    assertTrue("TARGETS_VERIFIED" in result.output, result.output)
  }

  @Test fun `JVM only avoids Android Apple browser and Compose`() {
    fixture("", """
      check(kotlin.targets.names == setOf("metadata", "jvm"))
      check(!plugins.hasPlugin("com.android.kotlin.multiplatform.library"))
      check(kotlin.jvm().compilerOptions.jvmTarget.get() == JvmTarget.JVM_23)
    """)
  }

  @Test fun `Android alone does not require Apple targets`() {
    fixture("""jvm = false, namespacePrefix = "dev.sample", compileSdk = 37, minSdk = 28""", """
      check(kotlin.targets.names == setOf("metadata", "android"))
      check(kotlin.targets.withType<KotlinMultiplatformAndroidLibraryTarget>().single().namespace == "dev.sample._3_tools")
    """)
  }

  @Test fun `four hosts share JVM target and paired Apple compilation`() {
    fixture("""apple = true, browser = true, namespacePrefix = "dev.sample",
      compileSdk = 37, compileSdkMinor = 1, minSdk = 28""", """
      check(kotlin.targets.names == setOf("metadata", "android", "jvm", "iosArm64", "iosSimulatorArm64", "wasmJs"))
      val androidTarget = kotlin.targets.withType<KotlinMultiplatformAndroidLibraryTarget>().single()
      check(androidTarget.minSdk == 28 && androidTarget.compilerOptions.jvmTarget.get() == JvmTarget.JVM_23)
      check(tasks.names.containsAll(listOf("compileKotlinIosArm64", "compileKotlinIosSimulatorArm64")))
    """)
  }
}
