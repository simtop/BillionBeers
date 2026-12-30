@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)

plugins {
  id("billionbeers.kmp.library")
  id("foundation.kmp.compose")
}

kotlin {
  wasmJs { browser() }
  sourceSets.commonMain.dependencies {
    implementation(compose.material3)
  }
}
