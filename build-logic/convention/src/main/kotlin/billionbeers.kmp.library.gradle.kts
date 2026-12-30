import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  id("foundation.kmp.library")
  id("com.android.kotlin.multiplatform.library")
}

apply(plugin = "billionbeers.spotless")
apply(plugin = "billionbeers.detekt")

apply(plugin = "billionbeers.jacoco")

val unusedDependencyTarget = providers.gradleProperty("checkUnusedDependencies").orNull
if (unusedDependencyTarget == project.path) {
  apply(plugin = "billionbeers.unused-dependencies")
}

val libs = billionBeersCatalog()
val compileSdkVersion = libs.billionBeersVersion("compileSdk").toInt()
val compileSdkMinorVersion = libs.billionBeersVersion("compileSdkMinor").toInt()

foundationTargets.configure(
  jvmTarget = JvmTarget.JVM_23,
  apple = true,
  namespacePrefix = "com.simtop.billionbeers.kmp",
  compileSdk = compileSdkVersion,
  compileSdkMinor = compileSdkMinorVersion,
  minSdk = 28,
  metroRuntime = libs.billionBeersLibrary("metro-runtime"),
)
