package scala.scalanative
package build

import java.io.{File, IOException}
import java.nio.file.attribute.{BasicFileAttributes, FileTime}
import java.nio.file.{Files, LinkOption, Path, Paths}
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

import scala.sys.process._
import scala.util.Try

import scala.scalanative.build.IO.RichPath

/** Utilities for discovery of command-line tools and settings required to build
 *  Scala Native applications.
 */
object Discover {

  /** Compilation mode name from SCALANATIVE_MODE env var or default. */
  def mode(): Mode =
    getenv("SCALANATIVE_MODE")
      .filterNot(_.isEmpty())
      .map(build.Mode(_))
      .getOrElse(build.Mode.default)

  def optimize(): Boolean =
    getenv("SCALANATIVE_OPTIMIZE").forall(BooleanOption.parse)

  /** Whether to write textual LLVM IR instead of bitcode, from the
   *  SCALANATIVE_EMIT_TEXTUAL_IR env var, false by default.
   */
  def emitTextualIR(): Boolean =
    getenv("SCALANATIVE_EMIT_TEXTUAL_IR").exists(BooleanOption.parse)

  /** LTO variant used for release mode from SCALANATIVE_LTO env var or default.
   */
  def LTO(): LTO =
    getenv("SCALANATIVE_LTO")
      .filterNot(_.isEmpty())
      .map(build.LTO(_))
      .getOrElse(build.LTO.None)

  /** GC variant used from SCALANATIVE_GC env var or default. */
  def GC(): GC =
    getenv("SCALANATIVE_GC")
      .filterNot(_.isEmpty())
      .map(build.GC(_))
      .getOrElse(build.GC.default)

  /** Use the clang binary on the path or via LLVM_BIN env var. */
  def clang(): Path = {
    val path = discover("clang", "LLVM_BIN")
    checkClangVersion(path, Logger.default)
    path
  }

  /** Use the clang++ binary on the path or via LLVM_BIN env var. */
  def clangpp(): Path = {
    val path = discover("clang++", "LLVM_BIN")
    checkClangVersion(path, Logger.default)
    path
  }

  /** Use llvm-config binary on the path or via LLVM_BIN env var */
  private lazy val llvmConfigCLI: String =
    tryDiscover("llvm-config", "LLVM_BIN")
      .map(_.toAbsolutePath.toString)
      .getOrElse("llvm-config")

  private def filterExisting(paths: Seq[String]): Seq[String] =
    paths.filter(new File(_).exists())

  /** Find default clang compilation options.
   *
   *  Include dirs come from `SCALANATIVE_INCLUDE_DIRS`; extra flags separated
   *  by whitespace or semicolons are appended from
   *  `SCALANATIVE_COMPILE_OPTIONS`.
   */
  def compileOptions(): Seq[String] = {
    // dirs: standard, macports, brew M1 arm
    val includeDirs =
      getenv("SCALANATIVE_INCLUDE_DIRS")
        .map(_.split(File.pathSeparatorChar).toSeq)
        .getOrElse(
          filterExisting(
            Seq(
              "/usr/local/include",
              "/opt/local/include",
              "/opt/homebrew/include"
            )
          )
        )
    defaultCompileOptions(
      includeDirs = includeDirs,
      extraOptions = getenv("SCALANATIVE_COMPILE_OPTIONS").getOrElse("")
    )
  }

  // LLVM's own include dir is not added: it can shadow system headers such as
  // unwind.h and may belong to a different toolchain than the configured clang.
  private[scalanative] def defaultCompileOptions(
      includeDirs: Seq[String],
      extraOptions: String = ""
  ): Seq[String] =
    (includeDirs.map(s => s"-I$s") :+ "-Qunused-arguments") ++
      splitOptions(extraOptions)

