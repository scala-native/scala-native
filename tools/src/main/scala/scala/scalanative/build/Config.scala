package scala.scalanative
package build

import java.nio.file.{Files, Path, Paths}

/** An object describing how to configure the Scala Native toolchain. */
sealed trait Config {

  private val testSuffix = "-test"

  /** Base Directory for native work products, always absolute. */
  def baseDir: Path

  /** Indicates whether this is a test config or not. */
  def testConfig: Boolean

  /** Directory to emit intermediate compilation results. Calculated based on
   *  [[#baseDir]] / `native` or `native-test` if a test project. The build
   *  creates directories if they do not exist.
   */
  def workDir: Path

  /** Name of the project module from the build system. Must be unique amongst
   *  modules in the larger project.
   *
   *  @return
   *    moduleName
   */
  def moduleName: String

  /** Base name for executable or library, typically the project/module name
   *  from the build tool [[#moduleName]] or can be overridden by the user with
   *  [[NativeConfig#baseName]]. This must be unique over all module names and
   *  other `baseName`s in the project. Delegated method to
   *  [[NativeConfig#baseName]]
   */
  def baseName: String

  /** This is the name of the executable or library. Calculated based on a
   *  prefix for libraries `lib` for UNIX like OSes, [[#baseName]], `-test` if
   *  [[#testConfig]] is `true`, and the executable or library suffix depending
   *  on platform and library type.
   */
  def artifactName: String

  /** Final Path to the output file, executable or library. Calculated based on
   *  [[#baseDir]] `/` [[#artifactName]].
   */
  def artifactPath: Path

  /** Build path to support multiple main applications.
   *
   *  For libraries it is the same as the [[#artifactPath]] and for applications
   *  it resolves to [[#workDir]] `/` [[#artifactName]] and after the build it
   *  is copied to [[#artifactPath]].
   */
  def buildPath: Path

  /** Entry point for linking. */
  def mainClass: Option[String]

  /** Sequence of all NIR locations. */
  def classPath: Seq[Path]

  /** Sequence of all Scala sources locations used when mapping binary symbols
   *  with original sources.
   */
  def sourcesClassPath: Seq[Path]

  /** The logger used by the toolchain. */
  def logger: Logger

  /** The [[NativeConfig]] that is used by the developer to control settings. */
  def compilerConfig: NativeConfig

  /** Create a new config with given base directory. */
  def withBaseDir(value: Path): Config

  /** Create a new config with test (true) or normal config (false). */
  def withTestConfig(value: Boolean): Config

  /** Create a new config with the module name - required. */
  def withModuleName(value: String): Config

  /** Create new config with a fully qualified (with package) main class name as
   *  an [[Option]]. Only applicable if [[NativeConfig#buildTarget]] is a
   *  [[BuildTarget#application]].
   *
   *  @param value
   *    fully qualified main class name as an [[Option]], default [[None]]
   *  @return
   *    this config object
   */
  def withMainClass(value: Option[String]): Config

  /** Create a new config with given nir paths. */
  def withClassPath(value: Seq[Path]): Config

  /** Create a new config with given Scala sources paths. */
  def withSourcesClassPath(value: Seq[Path]): Config

  /** Create a new config with the given logger. */
  def withLogger(value: Logger): Config

  /** Create a [[Config]] with a new [[NativeConfig]]. */
  def withCompilerConfig(value: NativeConfig): Config

  /** Create a [[Config]] with a function which takes and returns a
   *  [[NativeConfig]].
   */
  def withCompilerConfig(fn: NativeConfig => NativeConfig): Config

  // delegated methods

  /** The garbage collector to use. */
  def gc: GC = compilerConfig.gc

  /** Compilation mode. */
  def mode: Mode = compilerConfig.mode

  /** The path to the `clang` executable. */
  def clang: Path = compilerConfig.clang

  /** The path to the `clang++` executable. */
  def clangPP: Path = compilerConfig.clangPP

  /** The options passed to LLVM's linker. */
  def linkingOptions: Seq[String] = compilerConfig.linkingOptions

  /** The compilation options passed to LLVM. */
  def compileOptions: Seq[String] = compilerConfig.compileOptions

  /** Should stubs be linked? */
  def linkStubs: Boolean = compilerConfig.linkStubs

