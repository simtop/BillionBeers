package com.simtop.foundation.graph

import com.sun.net.httpserver.HttpServer
import groovy.json.JsonSlurper
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.AnnotatedElementContext
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.io.TempDirDeletionStrategy

class ModuleGraphPluginFunctionalTest {

  @TempDir lateinit var testProjectDir: Path

  @Test
  @Suppress("UNCHECKED_CAST")
  fun `module graph is deterministic merged cycle-aware and self-contained`() {
    writeFixture()

    val first =
      runner()
        .withArguments("generateModuleGraph", "--configuration-cache", "--stacktrace")
        .build()
    assertEquals(TaskOutcome.SUCCESS, first.task(":generateModuleGraph")?.outcome)

    val jsonPath = testProjectDir.resolve("build/reports/module-graph/modules.json")
    val htmlPath = testProjectDir.resolve("build/reports/module-graph/index.html")
    val firstJson = jsonPath.readText()
    val model = JsonSlurper().parseText(firstJson) as Map<*, *>
    val nodes = model["nodes"] as List<Map<String, Any>>
    val edges = model["edges"] as List<Map<String, Any>>
    val cycles = model["cycles"] as List<Map<String, Any>>
    val summary = model["summary"] as Map<*, *>

    assertEquals(1, model["schemaVersion"])
    assertTrue((model["verificationTasks"] as Map<*, *>).values.all { it == emptyList<String>() })
    assertEquals(3, summary["nodeCount"])
    assertEquals(3, summary["edgeCount"])
    assertEquals(1, summary["cycleCount"])
    assertEquals(1, summary["maxFanIn"])
    assertEquals(1, summary["maxFanOut"])
    assertEquals(1, summary["apiProjectEdgeCount"])
    assertEquals(listOf(":a", ":b", ":c"), nodes.map { it["path"] })
    assertEquals(
      listOf(
        mapOf(
          "source" to ":a",
          "target" to ":b",
          "configurations" to listOf("implementation", "testImplementation"),
          "scopes" to listOf("main", "test"),
        ),
        mapOf(
          "source" to ":b",
          "target" to ":c",
          "configurations" to listOf("api"),
          "scopes" to listOf("main"),
        ),
        mapOf(
          "source" to ":c",
          "target" to ":a",
          "configurations" to listOf("implementation"),
          "scopes" to listOf("main"),
        ),
      ),
      edges,
    )
    assertEquals(listOf(mapOf("modules" to listOf(":a", ":b", ":c"))), cycles)
    assertFalse(firstJson.contains(testProjectDir.toAbsolutePath().toString()))
    assertFalse(firstJson.contains("org.example"))

    val html = htmlPath.readText()
    val (cytoscapeVersion, cytoscapeJavascript) = resolvedCytoscapeAssets()
    assertTrue(html.contains("<script id=\"graph-data\" type=\"application/json\">$firstJson</script>"))
    assertTrue(html.contains("Cytoscape.js $cytoscapeVersion"))
    assertTrue(html.contains(cytoscapeJavascript))
    assertFalse(Regex("<script[^>]+src=").containsMatchIn(html))

    val second =
      runner()
        .withArguments("generateModuleGraph", "--configuration-cache", "--stacktrace")
        .build()
    assertTrue(second.output.contains("Configuration cache entry reused."))
    assertEquals(TaskOutcome.UP_TO_DATE, second.task(":generateModuleGraph")?.outcome)
    assertEquals(firstJson, jsonPath.readText())
  }

  @Test
  fun `generated viewer responds to navigation filters and layout controls`(
    @TempDir(deletionStrategy = BrowserProfileCleanup::class) profile: Path,
  ) {
    writeFixture()
    runner().withArguments("generateModuleGraph", "--stacktrace").build()

    val checks = requireNotNull(javaClass.getResource("/module-graph-interactions.js")).readText()
    // Expose the canvas model only in the served test copy. The report stays self-contained.
    val page =
      testProjectDir.resolve("build/reports/module-graph/index.html")
        .readText()
        .replaceFirst("const cy = cytoscape(", "const cy = window.testGraph = cytoscape(")
        .replace("</body>", "<script>$checks</script></body>")
        .toByteArray()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { exchange ->
      exchange.responseHeaders.set("Content-Type", "text/html; charset=utf-8")
      exchange.sendResponseHeaders(200, page.size.toLong())
      exchange.responseBody.use { it.write(page) }
    }
    val result = CompletableFuture<String>()
    server.createContext("/result") { exchange ->
      val message = exchange.requestBody.bufferedReader().use { it.readText() }
      exchange.sendResponseHeaders(204, -1)
      exchange.close()
      result.complete(message)
    }
    server.start()
    try {
      checkViewer("http://127.0.0.1:${server.address.port}/#module=%3Aa&focus=1", result, profile)
    } finally {
      server.stop(0)
    }
  }

