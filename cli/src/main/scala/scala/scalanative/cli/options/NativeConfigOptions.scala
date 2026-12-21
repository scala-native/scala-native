package scala.scalanative.cli.options

import scala.scalanative.build._
import scala.scalanative.cli.settings.{Read, Settings}
import scala.scalanative.cli.utils.NativeConfigParserImplicits._

case class NativeConfigOptions(
    mode: Mode = Mode.debug,
    buildTarget: BuildTarget = BuildTarget.application,
    lto: LTO = LTO.none,
    gc: GC = GC.immix,
    linkStubs: Boolean = false,
    check: Boolean = false,
    checkFatalWarnings: Boolean = false,
    checkFeatures: Option[Boolean] = None,
    dump: Boolean = false,
    noOptimize: Boolean = false,
    embedResources: Boolean = false,
    resourceIncludePatterns: List[String] = Nil,
    resourceExcludePatterns: List[String] = Nil,
    multithreading: Option[Boolean] = None,
    incrementalCompilation: Boolean = false,
    emitTextualIR: Option[Boolean] = None,
    baseName: Option[String] = None,
    ltp: List[String] = List.empty,
    linkingOption: List[String] = List.empty,
    compileOption: List[String] = List.empty,
    cCompileOptions: List[String] = List.empty,
    cppCompileOptions: List[String] = List.empty,
    targetTriple: Option[String] = None,
    clang: Option[String] = None,
    clangPP: Option[String] = None,
    serviceProviders: List[(String, String)] = Nil,
    sanitizer: Option[String] = None
)

