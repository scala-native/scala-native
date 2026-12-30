package org.scalanative.testsuite.utils

// See also the scala.scalanative.runtime.Platform package.

import java.nio.file.{Files => JFiles, Path}

import scala.scalanative.buildinfo.ScalaNativeBuildInfo
import scala.scalanative.runtime

object Platform {
  type nooptimize = scala.scalanative.annotation.nooptimize

  def scalaVersion: String = ScalaNativeBuildInfo.scalaVersion

  final val executingInJVM = false

  final val executingInScalaJS = false

  final val executingInScalaNative = true

  final val hasCompliantArrayIndexOutOfBounds = true

  // historical usage, kept to avoid cascading changes.
  final val executingInJVMOnJDK8OrLower = false
  final val executingInJVMOnLowerThenJDK11 = false
  final val executingInJVMOnLowerThanJDK15 = false
  final val executingInJVMOnLowerThanJDK17 = false
  final val executingInJVMOnJDK17 = false

  // current usage, adapted from: Scala.js commit: b38201c dated: 2025-02-06
  def executingInJVMOnLowerThanJDK(version: Int): Boolean = false

  def executingInJVMWithJDKIn(range: Range): Boolean = false

  final val hasCompliantAsInstanceOfs = true

  private val osNameProp = System.getProperty("os.name")

  final val isFreeBSD = runtime.Platform.isFreeBSD()
  final val isOpenBSD = runtime.Platform.isOpenBSD()
  final val isNetBSD = runtime.Platform.isNetBSD()
  final val isLinux = runtime.Platform.isLinux()
  final val isAndroid = scala.scalanative.meta.LinktimeInfo.isAndroid
  final val isMacOs = runtime.Platform.isMac()
  // Any of Apple platforms, isMacOs is true only for macOS
  final val isApple = runtime.Platform.isApple()
  // iOS, tvOS, watchOS, visionOS: sandboxed, with a reduced C library
  final val isAppleEmbedded = isApple && !isMacOs
  final val isAppleSimulator =
    scala.scalanative.meta.LinktimeInfo.isAppleSimulator
  final val isWindows = runtime.Platform.isWindows()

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

  final val isArm64 = runtime.PlatformExt.isArm64
  final val is32BitPlatform =
    scala.scalanative.meta.LinktimeInfo.is32BitPlatform
  // Only the i386 System V ABI aligns 64-bit primitives to 4 bytes
  final val alignmentOf64BitPrimitives = {
    import scala.scalanative.meta.LinktimeInfo
    if (LinktimeInfo.is32BitPlatform && LinktimeInfo.target.arch == "i386" &&
        !LinktimeInfo.isWindows) 4
    else 8
  }
  final val asanEnabled = scala.scalanative.meta.LinktimeInfo.asanEnabled

  /* Scala Native has problem sending C signals on Apple arm64 hardware.
   * Hardware reporting in Scala Native is tricky. 'isArm64' reports true
   * when the process is running directly on 'bare metal' but _not_ when
   * the process is (Rosetta 2) translated running on arm64.
   *
   * The bug in question occurs in either case, so report lowest level
   * hardware.
   */

  final val hasArm64SignalQuirk =
    isArm64 || (runtime.Platform.probeMacX8664IsArm64() > 0)

  final val isMultithreadingEnabled =
    scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled

  final val supportsVirtualThreads =
    scala.scalanative.meta.LinktimeInfo.isVirtualThreadsSupported

  final val isWeakReferenceSupported =
    scala.scalanative.meta.LinktimeInfo.isWeakReferenceSupported

  def hasIPv6Loopback: Boolean = {
    import scala.scalanative.posix.netinet.in.IPPROTO_UDP
    import scala.scalanative.posix.sys.socket.{AF_INET6, SOCK_DGRAM}
    org.scalanative.testsuite.posixlib.sys.SocketTestHelpers
      .hasLoopbackAddress(AF_INET6, SOCK_DGRAM, IPPROTO_UDP)
  }

  // Scala Native has no settable default locale.
  def withDefaultLocale[T](languageTag: String)(body: => T): T = body

  /** Zeroes the stack below the caller, so that stale slots there do not keep
   *  objects reachable for the conservative GC.
   */
  @noinline def clobberStack(): Unit = {
    import scala.scalanative.unsafe._
    import scala.scalanative.unsigned._
    val size = 64 * 1024
    val buf = stackalloc[Byte](size)
    scala.scalanative.libc.string.memset(buf, 0, size.toCSize)
    keep(buf)
  }

  /** Runs `body` below a padded frame. `clobberStack` does not clear the top of
   *  its own frame, so stale slots `body` leaves right below the caller can
   *  outlive it there, inside slots that later calls leave uninitialized. Under
   *  the padding they lie in the range `clobberStack` clears.
   */
  @noinline def belowStackPadding[T](body: => T): T = {
    import scala.scalanative.unsafe._
    val pad = stackalloc[Byte](4096)
    val result = body
    keep(pad)
    result
  }

  // Keeps the stores above
  @noinline private def keep(buf: scala.scalanative.unsafe.Ptr[Byte]): Unit =
    if (buf(0) != 0) throw new IllegalStateException
}