  // Chromium helpers can finish writing the profile after the parent process exits.
  class BrowserProfileCleanup : TempDirDeletionStrategy {
    override fun delete(
      path: Path,
      elementContext: AnnotatedElementContext,
      extensionContext: ExtensionContext,
    ): TempDirDeletionStrategy.DeletionResult {
      val standard = TempDirDeletionStrategy.Standard.INSTANCE
      var result = standard.delete(path, elementContext, extensionContext)
      for (delayMillis in listOf(50L, 100L, 200L, 400L, 800L)) {
        if (result.isSuccessful || result.failures().any { it.cause() !is DirectoryNotEmptyException }) {
          return result
        }
        Thread.sleep(delayMillis)
        result = standard.delete(path, elementContext, extensionContext)
      }
      return result
    }
  }

  private fun checkViewer(url: String, result: CompletableFuture<String>, profile: Path) {
    val errors = testProjectDir.resolve("browser.log")
    val browser =
      ProcessBuilder(
          System.getenv("CHROME_BIN") ?: "google-chrome",
          "--headless=new",
          "--user-data-dir=$profile",
          "--window-size=1280,900",
          url,
        )
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(errors.toFile())
        .start()
    try {
      browser.onExit().thenAccept { result.complete("Browser exited with code ${it.exitValue()}") }
      val message = result.completeOnTimeout("Viewer timed out", 45, TimeUnit.SECONDS).join()
      assertEquals("passed", message) {
        if (message.startsWith("Error:")) message else errors.readText().takeLast(1500)
      }
    } finally {
      browser.destroy()
      if (!browser.waitFor(5, TimeUnit.SECONDS)) browser.destroyForcibly().waitFor()
    }
  }

  @Test
  fun `module graph counts source-set and variant api exports once per project edge`() {
    writeFixture()
    writeFile(
      "a/build.gradle.kts",
      """
      configurations.create("commonMainApi")
      configurations.create("androidMainApi")
      dependencies {
        add("commonMainApi", project(":b"))
        add("androidMainApi", project(":b"))
      }
      """.trimIndent(),
    )
    writeFile(
      "c/build.gradle.kts",
      """
      configurations.create("debugApi")
      dependencies {
        add("debugApi", project(":a"))
      }
      """.trimIndent(),
    )

    runner().withArguments("generateModuleGraph", "--stacktrace").build()

    val json = testProjectDir.resolve("build/reports/module-graph/modules.json").readText()
    val model = JsonSlurper().parseText(json) as Map<*, *>
    val summary = model["summary"] as Map<*, *>
    assertEquals(3, summary["apiProjectEdgeCount"])
  }

  @Test
  fun `module graph exports available test tasks without realizing them and respects opt outs`() {
    writeFixture()
    val root = testProjectDir.resolve("build.gradle.kts")
    root.writeText(root.readText() + "\n" + """
      moduleGraph {
        verificationTasks.set(mapOf(
      "unit" to setOf("test", "testDebugUnitTest", "jvmTest", "testAndroidHostTest", "wasmJsBrowserTest"),
      "screenshot" to setOf("verifyPaparazziDebug"),
      "instrumented" to setOf("ciGroupDebugAndroidTest", "ciGroupAndroidDeviceTest"),
      "native" to setOf("iosSimulatorArm64Test"),
      "web" to setOf("wasmJsBrowserTest"),
    ))
      }
    """.trimIndent())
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

  private fun resolvedCytoscapeAssets(): Pair<String, String> {
    val classLoader = javaClass.classLoader
    val properties = Properties()
    requireNotNull(
      classLoader.getResourceAsStream("META-INF/maven/org.webjars.npm/cytoscape/pom.properties")
    )
      .use(properties::load)
    val version = requireNotNull(properties.getProperty("version"))
    val javascriptPath =
      "META-INF/resources/webjars/cytoscape/$version/dist/cytoscape.min.js"
    val javascript =
      requireNotNull(classLoader.getResourceAsStream(javascriptPath))
        .bufferedReader(StandardCharsets.UTF_8)
        .use { it.readText() }
        .trim()
    return version to javascript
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
        id("foundation.module.graph")
      }

      subprojects {
        apply(plugin = "java-library")
      }

      project(":a") {
        dependencies {
          add("implementation", project(":b"))
          add("testImplementation", project(":b"))
          add("implementation", "org.example:external:1.0")
        }
      }
      project(":b") {
        dependencies {
          add("api", project(":c"))
        }
      }
      project(":c") {
        dependencies {
          add("implementation", project(":a"))
        }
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
