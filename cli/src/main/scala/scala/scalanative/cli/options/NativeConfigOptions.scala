package scala.scalanative.cli.options

import java.nio.file.Paths

import scala.util.Try

import scala.scalanative.build._
import scala.scalanative.cli.settings.{Options, Read}
import scala.scalanative.cli.utils.LinktimePropertyParser

object NativeConfigOptions extends Options[NativeConfig]("Native Config options:") {
  implicit val modeRead: Read[Mode] =
    Read.choice(
      "debug" -> Mode.debug,
      "release-fast" -> Mode.releaseFast,
      "release-size" -> Mode.releaseSize,
      "release-full" -> Mode.releaseFull
    )

  implicit val buildTargetRead: Read[BuildTarget] =
    Read.choice(
      "application" -> BuildTarget.application,
      "app" -> BuildTarget.application,
      "default" -> BuildTarget.application,
      "library-dynamic" -> BuildTarget.libraryDynamic,
      "library-shared" -> BuildTarget.libraryDynamic,
      "library-static" -> BuildTarget.libraryStatic
    )

  implicit val ltoRead: Read[LTO] =
    Read.choice("none" -> LTO.none, "thin" -> LTO.thin, "full" -> LTO.full)

  implicit val gcRead: Read[GC] =
    Read.choice(
      "immix" -> GC.immix,
      "commix" -> GC.commix,
      "boehm" -> GC.boehm,
      "none" -> GC.none
    )

  private val sanitizers = Seq(
    Sanitizer.ThreadSanitizer,
    Sanitizer.AddressSanitizer,
    Sanitizer.UndefinedBehaviourSanitizer
  )

  val mode = value[Mode]("--mode")(
    "<mode> (debug, release-fast or release-full)",
    "Scala Native compilation mode. [debug]"
  )(_.withMode(_))

  val buildTarget = value[BuildTarget]("--build-target")(
    "<build-target> (application, library-dynamic or library-static)",
    "Scala Native build target. [application]"
  )(_.withBuildTarget(_))

  val lto = value[LTO]("--lto")("<mode> (none, thin or full)", "Link-time optimisation mode. [none]")(_.withLTO(_))

  val gc = value[GC]("--gc")("<gc> (immix. commix, boehm, or none)", "Used garbage collector. [immix]")(_.withGC(_))

  val linkStubs = flag("--link-stubs")("Should stubs be linked? [false]")(_.withLinkStubs(true))

  val check = flag("--check")(
    "Shall linker check that NIR is well-formed after every phase? [false]"
  )(_.withCheck(true))

  val checkFatalWarnings = flag("--check-fatal-warnings")(
    "Shall linker NIR check treat warnings as errors? [false]"
  )(_.withCheckFatalWarnings(true))

  val checkFeatures = value[Boolean]("--check-features")(
    "<value>",
    "Shall build fail if it detects usage of unsupported feature on given platform? [true]"
  )(_.withCheckFeatures(_))

  val dump = flag("--dump")("Shall linker dump intermediate NIR after every phase? [false]")(_.withDump(true))

  val noOptimize = flag("--no-optimize")(
    "Should the resulting NIR code be not optimized? [false]"
  )(_.withOptimize(false))

  val embedResourcesInclude = value[String]("--embed-resources-include")(
    "<value>",
    "Add glob pattern for resource files that should be embeded in the binary [**]",
    repeatable = true
  )((c, x) => c.withResourceIncludePatterns(x +: c.resourceIncludePatterns))

  val embedResourcesExclude = value[String]("--embed-resources-exclude")(
    "<value>",
    "Add glob pattern for resource files that should not be embeded in the binary",
    repeatable = true
  )((c, x) => c.withResourceExcludePatterns(x +: c.resourceExcludePatterns))

  val embedResourcesMerge = validated[String]("--embed-resources-merge")(
    "<pattern=strategy>",
    "Strategy (keep-all, first, last, concat or deduplicate) for resources matching the glob pattern found in multiple classpath entries. The first matching one is used. [**=keep-all]",
    repeatable = true
  )((c, x) =>
    x.lastIndexOf('=') match {
      case idx if idx > 0 =>
        Try(ResourceMergeStrategy(x.substring(idx + 1))).toEither.left
          .map(_.getMessage())
          .map(strategy =>
            c.withResourceMergeStrategies(
              c.resourceMergeStrategies :+ (x.substring(0, idx) -> strategy)
            )
          )
      case _ =>
        Left(
          "Invalid format for 'embed-resources-merge', expected <pattern=strategy>"
        )
    }
  )

