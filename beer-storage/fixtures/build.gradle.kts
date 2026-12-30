import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  id("foundation.kmp.library")
}

foundationTargets.configure(jvmTarget = JvmTarget.JVM_23, browser = true)

dependencies {
  commonMainApi(project(":beer-storage:api"))
  commonMainImplementation(libs.kotlinx.coroutines.core)
}
