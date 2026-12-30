package com.simtop.foundation.kmp

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ComposeFunctionalTest {
  @TempDir lateinit var root: Path

  @Test fun `renaming the project retains explicit public resource accessors`() {
    root.resolve("build.gradle.kts").writeText("""
      import org.jetbrains.kotlin.gradle.dsl.JvmTarget
      plugins { id("foundation.kmp.compose") }
      foundationTargets.configure(jvmTarget = JvmTarget.JVM_23)
      compose.resources {
        publicResClass = true
        packageOfResClass = "dev.sample.labels"
      }
      check(plugins.hasPlugin("org.jetbrains.kotlin.plugin.compose"))
      check(configurations.getByName("commonMainImplementation").dependencies.none {
        it.name.contains("material") || it.name.contains("navigation") || it.name.contains("paparazzi")
      })
    """.trimIndent())
    root.resolve("src/commonMain/composeResources/values").createDirectories()
      .resolve("strings.xml").writeText("""<resources><string name="welcome">Welcome</string></resources>""")
    listOf("original", "renamed").forEach { name ->
      root.resolve("settings.gradle.kts").writeText("""
        rootProject.name = "$name"
        dependencyResolutionManagement { repositories { google(); mavenCentral() } }
      """.trimIndent())
      GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
        .withArguments("clean", "generateComposeResClass", "generateResourceAccessorsForCommonMain").build()
      val generated = root.resolve("build/generated/compose/resourceGenerator/kotlin")
      val res = generated.resolve("commonResClass/dev/sample/labels/Res.kt").readText()
      assertTrue("package dev.sample.labels" in res && "public object Res" in res, res)
      assertTrue(generated.toFile().walkTopDown().filter { it.extension == "kt" }.any {
        val text = it.readText()
        "package dev.sample.labels" in text && "Res.string.welcome" in text
      })
    }
  }
}
