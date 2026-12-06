package com.simtop.billionbeers.buildlogic

import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class KmpLibraryFunctionalTest {

  @TempDir lateinit var testProjectDir: Path

  @Test
  fun `KMP library convention exposes formatting and static analysis tasks`() {
    writeKmpFixture()
    writeBuildFile(
      testProjectDir.resolve("build.gradle.kts").toFile().readText() +
        """

        tasks.register("assertKmpQualityTasks") {
          doLast {
            check(tasks.findByName("spotlessCheck") != null) { "Spotless check task is missing" }
            check(tasks.findByName("detekt") != null) { "Detekt task is missing" }
            println("KMP_QUALITY_TASKS_OK")
          }
        }
        """.trimIndent(),
    )

    val result = runner().withArguments("assertKmpQualityTasks", "--stacktrace").build()

    assertTrue(result.output.contains("KMP_QUALITY_TASKS_OK"), result.output)
  }

  @Test
  fun `KMP unused dependency check is registered only for the selected module`() {
    writeKmpFixture()
    writeBuildFile(
      testProjectDir.resolve("build.gradle.kts").toFile().readText() +
        """

        tasks.register("assertUnusedDependencyOptIn") {
          doLast {
            check(tasks.findByName("detectUnusedDependencies") == null) {
              "Unused dependency check must remain opt-in"
            }
            println("UNUSED_DEPENDENCY_OPT_IN_DEFAULT_OK")
          }
        }
        """.trimIndent(),
    )

    val defaultResult =
      runner().withArguments("assertUnusedDependencyOptIn", "--stacktrace").build()
    assertTrue(
      defaultResult.output.contains("UNUSED_DEPENDENCY_OPT_IN_DEFAULT_OK"),
      defaultResult.output,
    )

    val selectedResult =
      runner()
        .withArguments("-PcheckUnusedDependencies=:", "detectUnusedDependencies", "--stacktrace")
        .build()

    assertTrue(
      selectedResult.task(":detectUnusedDependencies")?.outcome == TaskOutcome.SUCCESS,
      selectedResult.output,
    )
    assertTrue(selectedResult.output.contains("Dependency import check for :"), selectedResult.output)
    assertTrue(
      Regex("Assessed [1-9]\\d* direct external dependencies").containsMatchIn(selectedResult.output),
      selectedResult.output,
    )
  }

  @Test
  fun `KMP Android convention configures the catalog compile SDK minor version`() {
    writeKmpFixture()
    writeBuildFile(
      testProjectDir.resolve("build.gradle.kts").toFile().readText() +
        """

        tasks.register("assertKmpCompileSdkMinor") {
          doLast {
            val kotlin =
              project.extensions.getByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>()
            val android =
              kotlin.targets.getByName("android") as
                com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
            android.compileSdk {
              check(version?.apiLevel == 37)
              check(version?.minorApiLevel == 1)
            }
            println("KMP_COMPILE_SDK_MINOR_OK")
          }
        }
        """.trimIndent(),
    )

    val result = runner().withArguments("assertKmpCompileSdkMinor", "--stacktrace").build()

    assertTrue(result.output.contains("KMP_COMPILE_SDK_MINOR_OK"), result.output)
  }

  @Test
  fun `KMP fixture compiles common and JVM tests`() {
    writeKmpFixture()

    val result =
      runner()
        .withArguments("jvmTest", "--stacktrace")
        .build()

    assertTrue(result.task(":compileKotlinJvm")?.outcome == TaskOutcome.SUCCESS, result.output)
    assertTrue(result.task(":jvmTest")?.outcome == TaskOutcome.SUCCESS, result.output)
    assertTrue(result.output.contains("FixtureCommonTest[jvm] > commonApiWorks[jvm] PASSED"), result.output)
    assertTrue(result.output.contains("FixtureJvmTest[jvm] > jvmApiWorks[jvm] PASSED"), result.output)
    val junitReports = testProjectDir.resolve("build/test-results/jvmTest")
    assertTrue(
      junitReports.toFile().walkTopDown().any { it.name.startsWith("TEST-") && it.extension == "xml" },
      "jvmTest must emit JUnit XML under build/test-results/jvmTest",
    )
  }

  @Test
  fun `KMP Android namespaces are derived from distinct project paths`() {
    writeSettings("include(\":sample-network:api\")")
    copyRepositoryCatalog()
    writeNamespaceFixture(
      path = ".",
      expectedNamespace = "com.simtop.billionbeers.kmp.kmp_convention_test",
    )
    writeNamespaceFixture(
      path = "sample-network/api",
      expectedNamespace = "com.simtop.billionbeers.kmp.sample_network.api",
    )

    val result = runner().withArguments("help", "--stacktrace").build()

    assertTrue(result.output.contains("BUILD SUCCESSFUL"), result.output)
  }

  @Test
  fun `KMP fixture compiles common metadata explicitly`() {
    writeKmpFixture()
    val result = runner().withArguments("allMetadataJar", "--stacktrace").build()

    assertTrue(result.task(":allMetadataJar")?.outcome == TaskOutcome.SUCCESS, result.output)
    assertTrue(result.output.contains("compileCommonMainKotlinMetadata"), result.output)
  }

  @Test
  fun `KMP common code java API limitation is visible on JVM`() {
    writeKmpFixture()
    writeFile(
      "src/commonMain/kotlin/JavaLeak.kt",
      """
      package fixture

      fun javaLeak(): String = java.util.Locale.getDefault().language
      """.trimIndent(),
    )

    val result = runner().withArguments("compileKotlinJvm", "--stacktrace").build()

    assertTrue(result.task(":compileKotlinJvm")?.outcome == TaskOutcome.SUCCESS, result.output)
    assertTrue(result.output.contains("BUILD SUCCESSFUL"), result.output)
  }

  @Test
  fun `KMP fixture runs the opted in Android host test`() {
    writeKmpFixture()
    val tasks = runner().withArguments("tasks", "--all").build()
    val hostTestTask =
      listOf("testAndroidHostTest", "androidHostTest")
        .firstOrNull { tasks.output.contains(it) }
    assertTrue(hostTestTask != null, tasks.output)

    val result = runner().withArguments(hostTestTask!!, "--stacktrace").build()

    assertTrue(result.output.contains("compileAndroidHostTest"), result.output)
    assertTrue(result.output.contains("FixtureAndroidHostTest"), result.output)
    assertTrue(result.output.contains("PASSED"), result.output)
  }

  @Test
  fun `KMP fixture Android consumer selects the Android variant`() {
    writeKmpFixture(includeConsumer = true)

    val result =
      runner()
        .withArguments(":consumer:compileDebugKotlin", "--stacktrace")
        .build()

    assertTrue(result.task(":compileAndroidMain")?.outcome == TaskOutcome.SUCCESS, result.output)
    assertTrue(result.task(":consumer:compileDebugKotlin")?.outcome == TaskOutcome.SUCCESS, result.output)
  }

  @Test
  fun `KMP fixture configuration cache is reusable`() {
    writeKmpFixture()

    val stored = runner().withArguments("compileKotlinJvm", "--configuration-cache").build()
    assertTrue(stored.output.contains("Configuration cache entry stored"), stored.output)

    val reused = runner().withArguments("compileKotlinJvm", "--configuration-cache").build()
    assertTrue(reused.output.contains("Configuration cache entry reused"), reused.output)
  }

  private fun runner(): GradleRunner =
    GradleRunner.create()
      .withProjectDir(testProjectDir.toFile())
      .withPluginClasspath()
      .forwardOutput()

  private fun writeKmpFixture(includeConsumer: Boolean = false) {
    writeSettings(if (includeConsumer) "include(\":consumer\")" else "")
    copyRepositoryCatalog()
    writeBuildFile(
      """
      plugins {
        id("billionbeers.kmp.library")
        id("dev.zacsweers.metro")
      }

      kotlin {
        sourceSets {
          commonMain.dependencies {
            implementation("dev.zacsweers.metro:runtime:1.4.2")
          }
          commonTest.dependencies {
            implementation(kotlin("test"))
          }
        }
      }

      tasks.withType<Test>().configureEach {
        testLogging { events("passed", "failed") }
      }
      """.trimIndent(),
    )
    writeFile(
      "src/commonMain/kotlin/FixtureApi.kt",
      """
      package fixture

      import dev.zacsweers.metro.AppScope
      import dev.zacsweers.metro.ContributesTo
      import dev.zacsweers.metro.Inject
      import dev.zacsweers.metro.Provides

      interface FixtureService {
        fun value(): String
      }

      @Inject
      class FixtureServiceImpl : FixtureService {
        override fun value(): String = "metro-fixture"
      }

      @ContributesTo(AppScope::class)
      interface FixtureBindings {
        @Provides
        fun bindService(implementation: FixtureServiceImpl): FixtureService = implementation
      }

      fun fixtureValue(): String = "kmp-fixture"
      """.trimIndent(),
    )
    writeFile(
      "src/commonTest/kotlin/FixtureCommonTest.kt",
      """
      package fixture

      import kotlin.test.Test
      import kotlin.test.assertEquals

      class FixtureCommonTest {
        @Test
        fun commonApiWorks() {
          println("KMP_COMMON_TEST_RAN")
          assertEquals("kmp-fixture", fixtureValue())
        }
      }
      """.trimIndent(),
    )
    writeFile(
      "src/jvmMain/kotlin/FixtureJvmApi.kt",
      """
      package fixture

      fun jvmOnlyValue(): String = System.getProperty("fixture.value", "jvm-fixture")
      """.trimIndent(),
    )
    writeFile(
      "src/androidHostTest/kotlin/FixtureAndroidHostTest.kt",
      """
      package fixture

      import kotlin.test.Test

      class FixtureAndroidHostTest {
        @Test
        fun androidHostTestRuns() {
          println("KMP_ANDROID_HOST_TEST_RAN")
        }
      }
      """.trimIndent(),
    )
    writeFile(
      "src/jvmTest/kotlin/FixtureJvmTest.kt",
      """
      package fixture

      import kotlin.test.Test
      import kotlin.test.assertEquals

      class FixtureJvmTest {
        @Test
        fun jvmApiWorks() {
          println("KMP_JVM_TEST_RAN")
          assertEquals("jvm-fixture", jvmOnlyValue())
        }
      }
      """.trimIndent(),
    )
    if (includeConsumer) {
      writeFile(
        "consumer/build.gradle.kts",
        """
        plugins {
          id("com.android.library")
        }

        android {
          namespace = "com.simtop.billionbeers.kmp.consumer"
          compileSdk = 37
        }

        dependencies {
          implementation(project(":"))
        }
        """.trimIndent(),
      )
      writeFile(
        "consumer/src/main/kotlin/Consumer.kt",
        """
        package consumer

        import fixture.fixtureValue

        fun consumedValue(): String = fixtureValue()
        """.trimIndent(),
      )
    }
  }

  private fun writeNamespaceFixture(path: String, expectedNamespace: String) {
    val buildFile = if (path == ".") "build.gradle.kts" else "$path/build.gradle.kts"
    writeFile(
      buildFile,
      """
      plugins {
        id("billionbeers.kmp.library")
      }

      kotlin {
        android {
          check(namespace == "$expectedNamespace") {
            "Unexpected KMP Android namespace: ${'$'}namespace"
          }
        }
      }
      """.trimIndent(),
    )
  }

  private fun discoverTask(output: String, vararg candidates: String): String? =
    candidates.firstOrNull { candidate ->
      output.lines().any { line -> line.trim() == candidate || line.trim().startsWith("$candidate ") }
    }

  private fun copyRepositoryCatalog() {
    val catalog =
      generateSequence(Path.of(System.getProperty("user.dir"))) { it.parent }
        .map { it.resolve("gradle/libs.versions.toml") }
        .firstOrNull { it.exists() }
    check(catalog != null) { "Could not locate the repository version catalog" }
    testProjectDir.resolve("gradle").createDirectories()
    catalog.copyTo(testProjectDir.resolve("gradle/libs.versions.toml"), overwrite = true)
  }

  private fun writeSettings(includes: String = "") {
    testProjectDir.resolve("settings.gradle.kts").writeText(
      """
      pluginManagement {
        repositories {
          google()
          mavenCentral()
          gradlePluginPortal()
        }
      }
      dependencyResolutionManagement {
        repositories {
          google()
          mavenCentral()
        }
      }
      $includes
      rootProject.name = "kmp-convention-test"
      """.trimIndent(),
    )
  }

  private fun writeBuildFile(contents: String) {
    testProjectDir.resolve("build.gradle.kts").writeText(contents)
  }

  private fun writeFile(relativePath: String, contents: String) {
    val file = testProjectDir.resolve(relativePath)
    file.parent.createDirectories()
    file.writeText(contents)
  }
}