  /** The LTO mode to use used during a release build. */
  def LTO: LTO = compilerConfig.lto

  /** Shall linker check that NIR is well-formed after every phase? */
  def check: Boolean = compilerConfig.check

  /** Shall linker dump intermediate NIR after every phase? */
  def dump: Boolean = compilerConfig.dump

  // helpers

  protected def nameSuffix = if (testConfig) testSuffix else ""

  /* Clang might cross compile, e.g. when it is a `zig cc` wrapper, so its
   * target is used rather than the build host, see
   * NativeConfig.configuredOrDetectedTripleName
   */
  private def targets(onHost: Boolean)(markers: String*): Boolean =
    compilerConfig.configuredOrDetectedTripleName
      .fold(onHost)(triple => markers.exists(triple.contains(_)))

  private[scalanative] lazy val targetsWindows: Boolean =
    targets(Platform.isWindows)("win32", "windows")

  /** Any of Apple platforms: macOS, iOS, tvOS, watchOS, visionOS */
  private[scalanative] lazy val targetsApple: Boolean =
    targets(Platform.isMac)("mac", "apple", "darwin")

  /** macOS only, see [[targetsApple]] */
  private[scalanative] lazy val targetsMac: Boolean =
    targetsApple && appleSdkName.isEmpty

  /** Name of the Xcode SDK required to build for Apple platforms other than
   *  macOS, e.g. `iphoneos` or `appletvsimulator`.
   */
  private[scalanative] lazy val appleSdkName: Option[String] =
    compilerConfig.configuredOrDetectedTripleName
      .filter(_ => targetsApple)
      .map(TargetTriple.parse(_))
      .flatMap { triple =>
        val isSimulator = triple.env == "simulator"
        def sdk(device: String, simulator: String) =
          Some(if (isSimulator) simulator else device)
        triple.os match {
          case "ios" if triple.env == "macabi" => None // uses the macOS SDK
          case "ios"     => sdk("iphoneos", "iphonesimulator")
          case "tvos"    => sdk("appletvos", "appletvsimulator")
          case "watchos" => sdk("watchos", "watchsimulator")
          case "xros"    => sdk("xros", "xrsimulator")
          case _         => None
        }
      }

  private[scalanative] lazy val targetsMsys: Boolean =
    targets(Platform.isMsys)("windows-msys")

  private[scalanative] lazy val targetsCygwin: Boolean =
    targets(Platform.isCygwin)("windows-cygnus")

  private[scalanative] lazy val targetsWindowsGnu: Boolean =
    targetsWindows &&
      compilerConfig.configuredOrDetectedTriple.env.startsWith("gnu")

  private[scalanative] lazy val targetsLinux: Boolean =
    targets(Platform.isLinux)("linux")

  private[scalanative] lazy val targetsFreeBSD: Boolean =
    targets(Platform.isFreeBSD)("freebsd")

  private[scalanative] lazy val targetsOpenBSD: Boolean =
    targets(Platform.isOpenBSD)("openbsd")

  private[scalanative] lazy val targetsNetBSD: Boolean =
    targets(Platform.isNetBSD)("netbsd")

  private[scalanative] lazy val targetsAarch64: Boolean =
    compilerConfig.configuredOrDetectedTriple.arch match {
      case TargetTriple.Arch.aarch64 | TargetTriple.Arch.aarch64_be => true
      case _                                                        => false
    }

  private[scalanative] lazy val targetsX86_64: Boolean =
    compilerConfig.configuredOrDetectedTriple.arch == TargetTriple.Arch.x86_64

  /** Generated code and the runtime keep frame pointers, and stack traces walk
   *  them. Compact unwind info on Apple arm64 needs them too. Outside Apple the
   *  walk trusts frame records only in our own image, which a static library
   *  shares with host code.
   */
  private[scalanative] lazy val keepsFramePointers: Boolean =
    (targetsAarch64 || targetsX86_64) && !targetsWindows &&
      !compilerConfig.is32BitPlatform &&
      (targetsApple || compilerConfig.buildTarget != BuildTarget.LibraryStatic)

  /** Stack traces name Scala methods from a table emitted by codegen. Not
   *  needed on Apple platforms, where dladdr reads the full symbol table.
   */
  private[scalanative] lazy val usesSymbolTable: Boolean = !targetsApple

