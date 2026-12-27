plugins {
  id("billionbeers.android.application")
  id("billionbeers.android.compose")
  id("billionbeers.android.metro")
}

android {
  namespace = "com.simtop.billionbeers.devfavorites"

  // A new host has no legacy findings to suppress.
  lint { baseline = null }

  defaultConfig {
    applicationId = "com.simtop.billionbeers.devfavorites"
    versionCode = 1
    versionName = "1.0"
  }
}

dependencies {
  implementation(this.project(":feature:favorites"))
  implementation(this.project(":beer-domain:api"))
  implementation(this.project(":beer-domain:fakes"))
  implementation(this.project(":core"))
  implementation(this.project(":core:designsystem"))
  implementation(libs.androidxActivityCompose)
}
