import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.DynamicFeatureExtension
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.dsl.ManagedDevices
import com.android.build.api.dsl.TestExtension
import com.android.build.api.dsl.ManagedVirtualDevice
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Gradle Managed Devices: the test emulator is declared in the build, so Gradle provisions, boots,
 * runs and tears it down. The same device spec runs locally and in CI, with no hand-started AVD.
 *
 * Two recurring phone groups, deliberately:
 *
 * - **`ci`** uses **`atdApi35`**, the fast lane. ATD (Automated Test Device) images are headless
 *   and stripped of most system apps, so they use less RAM than a full image. API 35 is the highest
 *   level Google publishes ATD images for.
 * - **`compat`** uses **`pixel9Api37`**, matching the project's `targetSdk` (37) on a full image.
 *   It exercises the latest platform APIs and production target behavior; there are no ATD images
 *   for API 37.
 *
 * **`pixelTabletApi35`** is invoked directly for `:app`'s expanded-width journey, keeping tablet
 * coverage focused on the adaptive shell. CI workflows own the phone groups' cadence.
 *
 *     ./gradlew :app:atdApi35DebugAndroidTest       # one device, one module
 *     ./gradlew ciGroupDebugAndroidTest             # CI phone group, every opted-in module
 *     ./gradlew compatGroupDebugAndroidTest         # compatibility phone group, every opted-in module
 *     ./gradlew allDevicesDebugAndroidTest          # every device, every opted-in module
 *
 * Opt in per module (`id("billionbeers.android.managed.device")`) rather than applying this from
 * the shared convention - only modules with an `androidTest` source set have anything to run, and
 * applying it everywhere would generate dead tasks in every module.
 */
fun ManagedDevices.configureBillionBeersDevices(testedAbiForHost: String) {
    // Task names derive from the device names: `atdApi35DebugAndroidTest`, `atdApi35Setup`, ...
    val fastLane = localDevices.create("atdApi35") {
        device = "Pixel 6"
        sdkVersion = 35
        // AGP 10 changes the tested-APK default to arm64-v8a. Pin the APK to the managed image's
        // host-native ABI: x86_64 on Linux CI, arm64-v8a on Apple Silicon. An unconditional x86_64
        // pin makes dynamic-feature split installation fail locally with NO_MATCHING_ABIS.
        testedAbi = testedAbiForHost
        // google_atd, not aosp_atd: the app depends on Play Core (SplitInstall) and needs the
        // Google APIs present. ATD images have Google APIs but no Play Store - fine here, since
        // dynamic features are staged by bundletool local-testing rather than fetched from Play.
        systemImageSource = "google_atd"
    }

    val newest = localDevices.create("pixel9Api37") {
        device = "Pixel 9"
        sdkVersion = 37
        // API 37 ships only google_apis / google_apis_playstore - there are no ATD images and no
        // aosp images for it yet. Use google_apis: playstore images are not debuggable, so
        // instrumented tests cannot run on them.
        systemImageSource = "google_apis"
        // Required, not cosmetic. Every API 37 image is 16 KB-page (`..._ps16k`), but AGP 9.2.1
        // cannot yet infer that from sdkVersion 37 and would resolve a 4 KB image that does not
        // exist. Forcing the alignment is what makes the device resolvable at all.
        // Revisit when AGP learns API 37's page size - the config-time warning will disappear.
        pageAlignment = ManagedVirtualDevice.PageAlignment.FORCE_16KB_PAGES
    }

    localDevices.create("pixelTabletApi35") {
        device = "Pixel Tablet"
        sdkVersion = 35
        systemImageSource = "google_apis"
        testedAbi = testedAbiForHost
    }

    // Workflows own cadence; these groups define only the recurring phone device sets.

    groups.create("ci") {
        targetDevices.add(fastLane)
    }

    groups.create("compat") {
        targetDevices.add(newest)
    }

}

val testedAbiForHost = providers.systemProperty("os.arch").map { architecture ->
    when (architecture) {
        "aarch64", "arm64" -> "arm64-v8a"
        else -> "x86_64"
    }
}.get()

pluginManager.withPlugin("com.android.application") {
    extensions.configure<ApplicationExtension> {
        testOptions.managedDevices.configureBillionBeersDevices(testedAbiForHost)
    }
}
pluginManager.withPlugin("com.android.library") {
    extensions.configure<LibraryExtension> {
        testOptions.managedDevices.configureBillionBeersDevices(testedAbiForHost)
    }
}
pluginManager.withPlugin("com.android.dynamic-feature") {
    extensions.configure<DynamicFeatureExtension> {
        testOptions.managedDevices.configureBillionBeersDevices(testedAbiForHost)
    }
}
pluginManager.withPlugin("com.android.test") {
    extensions.configure<TestExtension> {
        testOptions.managedDevices.configureBillionBeersDevices(testedAbiForHost)
    }
}
pluginManager.withPlugin("com.android.kotlin.multiplatform.library") {
    extensions.configure<KotlinMultiplatformExtension> {
        targets.withType<KotlinMultiplatformAndroidLibraryTarget>().configureEach {
            // KMP device tests are opt-in per module, just like the Android plugin variants above.
            // They have their own managed-device DSL and task names (for example,
            // `atdApi35AndroidDeviceTest`).
            withDeviceTest {
                instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                managedDevices.configureBillionBeersDevices(testedAbiForHost)
            }
        }
    }
}