  /** Find default options passed to the system's native linker.
   *
   *  Library dirs come from `SCALANATIVE_LIB_DIRS`; extra flags separated by
   *  whitespace or semicolons, e.g. `-l<name>`, are appended from
   *  `SCALANATIVE_LINKING_OPTIONS`.
   */
  def linkingOptions(): Seq[String] = {
    def llvmLibDirs =
      Try(Process(s"$llvmConfigCLI --libdir").lineStream_!.toSeq)
        .getOrElse(Seq.empty)

    val libDirs =
      getenv("SCALANATIVE_LIB_DIRS")
        .map(_.split(File.pathSeparatorChar).toSeq)
        .getOrElse(
          filterExisting(
            Seq("/usr/local/lib", "/opt/local/lib", "/opt/homebrew/lib")
          )
        )

    defaultLinkingOptions(
      libDirs = libDirs,
      llvmLibDirs = llvmLibDirs,
      targetsMac = Platform.isMac,
      extraOptions = getenv("SCALANATIVE_LINKING_OPTIONS").getOrElse("")
    )
  }

  private[scalanative] def defaultLinkingOptions(
      libDirs: Seq[String],
      llvmLibDirs: => Seq[String],
      targetsMac: Boolean,
      extraOptions: String = ""
  ): Seq[String] = {
    // On Darwin, adding LLVM's own libdir pollutes application links with
    // Homebrew runtime libraries such as libunwind and produces linker noise.
    val extraLibDirs = if (targetsMac) Nil else llvmLibDirs
    (libDirs ++ extraLibDirs).map(s => s"-L$s") ++ splitOptions(extraOptions)
  }

  private def splitOptions(options: String): Seq[String] =
    options.split("[\\s;]+").filter(_.nonEmpty).toSeq

  private case class ClangInfo(
      majorVersion: Int,
      fullVersion: String,
      targetTriple: String,
      isApple: Boolean
  )
  private def clangInfo(implicit config: NativeConfig): ClangInfo =
    clangInfo(config.clang, config.targetOptions)

  /* The target options make clang report, in its normalized form, the triple
   * they select instead of its default one.
   */
  private def clangInfo(
      clang: Path,
      targetOptions: Seq[String] = Nil
  ): ClangInfo =
    clangProbes
      .computeIfAbsent(
        (clang.abs, targetOptions, BinaryVersion.of(clang)),
        _ => new ClangProbe(clang, targetOptions)
      )
      .info

  /* Kept for the life of the JVM. Configs of one build differ in options that
   * do not change the answers of clang, which are the same for all of them.
   */
  private val clangProbes =
    new ConcurrentHashMap[
      (String, Seq[String], Option[BinaryVersion]),
      ClangProbe
    ]

  /* Runs clang outside of the map, so that only threads with the same question
   * wait for it. A lazy val that fails is evaluated again by the next use.
   */
  private class ClangProbe(clang: Path, targetOptions: Seq[String]) {
    lazy val info: ClangInfo = runClang(clang, targetOptions)
  }

  /** Tells whether the binary behind a path was replaced */
  private case class BinaryVersion(path: Path, size: Long, modified: FileTime)
  private object BinaryVersion {

    /** None if there is no such file */
    def of(binary: Path): Option[BinaryVersion] =
      try {
        val path = binary.toRealPath()
        val attrs = Files.readAttributes(path, classOf[BasicFileAttributes])
        Some(BinaryVersion(path, attrs.size(), attrs.lastModifiedTime()))
      } catch { case _: IOException => None }
  }

  /** Might `binary` start another compiler without a change of its own? True
   *  for the clang of macOS, which runs the one of the selected Xcode, for
   *  ccache and for scripts.
   */
  private[build] def isCompilerLauncher(binary: Path): Boolean =
    try {
      val path = binary.toRealPath()
      def isScript = {
        val in = Files.newInputStream(path)
        try in.read() == '#' && in.read() == '!'
        finally in.close()
      }
      (Platform.isMac && path.startsWith("/usr/bin")) ||
        !path.getFileName().toString().startsWith("clang") ||
        isScript
    } catch { case _: IOException => true }

