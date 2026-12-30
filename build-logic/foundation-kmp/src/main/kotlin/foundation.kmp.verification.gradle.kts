check(project == rootProject) { "foundation.kmp.verification must be applied to the root project" }

fun Project.excludedTests(): Set<*> =
  extensions.extraProperties.properties["kmpVerificationExcludedTasks"] as? Set<*> ?: emptySet<String>()

val kmpVerificationTasks =
  mapOf(
    "kmpJvmTest" to "jvmTest",
    "kmpMetadata" to "allMetadataJar",
    "kmpAndroidHostTest" to "testAndroidHostTest",
    "kmpBrowserTest" to "wasmJsBrowserTest",
  )

kmpVerificationTasks.keys.forEach { taskName ->
  tasks.register(taskName) {
    group = "verification"
    description = "Runs the $taskName verification tasks across KMP modules."
  }
}

tasks.register("testModule") {
  group = "verification"
  description = "Runs the test tier configured for the project selected by -PtestModule."
}

tasks.register("kmpIosSimulatorTest") {
  group = "verification"
  description = "Runs every configured Kotlin Multiplatform iOS simulator test task."
}

val iosCompileTasks =
  mapOf(
    "kmpIosDeviceCompile" to "compileKotlinIosArm64",
    "kmpIosSimulatorCompile" to "compileKotlinIosSimulatorArm64",
  )

iosCompileTasks.forEach { (aggregate, compileTask) ->
  tasks.register(aggregate) {
    group = "verification"
    description = "Runs $compileTask across all iOS projects."
  }
}

gradle.projectsEvaluated {
  // Discover both targets together so losing one cannot silently narrow verification.
  val iosProjects = subprojects.filter { module ->
    iosCompileTasks.values.any { it in module.tasks.names }
  }
  iosCompileTasks.forEach { (aggregate, compileTask) ->
    tasks.named(aggregate) {
      if (iosProjects.isEmpty()) {
        doFirst { error("No iOS compile tasks found for $aggregate") }
      }
      iosProjects.forEach { module ->
        val missing = iosCompileTasks.values.firstOrNull { it !in module.tasks.names }
        if (missing != null) {
          val path = module.path
          doFirst { error("Missing $path:$missing") }
        } else {
          dependsOn(module.tasks.named(compileTask))
        }
      }
    }
  }

  tasks.named("kmpIosSimulatorTest") {
    dependsOn(subprojects.mapNotNull { subproject ->
      if ("iosSimulatorArm64Test" in subproject.tasks.names &&
          "iosSimulatorArm64Test" !in subproject.excludedTests()) {
        subproject.tasks.named("iosSimulatorArm64Test")
      } else {
        null
      }
    })
  }

  kmpVerificationTasks.forEach { (aggregateName, projectTaskName) ->
    val aggregate = tasks.named(aggregateName)
    subprojects.forEach { subproject ->
      if (projectTaskName in subproject.excludedTests()) return@forEach
      if (projectTaskName !in subproject.tasks.names) return@forEach

      aggregate.configure {
        dependsOn(subproject.tasks.named(projectTaskName))
      }
    }
  }

  tasks.register("kmpTest") {
    group = "verification"
    description = "Runs every configured KMP JVM, metadata, Android-host and browser test tier."
    dependsOn(kmpVerificationTasks.keys.map(tasks::named))
  }

  providers.gradleProperty("testModule").orNull?.let { projectPath ->
    val selectedProject =
      findProject(projectPath)
        ?: error("No Gradle project exists at -PtestModule=$projectPath")
    val selectedTaskNames =
      listOf(
          "jvmTest",
          "testAndroidHostTest",
          "wasmJsBrowserTest",
          "testDebugUnitTest",
          "test",
          "allMetadataJar",
        )
        .firstOrNull { taskName -> taskName in selectedProject.tasks.names && taskName !in selectedProject.excludedTests() }
        ?.let(::listOf)
        ?: error("Project $projectPath does not expose a supported test task")

    tasks.named("testModule") {
      dependsOn(selectedTaskNames.map(selectedProject.tasks::named))
    }
  }
}
