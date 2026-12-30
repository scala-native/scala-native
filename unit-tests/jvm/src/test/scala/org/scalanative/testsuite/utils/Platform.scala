package org.scalanative.testsuite.utils

import java.nio.file.{Files => JFiles, Path}
import java.util.Locale

import scala.scalanative.buildinfo.ScalaNativeBuildInfo

object Platform {
  class DummyAnnotation extends scala.annotation.StaticAnnotation()
  type nooptimize = DummyAnnotation

  def scalaVersion: String = ScalaNativeBuildInfo.scalaVersion

  final val executingInJVM = true

  final val executingInScalaJS = false

  final val executingInScalaNative = false

  final val hasCompliantArrayIndexOutOfBounds = true

  final val executingInJVMOnJDK8OrLower = jdkVersion <= 8
  final val executingInJVMOnLowerThenJDK11 = jdkVersion < 11
  final val executingInJVMOnLowerThanJDK15 = jdkVersion < 15
  final val executingInJVMOnLowerThanJDK17 = jdkVersion < 17
  final val executingInJVMOnJDK17 = jdkVersion == 17

  // current usage, adapted from: Scala.js commit: b38201c dated: 2025-02-06
  def executingInJVMOnLowerThanJDK(version: Int): Boolean =
    jdkVersion < version

  def executingInJVMWithJDKIn(range: Range): Boolean =
    range.contains(jdkVersion)

  private lazy val jdkVersion = {
    val v = System.getProperty("java.version")
    if (v.startsWith("1.")) Integer.parseInt(v.drop(2).takeWhile(_.isDigit))
    else Integer.parseInt(v.takeWhile(_.isDigit))
  }

  final val hasCompliantAsInstanceOfs = true

  private val osNameProp = System.getProperty("os.name")
  final val isFreeBSD = osNameProp.equals("FreeBSD")
  final val isOpenBSD = osNameProp.equals("OpenBSD")
  final val isNetBSD = osNameProp.equals("NetBSD")
  final val isLinux = osNameProp.toLowerCase.contains("linux")
  final val isAndroid = false
  final val isMacOs = osNameProp.toLowerCase.contains("mac")
  final val isApple = isMacOs
  final val isAppleEmbedded = false
  final val isAppleSimulator = false
  final val isWindows = osNameProp.toLowerCase.startsWith("windows")

  /** True when the current process can create symbolic links. */
  lazy val canCreateSymbolicLinks: Boolean =
    probeCanCreateSymbolicLinks(isWindows)

  private def probeCanCreateSymbolicLinks(isWindows: Boolean): Boolean = {
    if (!isWindows) true
    else {
      var dir: Path = null
      try {
        dir = JFiles.createTempDirectory("scala-native-symlink-probe-")
        val target = dir.resolve("target")
        val link = dir.resolve("link")
        JFiles.createFile(target)
        JFiles.createSymbolicLink(link, target)
        JFiles.isSymbolicLink(link)
      } catch {
        case _: Exception => false
      } finally {
        if (dir != null) {
          try {
            JFiles.deleteIfExists(dir.resolve("link"))
            JFiles.deleteIfExists(dir.resolve("target"))
            JFiles.deleteIfExists(dir)
          } catch {
            case _: Exception => ()
          }
        }
      }
    }
  }

  private val osArch = System.getProperty("os.arch").toLowerCase(Locale.ROOT)
  final val isArm64 = {
    osArch == "arm64" || osArch == "aarch64"
  }

  final val is32BitPlatform = false
  final val asanEnabled = false
  final val hasArm64SignalQuirk = false

  final val isMultithreadingEnabled = true
  final val supportsVirtualThreads = jdkVersion >= 19
  final val isWeakReferenceSupported = true

  def hasIPv6Loopback: Boolean = {
    try {
      val ch = java.nio.channels.DatagramChannel.open(
        java.net.StandardProtocolFamily.INET6
      )
      try {
        ch.bind(
          new java.net.InetSocketAddress(
            java.net.InetAddress.getByName("::1"),
            0
          )
        )
        true
      } finally {
        ch.close()
      }
    } catch {
      case _: Exception => false
    }
  }

  def withDefaultLocale[T](languageTag: String)(body: => T): T = {
    val saved = Locale.getDefault()
    val savedFormat = Locale.getDefault(Locale.Category.FORMAT)
    val savedDisplay = Locale.getDefault(Locale.Category.DISPLAY)
    Locale.setDefault(Locale.forLanguageTag(languageTag))
    try body
    finally {
      Locale.setDefault(saved)
      Locale.setDefault(Locale.Category.FORMAT, savedFormat)
      Locale.setDefault(Locale.Category.DISPLAY, savedDisplay)
    }
  }

  def clobberStack(): Unit = ()

  def belowStackPadding[T](body: => T): T = body
}
