package com.simtop.billionbeers.screenshot

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.Snapshot
import app.cash.paparazzi.SnapshotHandler
import app.cash.paparazzi.SnapshotVerifier
import app.cash.paparazzi.detectMaxPercentDifferenceDefault
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Keep the real rendered frame even on success. Paparazzi still owns verification and diffs. */
internal fun screenshotRule(deviceConfig: DeviceConfig, theme: String): Paparazzi {
  if (System.getProperty("billionbeers.screenshot.focus") == null) {
    return Paparazzi(deviceConfig = deviceConfig, theme = theme)
  }
  val output = checkNotNull(System.getProperty("billionbeers.screenshot.inventory"))
  check(java.lang.Boolean.getBoolean("paparazzi.test.verify"))
  val verifier = SnapshotVerifier(detectMaxPercentDifferenceDefault())
  val handler =
    object : SnapshotHandler by verifier {
      override fun newFrameHandler(
        snapshot: Snapshot,
        frameCount: Int,
        fps: Int,
      ): SnapshotHandler.FrameHandler {
        val frame = verifier.newFrameHandler(snapshot, frameCount, fps)
        return object : SnapshotHandler.FrameHandler by frame {
          override fun handle(image: BufferedImage) {
            val actual = File(output, "actual.png")
            check(actual.createNewFile()) { "Expected exactly one focused frame" }
            check(ImageIO.write(image, "png", actual))
            frame.handle(image)
          }
        }
      }
    }
  return Paparazzi(deviceConfig = deviceConfig, theme = theme, snapshotHandler = handler)
}
