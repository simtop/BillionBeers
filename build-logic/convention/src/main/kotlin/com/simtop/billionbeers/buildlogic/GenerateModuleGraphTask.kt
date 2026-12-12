package com.simtop.billionbeers.buildlogic

import groovy.json.JsonOutput
import java.nio.charset.StandardCharsets
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

@CacheableTask
abstract class GenerateModuleGraphTask : DefaultTask() {

  @get:Input abstract val rootProjectName: Property<String>

  @get:Input abstract val nodeRecords: ListProperty<String>

  @get:Input abstract val edgeRecords: ListProperty<String>

  @get:Input abstract val includedBuildNames: ListProperty<String>

  @get:Input abstract val verificationTaskRecords: ListProperty<String>

  init {
    verificationTaskRecords.convention(emptyList())
  }

  @get:OutputFile abstract val jsonOutput: RegularFileProperty

  @get:OutputFile abstract val htmlOutput: RegularFileProperty

  @TaskAction
  fun generate() {
    val nodes =
      nodeRecords.get().map(::parseNode).sortedBy { it.path }
    val edges =
      edgeRecords
        .get()
        .map(::parseEdge)
        .groupBy { it.source to it.target }
        .map { (pair, declarations) ->
          ModuleEdge(
            source = pair.first,
            target = pair.second,
            configurations = declarations.map { it.configuration }.distinct().sorted(),
            scopes = declarations.map { it.scope }.distinct().sortedBy(::scopeOrder),
          )
        }
        .sortedWith(compareBy(ModuleEdge::source, ModuleEdge::target))
    val cycles = stronglyConnectedComponents(nodes.map { it.path }, edges)
    val fanIn = edges.groupingBy { it.target }.eachCount()
    val fanOut = edges.groupingBy { it.source }.eachCount()
    val apiProjectEdgeCount = edges.count { edge ->
      edge.configurations.any { it.endsWith("api", ignoreCase = true) }
    }
    val model =
      linkedMapOf<String, Any>(
        "schemaVersion" to 1,
        "rootProject" to linkedMapOf("name" to rootProjectName.get()),
        "includedBuilds" to
          includedBuildNames.get().distinct().sorted().map { name ->
            linkedMapOf(
              "name" to name,
              "internalProjectsIncluded" to false,
            )
          },
        "nodes" to
          nodes.map { node ->
            linkedMapOf(
              "path" to node.path,
              "name" to node.name,
              "relativeDirectory" to node.relativeDirectory,
              "kind" to node.kind,
            )
          },
        "edges" to
          edges.map { edge ->
            linkedMapOf(
              "source" to edge.source,
              "target" to edge.target,
              "configurations" to edge.configurations,
              "scopes" to edge.scopes,
            )
          },
        "verificationTasks" to
          listOf("unit", "screenshot", "instrumented", "native", "web").associateWith { tier ->
            verificationTaskRecords.get().map { it.split(RECORD_SEPARATOR) }
              .filter { it[0] == tier }.map { it[1] }.distinct().sorted()
          },
        "cycles" to cycles.map { modules -> linkedMapOf("modules" to modules) },
        "summary" to
          linkedMapOf(
            "nodeCount" to nodes.size,
            "edgeCount" to edges.size,
            "cycleCount" to cycles.size,
            "maxFanIn" to (fanIn.values.maxOrNull() ?: 0),
            "maxFanOut" to (fanOut.values.maxOrNull() ?: 0),
            "apiProjectEdgeCount" to apiProjectEdgeCount,
          ),
      )
    val json = JsonOutput.prettyPrint(JsonOutput.toJson(model)) + "\n"

    jsonOutput.get().asFile.apply {
      parentFile.mkdirs()
      writeText(json)
    }
    htmlOutput.get().asFile.apply {
      parentFile.mkdirs()
      writeText(renderHtml(json))
    }
  }

  private fun parseNode(record: String): ModuleNode {
    val parts = record.split(RECORD_SEPARATOR)
    require(parts.size == 4) { "Invalid module node record: $record" }
    return ModuleNode(
      path = parts[0],
      name = parts[1],
      relativeDirectory = parts[2],
      kind = parts[3],
    )
  }

  private fun parseEdge(record: String): EdgeDeclaration {
    val parts = record.split(RECORD_SEPARATOR)
    require(parts.size == 4) { "Invalid module edge record: $record" }
    return EdgeDeclaration(
      source = parts[0],
      target = parts[1],
      configuration = parts[2],
      scope = parts[3],
    )
  }

  private fun scopeOrder(scope: String): Int =
    when (scope) {
      "main" -> 0
      "test" -> 1
      "androidTest" -> 2
      "benchmark" -> 3
      else -> 4
    }