  /** Keeps mangled names out of the ELF dynamic symbol table, which `strip`
   *  cannot remove.
   */
  private[scalanative] lazy val hidesMangledSymbols: Boolean =
    usesSymbolTable && !targetsWindows

  // see https://no-color.org/
  private[scalanative] lazy val noColor: Boolean = sys.env.contains("NO_COLOR")

  /** Settings of the garbage collector, including the ones taken from the
   *  environment of the build and the defaults.
   */
  private[scalanative] lazy val gcSettings: GarbageCollectorConfig =
    GarbageCollectorConfig.Settings.resolve(compilerConfig).values

  /** Experimental: generated code calls the write barrier of Immix and Commix
   *  before storing references into heap objects. Enabled by the generational
   *  collection, see GarbageCollectorConfig.generational, or on its own by the
   *  define that compiles the barrier into the GC.
   */
  private[scalanative] lazy val useGCWriteBarrier =
    compilerConfig.gc match {
      case GC.Immix  => useGenerationalGC || hasWriteBarrierDefine
      case GC.Commix => hasWriteBarrierDefine
      case _         => false
    }

  /** Experimental: GarbageCollectorConfig.generational, which only Immix
   *  accepts.
   */
  private[scalanative] lazy val useGenerationalGC =
    gcSettings.generational.contains(true)

  /** Bits of the address window the heap is aligned to, where the write barrier
   *  indexes the object metadata with the masked address of an object. None
   *  where it checks the heap range instead: Windows commits reserved memory
   *  explicitly, and 32-bit targets lack the address space. Passed to the GC as
   *  SCALANATIVE_GC_BARRIER_WINDOW_BITS.
   */
  private[scalanative] lazy val gcBarrierWindowBits: Option[Int] =
    if (useGCWriteBarrier && !compilerConfig.is32BitPlatform && !targetsWindows)
      Some(40)
    else None

  /** Whether the slow paths of the write barrier keep the caller's registers,
   *  so that the fast path does not make the values live across it spill.
   *  Passed to the GC as SCALANATIVE_GC_BARRIER_PRESERVE_MOST.
   */
  private[scalanative] lazy val gcBarrierPreservesMost: Boolean =
    useGCWriteBarrier && !targetsWindows && {
      compilerConfig.configuredOrDetectedTriple.arch match {
        case TargetTriple.Arch.aarch64 | TargetTriple.Arch.x86_64 => true
        case _                                                    => false
      }
    }

  private def hasWriteBarrierDefine = {
    val define = "-DSCALANATIVE_GC_WRITE_BARRIER"
    (compilerConfig.compileOptions ++ compilerConfig.cOptions)
      .exists(option => option == define || option.startsWith(define + "="))
  }

  /** Whether the program is built to be followed in a debugger: its local
   *  variables are described and nothing is optimized, so the code is generated
   *  to keep every one of them readable at every line.
   */
  private[scalanative] lazy val isDebuggerBuild: Boolean =
    compilerConfig.sourceLevelDebuggingConfig.generateLocalVariables &&
      compilerConfig.mode == Mode.debug

  /** Trap-based safepoints coordinate STW across mutators; they require
   *  multithreaded linking and must stay off when `multithreadingSupport` is
   *  false so nativelib and LLVM agree with [[codegen.Lower.depends]].
   */
  private[scalanative] lazy val useTrapBasedGCYieldPoints =
    compilerConfig.gc match {
      case GC.Immix | GC.Commix | GC.Experimental =>
        compilerConfig.multithreadingSupport && {
          /* GarbageCollectorConfig.trapBasedYieldPoints, else the
           * SCALANATIVE_GC_TRAP_BASED_YIELDPOINTS environment variable.
           */
          gcSettings.trapBasedYieldPoints
            .getOrElse(compilerConfig.mode.isInstanceOf[Mode.Release])
        }
      case _ => false
    }

  private lazy val requestsCppExceptions: Boolean = {
    val disabled = compilerConfig.cppOptions.contains("-fno-cxx-exceptions")
    val enabled = compilerConfig.cppOptions.contains("-fcxx-exceptions")
    !disabled && enabled
  }

