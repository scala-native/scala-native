package org.scalanative.testsuite.javalib.lang

import java.nio.file.Paths
import java.util.Properties

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

class SystemTest {
  @Test def systemNanoTimeIsMonotonicallyIncreasing(): Unit = {
    var t0 = 0L
    var t1 = 0L

    // a monotonic function (or monotone function) is a function between ordered sets
    // that preserves or reverses the given order.
    // It shoud never be less, but could be equal,
    // so we want to test if time is correctly increasing during the test as well
    val startTime = System.nanoTime()
    for (_ <- 1 to 100000) {
      t1 = System.nanoTime()
      val diff = t1 - t0
      assertTrue(s"Diff in loop: $diff >= 0L", diff >= 0L)
      t0 = t1
    }
    val endTime = System.nanoTime()
    val elapsed = endTime - startTime
    assertTrue(s"After loop elapsed: $elapsed > 0L", elapsed > 0L)
  }

  // Ported from Doug Lea's JSR-166 CVS SystemTest (CC0).
  // Compare each inner interval with the outer interval from the other clock.
  @Test def testNanoTime(): Unit = {
    // Allow rounding on systems with a 60 Hz wall clock, as in the original test.
    val millisRound = 17L
    val m0 = System.currentTimeMillis()
    val n0 = System.nanoTime()
    Thread.sleep(1L)
    val m1 = System.currentTimeMillis()
    val n1 = System.nanoTime()
    Thread.sleep(50L)
    val m2 = System.currentTimeMillis()
    val n2 = System.nanoTime()
    Thread.sleep(1L)
    val m3 = System.currentTimeMillis()
    val n3 = System.nanoTime()

    assertTrue((n2 - n1) / 1000000L <= m3 - m0 + millisRound)
    assertTrue(m2 - m1 <= (n3 - n0) / 1000000L + millisRound)
  }

  @Test def systemGetenvShouldContainKnownEnvVariables(): Unit = {
    assertTrue("home", System.getenv().containsKey("HOME"))
    assertTrue("user", System.getenv().containsKey("USER"))
    assertTrue(System.getenv().containsKey("SCALA_NATIVE_ENV_WITH_EQUALS"))
    assertTrue(System.getenv().containsKey("SCALA_NATIVE_ENV_WITHOUT_VALUE"))
    assertFalse(
      System.getenv().containsKey("SCALA_NATIVE_ENV_THAT_DOESNT_EXIST")
    )
    assertTrue(
      System
        .getenv()
        .containsKey("SCALA_NATIVE_ENV_WITH_UNICODE")
    )
  }

  @Test def systemGetenvKeyShouldReadKnownEnvVariables(): Unit = {
    // assertEquals("scala-native", System.getenv().get("USER"))
    assertEquals("1+1=2", System.getenv("SCALA_NATIVE_ENV_WITH_EQUALS"))
    assertEquals("", System.getenv("SCALA_NATIVE_ENV_WITHOUT_VALUE"))
    assertEquals(null, System.getenv("SCALA_NATIVE_ENV_THAT_DOESNT_EXIST"))
    assertEquals(
      0x2192.toChar.toString,
      System
        .getenv()
        .get("SCALA_NATIVE_ENV_WITH_UNICODE")
    )

  }

  @Test def systemGetenvKeyPreservesCaseOnUnix(): Unit = {
    assumeFalse("environment is case-insensitive on Windows", isWindows)
    val name = "Scala_Native_Env_Mixed_Case"
    assertEquals("mixed", System.getenv(name))
    assertEquals("mixed", System.getenv().get(name))
    assertNull(System.getenv(name.toUpperCase()))
    assertNull(System.getenv().get(name.toUpperCase()))
  }

