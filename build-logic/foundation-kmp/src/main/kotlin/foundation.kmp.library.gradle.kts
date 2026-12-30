import com.simtop.foundation.kmp.FoundationTargets

plugins {
  id("org.jetbrains.kotlin.multiplatform")
}

extensions.create<FoundationTargets>("foundationTargets", project)

afterEvaluate {
  val extraProperties = extensions.extraProperties
  val excludedTasks =
    if (extraProperties.has("kmpVerificationExcludedTasks")) {
      extraProperties.get("kmpVerificationExcludedTasks") as Set<*>
    } else {
      emptySet<String>()
    }
  tasks.named("check") {
    dependsOn(
      tasks.matching {
        it.name in setOf("jvmTest", "testAndroidHostTest", "wasmJsBrowserTest") &&
          it.name !in excludedTasks
      }
    )
  }
}