  /** Scala code uses landing pads and the personality of the runtime instead of
   *  C++ exceptions. Needs a 64-bit MSVC target.
   */
  private[scalanative] lazy val usingWindowsLandingPads: Boolean =
    targetsWindows && !requestsCppExceptions &&
      (targetsX86_64 || targetsAarch64) &&
      !targetsWindowsGnu && !targetsMsys && !targetsCygwin

  private[scalanative] lazy val usingCppExceptions: Boolean =
    requestsCppExceptions || (targetsWindows && !usingWindowsLandingPads)
}

/** Factory to create [[#empty]] [[Config]] objects */
object Config {

  /** Default empty config object where all of the fields are left blank or the
   *  default value.
   */
  def empty: Config =
    Impl(
      baseDir = Paths.get("").toAbsolutePath(),
      testConfig = false,
      moduleName = "",
      mainClass = None,
      classPath = Seq.empty,
      sourcesClassPath = Seq.empty,
      compilerConfig = NativeConfig.empty
    )(Logger.default)

  private final case class Impl(
      baseDir: Path,
      testConfig: Boolean,
      moduleName: String,
      mainClass: Option[String],
      classPath: Seq[Path],
      sourcesClassPath: Seq[Path],
      compilerConfig: NativeConfig
  )(implicit
      val logger: Logger // Exclude logger from hashCode calculation https://stackoverflow.com/questions/10373715/scala-ignore-case-class-field-for-equals-hascode
  ) extends Config {

    def withBaseDir(value: Path): Config =
      copy(baseDir = value.toAbsolutePath())

    def withTestConfig(value: Boolean): Config =
      copy(testConfig = value)

    def withModuleName(value: String): Config =
      copy(moduleName = value)

    def withMainClass(value: Option[String]): Config =
      copy(mainClass = value)

    def withClassPath(value: Seq[Path]): Config =
      copy(classPath = value)

    def withSourcesClassPath(value: Seq[Path]): Config =
      copy(sourcesClassPath = value)

    override def withCompilerConfig(value: NativeConfig): Config =
      copy(compilerConfig = value)

    override def withCompilerConfig(fn: NativeConfig => NativeConfig): Config =
      copy(compilerConfig = fn(compilerConfig))

    override def withLogger(value: Logger): Config =
      copy()(value)

    override lazy val workDir: Path =
      baseDir.resolve(s"native$nameSuffix")

    override lazy val baseName: String =
      compilerConfig.baseName match {
        case bn if bn.nonEmpty => bn
        case _                 => moduleName
      }

    override lazy val artifactName: String =
      artifactName(baseName)

    override lazy val artifactPath: Path =
      baseDir.resolve(artifactName)

    override lazy val buildPath: Path =
      compilerConfig.buildTarget match {
        case BuildTarget.Application =>
          workDir.resolve(artifactName(mainClass.get))
        case _: BuildTarget.Library =>
          baseDir.resolve(artifactName)
      }

    private def artifactName(name: String) = {
      val ext = compilerConfig.buildTarget match {
        case BuildTarget.Application =>
          if (targetsWindows) ".exe" else ""
        case BuildTarget.LibraryDynamic =>
          if (targetsWindows) ".dll"
          else if (targetsMac) ".dylib"
          else ".so"
        case BuildTarget.LibraryStatic =>
          if (targetsWindows) ".lib"
          else ".a"
      }
      val namePrefix = compilerConfig.buildTarget match {
        case BuildTarget.Application => ""
        case _: BuildTarget.Library  => if (targetsWindows) "" else "lib"
      }
      s"$namePrefix${name}$nameSuffix$ext"
    }

    override def toString: String = {
      def formatClassPath(cp: Seq[Path]) =
        cp.mkString("List(", "\n".padTo(22, ' '), ")")

      s"""|Config(
          | - baseDir:          $baseDir
          | - testConfig:       $testConfig
          | - workDir:          $workDir
          | - moduleName:       $moduleName
          | - baseName:         $baseName
          | - artifactName:     $artifactName
          | - artifactPath:     $artifactPath
          | - buildPath:        $buildPath
          | - mainClass:        $mainClass
          | - classPath:        ${formatClassPath(classPath)}
          | - sourcesClasspath: ${formatClassPath(sourcesClassPath)}
          | - compilerConfig:   $compilerConfig
          |)""".stripMargin
    }

  }
}