  private fun stronglyConnectedComponents(
    nodePaths: List<String>,
    edges: List<ModuleEdge>,
  ): List<List<String>> {
    val outgoing =
      nodePaths.associateWith { mutableListOf<String>() }.toMutableMap().apply {
        edges.forEach { edge -> getOrPut(edge.source, ::mutableListOf).add(edge.target) }
        values.forEach { it.sort() }
      }
    var nextIndex = 0
    val indices = mutableMapOf<String, Int>()
    val lowLinks = mutableMapOf<String, Int>()
    val stack = ArrayDeque<String>()
    val onStack = mutableSetOf<String>()
    val components = mutableListOf<List<String>>()

    fun visit(node: String) {
      indices[node] = nextIndex
      lowLinks[node] = nextIndex
      nextIndex += 1
      stack.addLast(node)
      onStack += node

      outgoing[node].orEmpty().forEach { target ->
        if (target !in indices) {
          visit(target)
          lowLinks[node] = minOf(lowLinks.getValue(node), lowLinks.getValue(target))
        } else if (target in onStack) {
          lowLinks[node] = minOf(lowLinks.getValue(node), indices.getValue(target))
        }
      }

      if (lowLinks.getValue(node) == indices.getValue(node)) {
        val component = mutableListOf<String>()
        do {
          val member = stack.removeLast()
          onStack -= member
          component += member
        } while (member != node)
        component.sort()
        val isSelfCycle =
          component.size == 1 && edges.any { it.source == component.single() && it.target == component.single() }
        if (component.size > 1 || isSelfCycle) components += component
      }
    }

    nodePaths.sorted().forEach { node -> if (node !in indices) visit(node) }
    return components.sortedBy { it.joinToString(RECORD_SEPARATOR) }
  }

  private fun renderHtml(json: String): String {
    val cytoscape = loadCytoscapeResources()
    val replacements =
      mapOf(
        "CYTOSCAPE_VERSION" to cytoscape.version,
        "CYTOSCAPE_LICENSE" to cytoscape.license.replace("--", "—"),
        "GRAPH_JSON" to json.replace("</", "<\\/"),
        "CYTOSCAPE_SCRIPT" to cytoscape.javascript,
      )
    val template = readResource(HTML_TEMPLATE_RESOURCE)
    val placeholderPattern = Regex("""\{\{([A-Z_]+)}}""")
    val placeholders = placeholderPattern.findAll(template).map { it.groupValues[1] }.toSet()
    check(placeholders == replacements.keys) {
      "Module graph HTML template placeholders mismatch: expected ${replacements.keys}, found $placeholders"
    }
    return placeholderPattern
      .replace(template) { match -> replacements.getValue(match.groupValues[1]) }
      .trimIndent() + "\n"
  }

  private fun readResource(path: String): String =
    requireNotNull(javaClass.classLoader.getResourceAsStream(path)) {
        "Build-logic resource not found on the plugin classpath: $path"
      }
      .bufferedReader(StandardCharsets.UTF_8)
      .use { it.readText() }

  private fun loadCytoscapeResources(): CytoscapeResources {
    val classLoader = javaClass.classLoader
    val properties = Properties()
    requireNotNull(classLoader.getResourceAsStream(CYTOSCAPE_VERSION_PROPERTIES)) {
        "Cytoscape.js version metadata not found on the build-logic classpath"
      }
      .use(properties::load)
    val version = requireNotNull(properties.getProperty("version")) {
      "Cytoscape.js version metadata is missing the version property"
    }
    return CytoscapeResources(
      version = version,
      javascript = readResource("$CYTOSCAPE_RESOURCE_PREFIX/$version/dist/cytoscape.min.js"),
      license = readResource("$CYTOSCAPE_RESOURCE_PREFIX/$version/LICENSE"),
    )
  }

  private data class CytoscapeResources(
    val version: String,
    val javascript: String,
    val license: String,
  )

  private data class ModuleNode(
    val path: String,
    val name: String,
    val relativeDirectory: String,
    val kind: String,
  )

  private data class EdgeDeclaration(
    val source: String,
    val target: String,
    val configuration: String,
    val scope: String,
  )

  private data class ModuleEdge(
    val source: String,
    val target: String,
    val configurations: List<String>,
    val scopes: List<String>,
  )

  companion object {
    const val RECORD_SEPARATOR = "\u001F"
    private const val HTML_TEMPLATE_RESOURCE = "com/simtop/billionbeers/buildlogic/module-graph/index.html"
    private const val CYTOSCAPE_VERSION_PROPERTIES = "META-INF/maven/org.webjars.npm/cytoscape/pom.properties"
    private const val CYTOSCAPE_RESOURCE_PREFIX = "META-INF/resources/webjars/cytoscape"
  }
}
