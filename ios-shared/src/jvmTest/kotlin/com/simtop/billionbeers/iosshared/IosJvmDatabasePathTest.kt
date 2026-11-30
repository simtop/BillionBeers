package com.simtop.billionbeers.iosshared

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class IosJvmDatabasePathTest {
  @Test
  fun databaseUsesTemporaryDirectoryWithoutTrailingSeparator() = runBlocking {
    val directory = Files.createTempDirectory("ios-bridge-path").toFile()
    val previous = System.getProperty("java.io.tmpdir")
    try {
      System.setProperty("java.io.tmpdir", directory.absolutePath)
      val runtime = IosDataRuntime.open(IosDataConfig("https://example.test/"))
      try {
        assertEquals(0, runtime.repository.countDBEntries())
      } finally {
        runtime.close()
      }
      assertTrue(directory.resolve("billionbeers-ios-shared-jvm.db").isFile)
    } finally {
      if (previous == null) System.clearProperty("java.io.tmpdir")
      else System.setProperty("java.io.tmpdir", previous)
      directory.deleteRecursively()
    }
  }
}