  val embedResources = flag("--embed-resources")(
    "Shall resources file be embeded into executable? [false]"
  )(_.withEmbedResources(true))

  val incrementalCompilation = flag("--incremental-compilation")(
    "Shall use incremental compilation mode for builds? (experimental) [false]"
  )(_.withIncrementalCompilation(true))

  val emitTextualIR = value[Boolean]("--emit-textual-ir")(
    "<value>",
    "Shall code generation write textual LLVM IR (.ll) instead of bitcode (.bc)? [false]"
  )(_.withEmitTextualIR(_))

  val multithreading = value[Boolean]("--multithreading", "--mt")(
    "<value>",
    "Should the target enable multihreading support for builds? [true]"
  )((c, x) => c.withMultithreading(Some(x)))

  val baseName = value[String]("--base-name")(
    "<value>",
    "Base name (without extension) used to generate names for build outputs. If empty `--base-name` would be resolved from `--outpath`"
  )((c, x) => c.withBaseName(x.trim()))

  val linktimeProperty = value[String]("--ltp")(
    "<keystring=value>",
    "User defined properties resolved at link-time. Multiple can be defined. Example: \"isCli=true\"",
    repeatable = true
  )((c, x) =>
    c.withLinktimeProperties(
      c.linktimeProperties + LinktimePropertyParser.parse(x)
    )
  )

  val serviceProviders = validated[String]("--service-providers")(
    "<serviceName:implementationName>",
    "Explicitly enabled service providers that should be avaiable in the executable",
    repeatable = true
  )((c, x) =>
    x.split(':') match {
      case Array(service, provider) =>
        val providers = c.serviceProviders.getOrElse(service, Nil)
        Right(
          c.withServiceProviders(
            c.serviceProviders.updated(service, providers ++ Seq(provider))
          )
        )
      case _ =>
        Left(
          "Invalid format for 'service-providers', expected <serviceName:implementationName>"
        )
    }
  )

  val linkingOption = value[String]("--linking-option")(
    "<passed-option>",
    "Linking options passed to LLVM. Multiple can be defined.",
    repeatable = true
  )((c, x) => c.withLinkingOptions(c.linkingOptions :+ x))

  val compileOption = value[String]("--compile-option")(
    "<passed-option>",
    "Compilation options passed to LLVM for C, C++ and LLVM IR sources, use --c-compile-option for C only flags such as -std. Multiple can be defined.",
    repeatable = true
  )((c, x) => c.withCompileOptions(c.compileOptions :+ x))

  val cCompileOption = value[String]("--c-compile-option", "--copt")(
    "<option>",
    "Compilation options used when compiling C files only. Multiple can be defined.",
    repeatable = true
  )((c, x) => c.withCOptions(c.cOptions :+ x))

  val cppCompileOption = value[String]("--cpp-compile-option", "--cppopt")(
    "<option>",
    "Compilation options used when compiling C++ files only. Multiple can be defined.",
    repeatable = true
  )((c, x) => c.withCppOptions(c.cppOptions :+ x))

  val targetTriple = value[String]("--target-triple")(
    "<config-string>",
    "Target triple. Defines OS, ABI and CPU architectures."
  )((c, x) => c.withTargetTriple(Some(x)))

  val clang = value[String]("--clang")(
    "<path-to-clang>",
    "Path to the `clang` executable. Internally discovered if not specified."
  )((c, x) => c.withClang(Paths.get(x)))

  val clangPP = value[String]("--clang-pp", "--clang++")(
    "<path-to-clang++>",
    "Path to the `clang++` executable. Internally discovered if not specified."
  )((c, x) => c.withClangPP(Paths.get(x)))

  val sanitizer = validated[String]("--sanitizer")(
    "<sanitizer> (thread, address or undefined)",
    "Sanitizer used to instrument the build."
  )((c, x) =>
    sanitizers.find(_.name == x) match {
      case Some(s) => Right(c.withSanitizer(s))
      case None    =>
        Left(
          s"Unsupported sanitizer type '$x', allowed values: ${sanitizers.map(_.name).mkString(", ")}"
        )
    }
  )
}
