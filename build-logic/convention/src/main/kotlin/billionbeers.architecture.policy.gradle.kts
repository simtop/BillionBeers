import com.simtop.foundation.policy.VerifyArchitecturePolicyTask

// Gradle applies plugins-block entries to a synthetic project while generating accessors.
// Only the real consumer root has a checked-in policy.
pluginManager.apply("foundation.architecture.policy")

val verifySharedFeaturePairs =
  tasks.register<VerifySharedFeaturePairsTask>("verifySharedFeaturePairs") {
    group = "verification"
    description = "Verifies every Android feature has a same-name shared feature module."
  }

gradle.projectsEvaluated {
  val modules = rootProject.subprojects.filter { it.buildFile.isFile }
  val paths = modules.map { it.path }
  modules.forEach { module ->
    val paired = paths.filter { FeaturePairs.isSameNameFeaturePair(module.path, it) }
    module.tasks.withType<VerifyArchitecturePolicyTask>().configureEach {
      allowedResolvedPaths.set(paired)
    }
  }
  val androidFeatures =
    modules.filter { project ->
      project.plugins.hasPlugin("billionbeers.android.feature") ||
        project.plugins.hasPlugin("com.android.dynamic-feature")
    }
  val sharedFeatures =
    modules.filter { project -> project.plugins.hasPlugin("billionbeers.kmp.feature") }
  fun featureName(project: Project, parentPath: String): String {
    val name = project.path.removePrefix("$parentPath:")
    check(name != project.path && ':' !in name) {
      "Feature modules must be direct children of $parentPath: ${project.path}"
    }
    return name
  }
  verifySharedFeaturePairs.configure {
    androidFeatureNames.set(androidFeatures.map { featureName(it, ":feature") }.sorted())
    sharedFeatureNames.set(sharedFeatures.map { featureName(it, ":shared") }.sorted())
  }
}

tasks.named("verifyArchitectureGraph") { dependsOn(verifySharedFeaturePairs) }
