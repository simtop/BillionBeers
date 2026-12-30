package com.simtop.foundation.policy

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PolicyFunctionalTest {
  @TempDir lateinit var root: Path

  private fun fixture(policy: Boolean = true, unknown: Boolean = false, kmp: Boolean = false) {
    val modules = listOf("client", "bridge", "storage") + if (unknown) listOf("extra") else emptyList()
    root.resolve("settings.gradle.kts").writeText(
      """
      pluginManagement {
        repositories { gradlePluginPortal(); mavenCentral() }
        plugins { id("org.jetbrains.kotlin.multiplatform") version "2.4.21" }
      }
      rootProject.name = "policy-fixture"
      """ + "\n" + modules.joinToString("\n") { "include(\":$it\")" }
    )
    val plugin = if (kmp) """id("org.jetbrains.kotlin.multiplatform") apply false""" else ""
    root.resolve("build.gradle.kts").writeText(
      """
      plugins {
        id("foundation.architecture.policy")
        $plugin
      }
      """.trimIndent()
    )
    modules.forEach {
      root.resolve(it).createDirectories().resolve("build.gradle.kts").writeText(
        if (kmp) """
          plugins { id("org.jetbrains.kotlin.multiplatform") }
          kotlin { jvm() }
        """.trimIndent() else """plugins { `java-library` }"""
      )
    }
    if (policy) {
      root.resolve("config/architecture").createDirectories()
        .resolve("project-dependency-policy.json").writeText(
          """
          {
            "schemaVersion": 1,
            "roles": [
              {"name":"client","match":"exact","value":":client"},
              {"name":"bridge","match":"exact","value":":bridge"},
              {"name":"storage","match":"exact","value":":storage"}
            ],
            "allowedEdges": [
              {"source":"client","targets":["bridge"],"scopes":["main"]},
              {"source":"bridge","targets":["storage"],"scopes":["main"]}
            ],
            "allowedApiEdges": [
              {"source":"bridge","target":"storage","reason":"public bridge types"}
            ],
            "forbiddenCompileClasspathRoles": [
              {"source":"client","targets":["storage"]}
            ]
          }
          """.trimIndent()
        )
    }
  }

  private fun dependency(source: String, declaration: String) {
    root.resolve("$source/build.gradle.kts").toFile().appendText("\n$declaration\n")
  }

  private fun runner() = GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
    .withArguments("verifyArchitectureGraph", "--configuration-cache")

  private fun rejects(message: String) {
    val output = runner().buildAndFail().output
    assertTrue(message in output, output)
  }

  @Test fun `policy is mandatory when enabled`() {
    fixture(policy = false)
    rejects("Missing checked-in architecture policy")
  }

  @Test fun `unknown module fails even without dependencies`() {
    fixture(unknown = true)
    rejects(":extra has no architecture role")
  }

  @Test fun `direct edge is forbidden`() {
    fixture()
    dependency("storage", """dependencies { implementation(project(":client")) }""")
    rejects("edge is not allowed for storage")
  }

  @Test fun `permitted edges and API exports reuse configuration`() {
    fixture()
    dependency("bridge", """dependencies { api(project(":storage")) }""")
    runner().build()
    val output = runner().build().output
    assertTrue("Configuration cache entry reused." in output, output)
  }

  @Test fun `intermediate public export cannot leak a forbidden role`() {
    fixture()
    dependency("client", """dependencies { implementation(project(":bridge")) }""")
    dependency("bridge", """dependencies { api(project(":storage")) }""")
    rejects(":client resolves forbidden storage module :storage")
  }

  @Test fun `KMP commonMain exports require explicit review`() {
    fixture(kmp = true)
    dependency("client", """kotlin { sourceSets { commonMain.dependencies { api(project(":bridge")) } } }""")
    rejects("project API exposure is not listed")
  }
}
