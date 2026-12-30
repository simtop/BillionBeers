package com.simtop.billionbeers.buildlogic

import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ArchitecturePolicyFunctionalTest {

  @TempDir lateinit var testProjectDir: Path

  @Test
  fun `enforcement requires a policy file`() {
    writeFixture(listOf(":core"), "")
    testProjectDir.resolve("config/architecture/project-dependency-policy.json").toFile().delete()

    val result = runner().withArguments("verifyArchitectureGraph").buildAndFail()

    assertTrue(result.output.contains("Missing checked-in architecture policy"), result.output)
  }

  @Test
  fun `enforcement rejects an unmapped module`() {
    writeFixture(listOf(":unmapped"), "")

    val result = runner().withArguments("verifyArchitectureGraph").buildAndFail()

    assertTrue(result.output.contains("has no architecture role"), result.output)
  }

  @Test
  fun `resolved graph rejects feature to feature`() {
    writeFixture(
      includes = listOf(":feature:alpha", ":feature:beta"),
      dependencies = "project(\":feature:alpha\") { dependencies { add(\"implementation\", project(\":feature:beta\")) } }",
    )

    val result = runner().withArguments(":feature:alpha:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("edge is not allowed"), result.output)
  }

  @Test
  fun `resolved graph rejects feature to data`() {
    writeFixture(
      includes = listOf(":feature:alpha", ":beer-data"),
      dependencies = "project(\":feature:alpha\") { dependencies { add(\"implementation\", project(\":beer-data\")) } }",
    )

    val result = runner().withArguments(":feature:alpha:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("edge is not allowed"), result.output)
  }

  @Test
  fun `resolved graph rejects data exposed transitively through api`() {
    writeFixture(
      includes = listOf(":feature:alpha", ":presentation-utils", ":beer-data"),
      dependencies = """
        project(":feature:alpha") { dependencies { add("implementation", project(":presentation-utils")) } }
        project(":presentation-utils") { dependencies { add("api", project(":beer-data")) } }
      """.trimIndent(),
    )

    val result = runner().withArguments(":feature:alpha:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("resolves forbidden data module :beer-data"), result.output)
  }

  @Test
  fun `resolved graph rejects domain api depending on an Android layer`() {
    writeFixture(
      includes = listOf(":beer-domain:api", ":core"),
      dependencies = "project(\":beer-domain:api\") { dependencies { add(\"implementation\", project(\":core\")) } }",
    )

    val result = runner().withArguments(":beer-domain:api:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("edge is not allowed"), result.output)
  }

  @Test
  fun `resolved graph rejects domain implementation depending on data`() {
    writeFixture(
      includes = listOf(":beer-domain:impl", ":beer-data"),
      dependencies = "project(\":beer-domain:impl\") { dependencies { add(\"implementation\", project(\":beer-data\")) } }",
    )

    val result = runner().withArguments(":beer-domain:impl:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("edge is not allowed"), result.output)
  }

  @Test
  fun `resolved graph rejects an unapproved project api exposure`() {
    writeFixture(
      includes = listOf(":core", ":beer-data"),
      dependencies = "project(\":core\") { dependencies { add(\"api\", project(\":beer-data\")) } }",
    )

    val result = runner().withArguments(":core:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("project API exposure is not listed"), result.output)
  }

  @Test
  fun `KMP source set api exposure is checked on every target graph`() {
    writeKmpFixture(api = true)

    val result = runner().withArguments(":feature:alpha:verifyArchitecturePolicy").buildAndFail()

    assertTrue(result.output.contains("commonMainApi"), result.output)
    assertTrue(result.output.contains("project API exposure is not listed"), result.output)
  }

  @Test
  fun `KMP source set implementation remains subject to edge policy without api exposure`() {
    writeKmpFixture(api = false)

    val result = runner()
      .withArguments(":feature:alpha:verifyArchitecturePolicy", "--configuration-cache")
      .build()

    assertTrue(result.output.contains("verifyArchitecturePolicy"), result.output)
    assertFalse(result.output.contains("project API exposure is not listed"), result.output)

    val cached = runner()
      .withArguments(":feature:alpha:verifyArchitecturePolicy", "--configuration-cache")
      .build()
    assertTrue(cached.output.contains("Configuration cache entry reused."), cached.output)
  }

  private fun writeFixture(includes: List<String>, dependencies: String) {
    val repoPolicy = generateSequence(Path.of(System.getProperty("user.dir"))) { it.parent }
      .map { it.resolve("config/architecture/project-dependency-policy.json") }
      .firstOrNull { it.exists() }
      ?: error("Could not find the checked-in architecture policy")
    testProjectDir.resolve("config/architecture").createDirectories()
    repoPolicy.copyTo(
      testProjectDir.resolve("config/architecture/project-dependency-policy.json"),
      overwrite = true,
    )
    testProjectDir.resolve("settings.gradle.kts").writeText(
      """
        pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
        rootProject.name = "architecture-policy-fixture"
        include(${includes.joinToString(", ") { "\"$it\"" }})
      """.trimIndent(),
    )
    testProjectDir.resolve("build.gradle.kts").writeText(
      """
        plugins { id("billionbeers.architecture.policy") }
        subprojects { apply(plugin = "java-library") }
        $dependencies
      """.trimIndent(),
    )
    includes.forEach { include ->
      val directory = include.removePrefix(":").replace(":", "/")
      testProjectDir.resolve("$directory/build.gradle.kts").apply {
        parent.createDirectories()
        writeText("")
      }
    }
  }

  private fun writeKmpFixture(api: Boolean) {
    val repoPolicy = generateSequence(Path.of(System.getProperty("user.dir"))) { it.parent }
      .map { it.resolve("config/architecture/project-dependency-policy.json") }
      .firstOrNull { it.exists() }
      ?: error("Could not find the checked-in architecture policy")
    testProjectDir.resolve("config/architecture").createDirectories()
    repoPolicy.copyTo(testProjectDir.resolve("config/architecture/project-dependency-policy.json"), overwrite = true)
    testProjectDir.resolve("settings.gradle.kts").writeText(
      """
      pluginManagement {
        repositories { google(); mavenCentral(); gradlePluginPortal() }
        plugins { id("org.jetbrains.kotlin.multiplatform") version "2.4.10" }
      }
      rootProject.name = "kmp-architecture-fixture"
      include(":core", ":feature:alpha")
      """.trimIndent(),
    )
    testProjectDir.resolve("build.gradle.kts").writeText(
      """
      plugins { id("billionbeers.architecture.policy") }
      """.trimIndent(),
    )
    listOf(":core", ":feature:alpha").forEach { module ->
      val directory = module.removePrefix(":").replace(":", "/")
      testProjectDir.resolve("$directory/build.gradle.kts").apply {
        parent.createDirectories()
        writeText(
          if (module == ":feature:alpha") {
            """
            plugins { id("org.jetbrains.kotlin.multiplatform") }
            kotlin {
              jvm()
              sourceSets {
                commonMain.dependencies {
                  ${if (api) "api" else "implementation"}(project(":core"))
                }
              }
            }
            """.trimIndent()
          } else {
            """
            plugins { id("org.jetbrains.kotlin.multiplatform") }
            kotlin { jvm() }
            """.trimIndent()
          },
        )
      }
    }
  }

  private fun runner(): GradleRunner =
    GradleRunner.create()
      .withProjectDir(testProjectDir.toFile())
      .withPluginClasspath()
      .forwardOutput()
}