  private def runClang(
      clang: Path,
      targetOptions: Seq[String]
  ): ClangInfo = {
    val versionCommand = (clang.abs +: targetOptions) :+ "--version"
    val cmdString = versionCommand.mkString(" ")
    val processLines = Process(versionCommand)
      .lineStream_!(silentLogger())
      .toList

    val (versionString, targetString) = processLines match {
      case version :: target :: _ => (version, target)
      case _                      =>
        throw new BuildException(
          s"""|Problem running '$cmdString'. Please check clang setup.
              |Refer to ($docSetup)""".stripMargin
        )
    }

    // Apple macOS clang is different vs brew installed or Linux
    // Apple LLVM version 10.0.1 (clang-1001.0.46.4)
    // clang version 11.0.0
    try {
      val versionArray = versionString.split(" ")
      val versionIndex = versionArray.indexWhere(_.equals("version"))
      val version = versionArray(versionIndex + 1)
      ClangInfo(
        majorVersion = version.takeWhile(_.isDigit).toInt,
        fullVersion = version,
        targetTriple = targetString.drop("Target: ".size),
        isApple = versionString.startsWith("Apple")
      )
    } catch {
      case t: Throwable =>
        throw new BuildException(
          s"""|Output from '$versionCommand' unexpected.
              |Was expecting '... version n.n.n ...'.
              |Got '$versionString'.
              |Cause: ${t}""".stripMargin
        )
    }
  }

  /** Tests whether the clang compiler is greater or equal to the minumum
   *  version required. Called when clang is discovered and at the start of each
   *  build, so this is where a compiler that might have changed unnoticed is
   *  asked again.
   */
  private[scalanative] def checkClangVersion(
      pathToClangBinary: Path,
      logger: Logger
  ): Unit = {
    if (isCompilerLauncher(pathToClangBinary)) {
      val path = pathToClangBinary.abs
      clangProbes.keySet().removeIf(_._1 == path)
    }
    val ClangInfo(majorVersion, version, _, _) = clangInfo(pathToClangBinary)
    resetWarningOnClangChange(pathToClangBinary)
    checkClangVersion(
      majorVersion,
      version,
      logger
    )
  }

  private[scalanative] def checkClangVersion(
      majorVersion: Int,
      version: String,
      logger: Logger
  ): Unit = {
    if (majorVersion < MinimumSupportedClangVersion) {
      throw new BuildException(
        s"""|Minimum version of clang is '$MinimumSupportedClangVersion'.
            |Discovered version '$version'.
            |Please refer to ($docSetup)""".stripMargin
      )
    }
    // Warn once about deprecated clang version (so that we don't spam users since nativeConfig is a task)
    if (majorVersion < WarnOnClangOlderThan &&
        warnedAboutDeprecatedClangVersion.compareAndSet(false, true)) {
      logger.warn(
        s"""|Using deprecated clang version '$version'.
            |Versions older than clang '$WarnOnClangOlderThan' can contain known bugs and runtime issues.
            |Please upgrade to clang '$WarnOnClangOlderThan' or newer.
            |Refer to ($docSetup)""".stripMargin
      )
    }
  }

  /** Minimum version of clang */
  private[scalanative] final val MinimumSupportedClangVersion = 15

  /** Minimum clang version that does not emit a deprecation warning. */
  private[scalanative] final val WarnOnClangOlderThan = 17

  private var lastCheckedClangPath: Option[Path] = None
  private val warnedAboutDeprecatedClangVersion = new AtomicBoolean(false)
  private def resetWarningOnClangChange(pathToClangBinary: Path): Unit =
    try {
      val llvmBinDir = pathToClangBinary.toRealPath().getParent()
      if (!lastCheckedClangPath.contains(llvmBinDir)) {
        lastCheckedClangPath = Some(llvmBinDir)
        warnedAboutDeprecatedClangVersion.set(false)
      }
    } catch {
      // ignore broken symlinks, we just want to check version
      case _: IOException => ()
    }

  /** Link to setup documentation */
  private[scalanative] val docSetup =
    "http://www.scala-native.org/en/latest/user/setup.html"

  private[scalanative] def tryDiscover(
      binaryName: String,
      envPath: String
  ): Try[Path] = Try(discover(binaryName, envPath))

  private[scalanative] def tryDiscover(
      binaryName: String
  ): Try[Path] = Try(discover(binaryName))

