@file:OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)

plugins {
  id("billionbeers.jvm.library")
  id("org.jetbrains.compose")
  id("org.jetbrains.kotlin.plugin.compose")
  id("dev.zacsweers.metro")
}

val catalog = billionBeersCatalog()

compose.desktop {
  application {
    mainClass = "com.simtop.billionbeers.desktop.MainKt"
    nativeDistributions {
      targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
      packageName = "BillionBeers"
      packageVersion = "1.0.0"
      macOS {
        iconFile.set(project.file("icons/BillionBeers.icns"))
        bundleID = "com.simtop.billionbeers.desktop"
      }
    }
  }
}

dependencies {
  implementation(project(":shared:presentation"))
  implementation(project(":shared:app"))
  implementation(project(":shared:designsystem"))
  implementation(project(":shared:beerbrowse"))
  implementation(project(":shared:beerdetail"))
  implementation(compose.desktop.currentOs)
  implementation(compose.material3)
  implementation(compose.materialIconsExtended)
  implementation(libs.coil3)
  implementation(catalog.billionBeersLibrary("coil3-network"))
  implementation(catalog.billionBeersLibrary("kotlinx-coroutines-swing"))
  implementation(project(":beer-data"))
  implementation(project(":beer-database"))
  implementation(project(":beer-network"))
  implementation(project(":beer-domain:api"))
  implementation(project(":core-common"))
  implementation(project(":shared:favorites"))
  implementation(catalog.billionBeersLibrary("lifecycle-viewmodel"))
  implementation(catalog.billionBeersLibrary("lifecycle-runtime-compose"))
  implementation(libs.ktorClientContentNegotiation)
  implementation(libs.ktorClientOkhttp)
  implementation(libs.ktorSerializationKotlinxJson)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.roomRuntime)
  implementation(libs.sqliteBundled)

  testImplementation(libs.okhttp3Mockwebserver)
  testImplementation(project(":beer-network:fixtures"))
  testImplementation(compose.uiTest)
}

tasks.withType<JavaExec>().configureEach {
  standardInput = System.`in`
}
