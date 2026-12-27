package scala.scalanative
package build

import scala.sys.process._
import scala.util.{Failure, Success, Try}

import scala.scalanative.build.IO.RichPath
import scala.scalanative.linker.ReachabilityAnalysis

/** Target attributes of generated functions under LTO. LTO inlines only between
 *  functions whose target attributes agree, and clang gives C functions
 *  `target-cpu`, `target-features` and `tune-cpu`: generated functions get the
 *  same ones, so that runtime C code can be inlined into Scala code.
 */
private[scalanative] object TargetFunctionAttributes {

  /** Empty without LTO or when clang fails. */
  def apply(
      config: Config,
      analysis: ReachabilityAnalysis.Result
  ): Seq[(String, String)] =
    if (config.compilerConfig.lto == LTO.none) Nil
    else probe(config, analysis)

  /** Compiles a C function with the options of runtime sources. */
  private def probe(implicit
      config: Config,
      analysis: ReachabilityAnalysis.Result
  ): Seq[(String, String)] = {
    val command = (config.clang.abs +: LLVM.compileFlags("probe.c", Nil)) ++
      Seq("-x", "c", "-S", "-emit-llvm", "-o", "-", "-")
    val input = new java.io.ByteArrayInputStream("void f(void) {}".getBytes)
    Try((Process(command) #< input).!!(ProcessLogger(_ => ()))) match {
      case Success(ll) => parse(ll)
      case Failure(e)  =>
        config.logger.debug(s"No target attributes from clang: $e")
        Nil
    }
  }

  private val Attribute =
    "\"(target-cpu|target-features|tune-cpu)\"=\"([^\"]*)\"".r

  /** The target attributes of the first attribute group of a module. */
  def parse(ll: String): Seq[(String, String)] =
    ll.linesIterator.find(_.startsWith("attributes #")).toSeq.flatMap {
      Attribute.findAllMatchIn(_).map(m => m.group(1) -> m.group(2))
    }
}