  @Test def systemGetenvKeyIsCaseInsensitiveOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    assertEquals("mixed", System.getenv("Scala_Native_Env_Mixed_Case"))
    assertEquals("mixed", System.getenv("SCALA_NATIVE_ENV_MIXED_CASE"))
    assertEquals("1+1=2", System.getenv("scala_native_env_with_equals"))
  }

  @Test def systemGetenvNullKeyThrows(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      System.getenv(null: String)
    )
  }

  @Test def propertyOsNameShouldBeSet(): Unit = {
    val osName = System.getProperty("os.name")
    assertNotNull("os.name should not be null", osName)
    assertTrue("os.name should not be empty", osName.nonEmpty)
    if (isMacOs) {
      assertEquals("Mac OS X", osName)
    } else if (isWindows) {
      assertTrue(
        s"os.name '$osName'",
        osName.matches("""Windows( Server)? \d+( R2)?|Windows (Vista|8\.1)""")
      )
    }
  }

  @Test def propertyOsVersionShouldBeSet(): Unit = {
    val osVersion = System.getProperty("os.version")
    assertNotNull("os.version should not be null", osVersion)
    assertTrue("os.version should not be empty", osVersion.nonEmpty)
    if (isWindows) {
      assertTrue(
        s"os.version '$osVersion' should match Windows version pattern",
        osVersion.matches("""\d+\.\d+""")
      )
    } else if (isApple) {
      // macOS version should be a dotted numeric string like "15.4" or "14.2.1"
      assertTrue(
        s"os.version '$osVersion' should match macOS version pattern",
        osVersion.matches("""\d+\.\d+(\.\d+)?""")
      )
    } else if (isLinux) {
      // Linux kernel version like "6.5.0-44-generic" or "7.0-RC1"
      assertTrue(
        s"os.version '$osVersion' should match Linux kernel version pattern",
        osVersion.matches("""\d+\.\d+.*""")
      )
    }
  }

  @Test def propertyOsArchOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    val arch = System.getProperty("os.arch")
    assertTrue(s"os.arch '$arch'", Set("amd64", "x86", "aarch64")(arch))
  }

  @Test def propertyUserNameOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    val userName = System.getProperty("user.name")
    assertNotNull("user.name", userName)
    assertTrue("user.name should not be empty", userName.nonEmpty)
    val envUserName = System.getenv("USERNAME")
    if (envUserName != null && envUserName.nonEmpty)
      assertEquals(envUserName, userName)
  }

  @Test def propertyUserLocaleOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    val language = System.getProperty("user.language")
    assertTrue(s"user.language '$language'", language.matches("[a-z]{2,3}"))
    val country = System.getProperty("user.country")
    assertTrue(s"user.country '$country'", country.matches("[A-Z]{2}|\\d{3}"))
  }

  @Test def propertyTmpDirOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    val tmpDir = System.getProperty("java.io.tmpdir")
    assertTrue(s"java.io.tmpdir '$tmpDir'", tmpDir.endsWith("\\"))
    assertTrue(
      s"java.io.tmpdir '$tmpDir'",
      new java.io.File(tmpDir).isDirectory()
    )
    val tmpEnv = System.getenv("TMP")
    // Drive- or root-relative values (C:temp, \temp) depend on per-drive state
    lazy val tmpPath = Paths.get(tmpEnv)
    if (tmpEnv != null && tmpEnv.nonEmpty &&
        (tmpPath.isAbsolute() || tmpPath.getRoot() == null)) {
      val resolved = tmpPath.toAbsolutePath().normalize().toString()
      val expected = if (resolved.endsWith("\\")) resolved else resolved + "\\"
      assertEquals(expected.toLowerCase(), tmpDir.toLowerCase())
    }
  }

  @Test def propertyUserHomeShouldBeSet(): Unit = {
    assertEquals(
      System.getProperty("user.home").toLowerCase(),
      System.getenv("HOME").toLowerCase()
    )
  }

  @Test def propertyUserDirShouldBeSet(): Unit = {
    val expected = {
      val base = System.getenv("SCALA_NATIVE_USER_DIR").toLowerCase()
      if (executingInJVM) Paths.get(base, "unit-tests", "jvm").toString()
      else base
    }

    val userDir = System.getProperty("user.dir").toLowerCase()
    // JVM project can end with Scala binary version suffix directory
    if (executingInJVM) assertTrue(userDir.startsWith(expected))
    else assertEquals(expected, userDir)
  }

  private def withRestoredProperties(body: => Unit): Unit = {
    val original = System.getProperties()
    try body
    finally System.setProperties(original)
  }

  @Test def setPropertiesRetainsIdentityAndReflectsMutations(): Unit =
    withRestoredProperties {
      val replacement = new Properties()
      replacement.setProperty("test.property", "initial")
      System.setProperties(replacement)
      assertSame(replacement, System.getProperties())
      assertEquals("initial", System.getProperty("test.property"))
      assertEquals("initial", System.setProperty("test.property", "updated"))
      assertEquals("updated", replacement.getProperty("test.property"))
      replacement.setProperty("test.property", "direct")
      assertEquals("direct", System.getProperty("test.property"))
      assertEquals("direct", System.clearProperty("test.property"))
      assertFalse(replacement.containsKey("test.property"))
      assertEquals("fallback", System.getProperty("test.property", "fallback"))
    }

  @Test def setPropertiesUsesSuppliedDefaultsWithoutAddingSystemDefaults()
      : Unit =
    withRestoredProperties {
      val defaults = new Properties()
      defaults.setProperty("user.home", "supplied-home")
      val replacement = new Properties(defaults)
      System.setProperties(replacement)
      assertEquals("supplied-home", System.getProperty("user.home"))
      for (key <- Seq(
            "user.dir",
            "user.name",
            "user.country",
            "user.language",
            "os.name"
          ))
        assertNull(System.getProperty(key))
      assertSame(replacement, System.getProperties())
      assertTrue(replacement.isEmpty())
      System.setProperty("user.home", "updated-home")
      assertEquals("updated-home", System.clearProperty("user.home"))
      assertEquals("supplied-home", System.getProperty("user.home"))
    }

  @Test def setPropertiesNullRecreatesDefaults(): Unit =
    withRestoredProperties {
      val original = System.getProperties()
      val replacement = new Properties()
      replacement.setProperty("test.property", "replacement")
      System.setProperties(replacement)
      System.setProperties(null)
      val reset = System.getProperties()
      assertNotSame(original, reset)
      assertNotSame(replacement, reset)
      assertNull(System.getProperty("test.property"))
      for (key <- Seq(
            "java.version",
            "os.name",
            "user.home",
            "user.dir",
            "line.separator"
          ))
        assertNotNull(key, System.getProperty(key))
      reset.setProperty("test.property", "modified-reset")
      System.setProperties(null)
      assertNotSame(reset, System.getProperties())
      assertNull(System.getProperty("test.property"))
      assertEquals("replacement", replacement.getProperty("test.property"))
    }

  @Test def setPropertiesDoesNotChangeLineSeparator(): Unit =
    withRestoredProperties {
      val separator = System.lineSeparator()
      val replacement = new Properties()
      replacement.setProperty("line.separator", "replacement")
      System.setProperties(replacement)
      assertEquals("replacement", System.getProperty("line.separator"))
      assertEquals(separator, System.lineSeparator())
    }

}