object NativeConfigOptions {
  def declare(s: Settings[LinkerOptions]): Unit = {
    s.section("Native Config options:")
    s.value[Mode]("--mode")(
      "<mode> (debug, release-fast or release-full)",
      "Scala Native compilation mode. [debug]"
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(mode = x)))
    s.value[BuildTarget]("--build-target")(
      "<build-target> (application, library-dynamic or library-static)",
      "Scala Native build target. [application]"
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(buildTarget = x)))
    s.value[LTO]("--lto")(
      "<mode> (none, thin or full)",
      "Link-time optimisation mode. [none]"
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(lto = x)))
    s.value[GC]("--gc")(
      "<gc> (immix. commix, boehm, or none)",
      "Used garbage collector. [immix]"
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(gc = x)))
    s.flag("--link-stubs")(
      "Should stubs be linked? [false]"
    )(c => c.copy(nativeConfig = c.nativeConfig.copy(linkStubs = true)))
    s.flag("--check")(
      "Shall linker check that NIR is well-formed after every phase? [false]"
    )(c => c.copy(nativeConfig = c.nativeConfig.copy(check = true)))
    s.flag("--check-fatal-warnings")(
      "Shall linker NIR check treat warnings as errors? [false]"
    )(c =>
      c.copy(nativeConfig = c.nativeConfig.copy(checkFatalWarnings = true))
    )
    s.value[Boolean]("--check-features")(
      "<value>",
      "Shall build fail if it detects usage of unsupported feature on given platform? [true]"
    )((x, c) =>
      c.copy(nativeConfig = c.nativeConfig.copy(checkFeatures = Some(x)))
    )
    s.flag("--dump")(
      "Shall linker dump intermediate NIR after every phase? [false]"
    )(c => c.copy(nativeConfig = c.nativeConfig.copy(dump = true)))
    s.flag("--no-optimize")(
      "Should the resulting NIR code be not optimized? [false]"
    )(c => c.copy(nativeConfig = c.nativeConfig.copy(noOptimize = true)))
    s.value[String]("--embed-resources-include")(
      "<value>",
      "Add glob pattern for resource files that should be embeded in the binary [**]",
      repeatable = true
    )((x, c) =>
      c.copy(nativeConfig =
        c.nativeConfig.copy(resourceIncludePatterns =
          x :: c.nativeConfig.resourceIncludePatterns
        )
      )
    )
    s.value[String]("--embed-resources-exclude")(
      "<value>",
      "Add glob pattern for resource files that should not be embeded in the binary",
      repeatable = true
    )((x, c) =>
      c.copy(nativeConfig =
        c.nativeConfig.copy(resourceExcludePatterns =
          x :: c.nativeConfig.resourceExcludePatterns
        )
      )
    )
    s.flag("--embed-resources")(
      "Shall resources file be embeded into executable? [false]"
    )(c => c.copy(nativeConfig = c.nativeConfig.copy(embedResources = true)))
    s.flag("--incremental-compilation")(
      "Shall use incremental compilation mode for builds? (experimental) [false]"
    )(c =>
      c.copy(nativeConfig = c.nativeConfig.copy(incrementalCompilation = true))
    )
    s.value[Boolean]("--emit-textual-ir")(
      "<value>",
      "Shall code generation write textual LLVM IR (.ll) instead of bitcode (.bc)? [false]"
    )((x, c) =>
      c.copy(nativeConfig = c.nativeConfig.copy(emitTextualIR = Some(x)))
    )
    s.value[Boolean]("--multithreading", "--mt")(
      "<value>",
      "Should the target enable multihreading support for builds? [true]"
    )((x, c) =>
      c.copy(nativeConfig = c.nativeConfig.copy(multithreading = Some(x)))
    )
    s.value[String]("--base-name")(
      "<value>",
      "Base name (without extension) used to generate names for build outputs. If empty `--base-name` would be resolved from `--outpath`"
    )((x, c) =>
      c.copy(nativeConfig =
        c.nativeConfig
          .copy(baseName = Some(x).map(_.trim()).filter(_.nonEmpty))
      )
    )
    s.value[String]("--ltp")(
      "<keystring=value>",
      "User defined properties resolved at link-time. Multiple can be defined. Example: \"isCli=true\"",
      repeatable = true
    )((x, c) =>
      c.copy(nativeConfig = c.nativeConfig.copy(ltp = c.nativeConfig.ltp :+ x))
    )
    s.value[String]("--service-providers")(
      "<serviceName:implementationName>",
      "Explicitly enabled service providers that should be avaiable in the executable",
      repeatable = true
    )((x, c) =>
      x.split(':') match {
        case Array(serviceName, serviceImplementation) =>
          c.copy(nativeConfig =
            c.nativeConfig.copy(serviceProviders =
              c.nativeConfig.serviceProviders :+ (
                serviceName,
                serviceImplementation
              )
            )
          )
        case _ =>
          s.warn(
            "Invalid format for 'service-providers', expected <serviceName:implementationName>"
          )
          c
      }
    )
    s.value[String]("--linking-option")(
      "<passed-option>",
      "Linking options passed to LLVM. Multiple can be defined.",
      repeatable = true
    )((x, c) =>
      c.copy(nativeConfig =
        c.nativeConfig.copy(linkingOption = c.nativeConfig.linkingOption :+ x)
      )
    )
    s.value[String]("--compile-option")(
      "<passed-option>",
      "Compilation options passed to LLVM. Multiple can be defined.",
      repeatable = true
    )((value, c) =>
      c.copy(nativeConfig =
        c.nativeConfig
          .copy(cCompileOptions = c.nativeConfig.cCompileOptions :+ value)
      )
    )
    s.value[String]("--c-compile-option", "--copt")(
      "<option>",
      "Compilation options used when compiling C files only. Multiple can be defined.",
      repeatable = true
    )((value, c) =>
      c.copy(nativeConfig =
        c.nativeConfig
          .copy(cCompileOptions = c.nativeConfig.cCompileOptions :+ value)
      )
    )
    s.value[String]("--cpp-compile-option", "--cppopt")(
      "<option>",
      "Compilation options used when compiling C++ files only. Multiple can be defined.",
      repeatable = true
    )((value, c) =>
      c.copy(nativeConfig =
        c.nativeConfig
          .copy(cCompileOptions = c.nativeConfig.cppCompileOptions :+ value)
      )
    )
    s.value[String]("--target-triple")(
      "<config-string>",
      "Target triple. Defines OS, ABI and CPU architectures."
    )((x, c) =>
      c.copy(nativeConfig = c.nativeConfig.copy(targetTriple = Some(x)))
    )
    s.value[String]("--clang")(
      "<path-to-clang>",
      "Path to the `clang` executable. Internally discovered if not specified."
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(clang = Some(x))))
    s.value[String]("--clang-pp", "--clang++")(
      "<path-to-clang++>",
      "Path to the `clang++` executable. Internally discovered if not specified."
    )((x, c) => c.copy(nativeConfig = c.nativeConfig.copy(clangPP = Some(x))))
    s.value[String]("--sanitizer")(
      "<sanitizer> (thread, address or undefined)",
      "Sanitizer used to instrument the build."
    )({ (x, c) =>
      val supportedSanitizers = Seq("thread", "address", "undefined")
      if (supportedSanitizers.contains(x))
        c.copy(nativeConfig = c.nativeConfig.copy(sanitizer = Some(x)))
      else {
        s.warn(
          s"Unsupported sanitizer type '$x', allowed values: ${supportedSanitizers.mkString(", ")}"
        )
        c
      }
    })
  }
}
