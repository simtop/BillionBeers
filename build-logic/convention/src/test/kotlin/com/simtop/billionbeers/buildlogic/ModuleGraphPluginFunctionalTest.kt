package com.simtop.billionbeers.buildlogic

import groovy.json.JsonSlurper
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ModuleGraphPluginFunctionalTest {

  @TempDir lateinit var testProjectDir: Path

  @Test
  fun `module graph exports available test tasks without realizing them and respects opt outs`() {
    writeFixture()
    writeFile(
      "a/build.gradle.kts",
      """
      tasks.register("jvmTest") { error("Unrequested test was realized") }
      tasks.register("wasmJsBrowserTest") { error("Unrequested browser test was realized") }
      tasks.register("iosSimulatorArm64Test") { error("Unrequested native test was realized") }
      tasks.register("ciGroupAndroidDeviceTest") { error("Unrequested device test was realized") }
      tasks.register("unrelatedVerification")
      """.trimIndent(),
    )
    writeFile(
      "b/build.gradle.kts",
      """
      extra["kmpVerificationExcludedTasks"] = setOf("testAndroidHostTest")
      tasks.register("testAndroidHostTest") { error("Excluded test was realized") }
      tasks.register("verifyPaparazziDebug") { error("Unrequested screenshots were realized") }
      tasks.register("testDebugUnitTest") { error("Unrequested unit tests were realized") }
      """.trimIndent(),
    )
    runner().withArguments("generateModuleGraph", "--configuration-cache").build()
    val json = testProjectDir.resolve("build/reports/module-graph/modules.json").readText()
    val model = JsonSlurper().parseText(json) as Map<*, *>
    assertEquals(
      mapOf(
        "unit" to listOf(":a:jvmTest", ":a:test", ":a:wasmJsBrowserTest", ":b:test", ":b:testDebugUnitTest", ":c:test"),
        "screenshot" to listOf(":b:verifyPaparazziDebug"),
        "instrumented" to listOf(":a:ciGroupAndroidDeviceTest"),
        "native" to listOf(":a:iosSimulatorArm64Test"),
        "web" to listOf(":a:wasmJsBrowserTest"),
      ),
      model["verificationTasks"],
    )
    val second = runner().withArguments("generateModuleGraph", "--configuration-cache").build()
    assertEquals(TaskOutcome.UP_TO_DATE, second.task(":generateModuleGraph")?.outcome)
    assertTrue(second.output.contains("Configuration cache entry reused."))
  }

  private fun writeFixture() {
    writeFile(
      "settings.gradle.kts",
      """
      pluginManagement {
        repositories {
          google()
          mavenCentral()
          gradlePluginPortal()
        }
      }
      rootProject.name = "module-graph-fixture"
      include(":a", ":b", ":c")
      """.trimIndent(),
    )
    writeFile(
      "build.gradle.kts",
      """
      plugins {
        id("billionbeers.module.graph")
      }

      subprojects {
        apply(plugin = "java-library")
      }

      """.trimIndent(),
    )
    listOf("a", "b", "c").forEach { module -> writeFile("$module/build.gradle.kts", "") }
  }

  private fun runner(): GradleRunner =
    GradleRunner.create()
      .withProjectDir(testProjectDir.toFile())
      .withPluginClasspath()
      .forwardOutput()

  private fun writeFile(relativePath: String, contents: String) {
    val file = testProjectDir.resolve(relativePath)
    file.parent.createDirectories()
    file.writeText(contents)
  }
}
