package scala.scalanative
package build

import java.nio.file.Files

import scala.sys.process._
import scala.util.{Failure, Success, Try}

import scala.scalanative.build.IO.RichPath

/** Target attributes that clang gives to functions: `target-cpu`,
 *  `target-features` and `tune-cpu`. They depend on the target and on options
 *  such as `-march`.
 *
 *  Under LTO generated functions get the same ones as C functions. LTO inlines
 *  only between functions whose target attributes agree, so that runtime C code
 *  can be inlined into Scala code.
 *
 *  Without LTO generated functions have no such attributes, and clang compiles
 *  them with the ones that follow from the options for LLVM IR. These are read
 *  only to know the features that generated code can use.
 */
private[scalanative] object TargetFunctionAttributes {

  final val Features = "target-features"

  /** The attributes written to generated functions, empty without LTO or when
   *  clang fails.
   */
  def apply(config: Config): Seq[(String, String)] =
    if (config.compilerConfig.lto == LTO.none) Nil
    else config.targetFunctionAttributes

  /** Compiles a C function with the options of runtime sources under LTO, or
   *  with the ones of generated code. `features` are the ones it has on top of
   *  them. Use `config.targetFunctionAttributes`, which runs it once.
   */
  private[build] def probe(
      features: String*
  )(implicit config: Config): Seq[(String, String)] = {
    val flags =
      LLVM.targetProbeFlags(asIR = config.compilerConfig.lto == LTO.none)
    val command = (config.clang.abs +: flags) ++
      Seq("-x", "c", "-S", "-emit-llvm", "-o", "-", "-")
    val target =
      if (features.isEmpty) ""
      else s"""__attribute__((target("${features.mkString(",")}"))) """
    val source = s"${target}void $ProbeName(void) {}"
    val input = new java.io.ByteArrayInputStream(source.getBytes)
    Try {
      // Relative paths in the options resolve as in the C compile. A clean
      // build has not created the directory yet.
      Files.createDirectories(config.workDir)
      (Process(command, config.workDir.toFile) #< input)
        .!!(ProcessLogger(_ => ()))
    } match {
      case Success(ll) => parse(ll)
      case Failure(e)  =>
        config.logger.warn(s"No target attributes from clang: $e")
        Nil
    }
  }

  private final val ProbeName = "scalanative_target_probe"
  private val ProbeGroup = s"(?m)^define .*@$ProbeName\\(.* #(\\d+)".r
  private val Attribute =
    "\"(target-cpu|target-features|tune-cpu)\"=\"([^\"]*)\"".r

  /** The target attributes of the probe function in a module. */
  def parse(ll: String): Seq[(String, String)] =
    for {
      group <- ProbeGroup.findFirstMatchIn(ll).map(_.group(1)).toSeq
      line <- ll.linesIterator
        .find(_.startsWith(s"attributes #$group = "))
        .toSeq
      attribute <- Attribute.findAllMatchIn(line)
    } yield attribute.group(1) -> attribute.group(2)
}
