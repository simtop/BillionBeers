plugins {
  id("foundation.module.graph")
}

moduleGraph {
  verificationTasks.set(
    mapOf(
      "unit" to setOf("test", "testDebugUnitTest", "jvmTest", "testAndroidHostTest", "wasmJsBrowserTest"),
      "screenshot" to setOf("verifyPaparazziDebug"),
      "instrumented" to setOf("ciGroupDebugAndroidTest", "ciGroupAndroidDeviceTest"),
      "native" to setOf("iosSimulatorArm64Test"),
      "web" to setOf("wasmJsBrowserTest"),
    )
  )
}