  /** Discover the binary path using environment variables or the command from
   *  the path.
   */
  private[scalanative] def discover(
      binaryName: String,
      envPath: Option[String]
  ): Path = {
    val binPath = envPath.flatMap(sys.env.get(_))

    val path =
      if (Platform.isWindows) {
        val binName = s"${binaryName}.exe"
        val arg = binPath.fold(binName)(p => s"$p:$binName")
        Process(Seq("where", arg))
          .lineStream_!(silentLogger())
          .map { p => Paths.get(p) }
          .headOption
      } else
        which(
          binaryName,
          binPath
            .filter(_.nonEmpty)
            .map(Seq(_))
            .getOrElse(getenv("PATH").toSeq.flatMap(searchDirs))
        )
    path
      .getOrElse {
        val envMessage = envPath
          .map(envPath => s"or via '$envPath' environment variable")
          .getOrElse("")
        throw new BuildException(
          s"""|'$binaryName' not found in PATH $envMessage.
              |Please refer to ($docSetup)""".stripMargin
        )
      }
  }

  /** The directories of a Unix `PATH`. An empty one, also at the end, is the
   *  current directory.
   */
  private[build] def searchDirs(path: String): Seq[String] =
    path.split(":", -1).toSeq

  /** The program that `which` of Unix finds, without starting a process */
  private[build] def which(program: String, dirs: Seq[String]): Option[Path] =
    dirs.iterator
      .map(Paths.get(_, program))
      .find(p => Files.isRegularFile(p) && Files.isExecutable(p))

  private[scalanative] def discover(binaryName: String, envPath: String): Path =
    discover(binaryName, Some(envPath))

  private[scalanative] def discover(binaryName: String): Path =
    discover(binaryName, None)

  /** Detect the target architecture.
   *
   *  @param clang
   *    A path to the executable `clang`.
   *  @return
   *    The detected target triple describing the target architecture.
   */
  def targetTriple(clang: Path): String = clangInfo(clang).targetTriple

  def targetTriple(implicit config: NativeConfig): String =
    clangInfo.targetTriple

  private def silentLogger(): ProcessLogger =
    ProcessLogger(_ => (), _ => ())

  private def getenv(key: String): Option[String] =
    Option(System.getenv.get(key))

  /** `SCALANATIVE_COMPACT_UNWIND=0`: keep DWARF unwind info on Apple. Part of
   *  the build's cache keys, like the settings of the garbage collector.
   */
  private[scalanative] def compactUnwindOptOut: Boolean =
    getenv("SCALANATIVE_COMPACT_UNWIND").contains("0")

  private[scalanative] object features {
    import FeatureSupport._

    /** Compact unwind info for functions with a personality other than C++'s or
     *  Objective-C's, which LLVM otherwise gives DWARF unwind info on Apple
     *  platforms. Clang 17 added the flag. Apple linkers fail when more than
     *  three personalities get compact unwind info; building with
     *  `SCALANATIVE_COMPACT_UNWIND=0` keeps DWARF unwind info instead.
     */
    def compactUnwindNonCanonical(implicit
        config: NativeConfig
    ): FeatureSupport =
      try {
        if (compactUnwindOptOut) Unavailable
        else if (clangInfo.majorVersion < 17) Unavailable
        else EnabledWithFlag("-femit-compact-unwind-non-canonical")
      } catch {
        case ex: Exception => Unavailable
      }

    /** The `llvm.threadlocal.address` intrinsic of LLVM 16, Apple clang 15 */
    def threadLocalAddress(implicit config: NativeConfig): FeatureSupport =
      try {
        val info = clangInfo
        if (info.majorVersion >= (if (info.isApple) 15 else 16)) Enabled
        else Unavailable
      } catch {
        case ex: Exception => Unavailable
      }

    sealed trait FeatureSupport {
      def isAvailable: Boolean = this match {
        case Unavailable => false
        case _           => true
      }
      def requiredFlag: Option[String] = this match {
        case EnabledWithFlag(flag) => Some(flag)
        case _                     => None
      }
    }
    object FeatureSupport {
      case object Unavailable extends FeatureSupport
      case object Enabled extends FeatureSupport
      case class EnabledWithFlag(compilationFlag: String) extends FeatureSupport
    }
  }
}
