plugins {
  id("billionbeers.android.feature")
  id("billionbeers.android.screenshot")
}

android { namespace = "com.simtop.feature.favorites" }

dependencies {
  implementation(this.project(":navigation"))
  implementation(libs.androidx.navigation3.runtime)
  implementation(this.project(":core:designsystem"))
  implementation(this.project(":shared:favorites"))
  implementation(libs.lifecycle.runtime.compose)

  debugImplementation(libs.androidx.ui.tooling)

  testImplementation(this.project(":beer-domain:fakes"))
  testImplementation(libs.striktCore)
  testImplementation(libs.turbine)
}
