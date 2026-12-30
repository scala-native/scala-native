package scala.util

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class PropertiesTest {
  @Test def propertiesReleaseVersion(): Unit = {
    assertTrue(Properties.releaseVersion != null)
  }

  @Test def propertiesVersionNumberString(): Unit = {
    // Scala 3.0 - 3.7 use the standard library of Scala 2.13
    val expectedPrefix = Platform.scalaVersion.split('.').take(2) match {
      case Array("3", minor) if minor.toInt < 8 => "2.13."
      case Array(major, minor)                  => s"$major.$minor."
    }
    val version = Properties.versionNumberString
    assertTrue(version, version.startsWith(expectedPrefix))
    assertEquals(s"version $version", Properties.versionString)
    assertEquals(
      Some(version),
      Properties.releaseVersion.orElse(Properties.developmentVersion)
    )
  }

  @Test def allLibraryProperties(): Unit = {
    val banner = Seq("shell.banner", "shell.welcome")
      .flatMap(Properties.scalaPropOrNone(_))
      .headOption
    assertTrue(s"$banner", banner.exists(_.contains("""__\ \/ /__/ __ |""")))
  }

  @Test def PropertiesCopyrightString(): Unit = {
    assertTrue(Properties.copyrightString != null)
  }
}
