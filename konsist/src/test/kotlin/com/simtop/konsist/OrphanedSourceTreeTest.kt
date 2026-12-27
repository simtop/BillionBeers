package com.simtop.konsist

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * A `src/` directory with no build script beside it is a ghost: nothing compiles it, nothing tests
 * it, and nothing ships it - but `grep` still finds it, and a reader has no way to tell it apart
 * from live code. AGENTS.md §2 already records the same failure mode for the stale `bin/` output
 * trees, where a search hit pointed at a file that had been deleted from the project.
 *
 * `settings.gradle.kts` discovers modules by looking for a build script, so a directory that has
 * sources but no script is simply absent from the build. Gradle still *shows* a project for it when
 * it is a parent of an included module - `:beer-domain`, `:feature` and `:benchmark` all appear in
 * `./gradlew projects` as synthesized containers - which makes the ghost look load-bearing in a
 * project listing while being invisible to every task.
 *
 * Caught on adoption: `beer-domain/src/main/AndroidManifest.xml`, an empty manifest orphaned when
 * `:beer-domain` was split into `:beer-domain:api` and `:beer-domain:fakes` and the parent became a
 * container. Deleted in the same change.
 *
 * Like [DevAppDependencyBoundaryTest] and [InstrumentedTestOptInBoundaryTest], this reads the
 * filesystem rather than Kotlin source: the invariant is about a directory layout, which Konsist's
 * project scope cannot see.
 */
class OrphanedSourceTreeTest {

  @Test
  fun `every source tree belongs to a module with a build script`() {
    val root = repoRoot()

    val sourceTrees = populatedSourceTrees(root)

    assertTrue(sourceTrees.isNotEmpty()) {
      "No src/ directory found under $root - the layout changed and this rule would pass vacuously"
    }

    val orphans =
      sourceTrees
        .filterNot { File(it, "build.gradle.kts").exists() || File(it, "build.gradle").exists() }
        .map { it.relativeTo(root).invariantSeparatorsPath }
        .sorted()

    assertTrue(orphans.isEmpty()) {
      "Source tree(s) $orphans have no build script beside them, so no Gradle task compiles, " +
        "tests or ships them - but a grep still finds them. Delete the directory, or add a " +
        "build.gradle.kts so it becomes a real module (settings.gradle.kts discovers it " +
        "automatically)."
    }
  }

  private fun populatedSourceTrees(root: File): List<File> =
    root
      .walkProjectTree(additionalExclusions = setOf(".kotlin", ".idea", "design"))
      .filter { it.isDirectory && it.name == "src" }
      .filter { tree -> tree.walkProjectTree().any { it.isFile && it.name != ".DS_Store" } }
      .map { it.parentFile }
      .toList()

  @Test
  fun `ignore IDE output and Finder metadata but keep real sources and resources`(
    @TempDir root: File
  ) {
    fun create(path: String) {
      root.resolve(path).apply {
        parentFile.mkdirs()
        writeText("")
      }
    }
    create("old_module/src/main/.DS_Store")
    create("convention/bin/main/bad_package/Accessor.kt")
    create("notes/archive/OldSample.kt")
    create("nested/bin/generated/src/main/Stale.kt")
    assertTrue(populatedSourceTrees(root).isEmpty())
    assertTrue(projectKotlinPaths(root).isEmpty())

    create("old_module/src/main/AndroidManifest.xml")
    create("live/src/main/bad_package/Live.kt")
    assertEquals(setOf("old_module", "live"), populatedSourceTrees(root).map { it.name }.toSet())
    assertEquals(listOf("live/src/main/bad_package/Live.kt"), projectKotlinPaths(root))
  }
}
