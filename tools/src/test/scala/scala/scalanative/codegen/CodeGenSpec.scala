package scala.scalanative
package codegen

import java.nio.file.{Files, Path}

import scala.concurrent._
import scala.concurrent.duration._

import org.junit.Assert._

import scala.scalanative.build.BuildThreads.Implicits.global
import scala.scalanative.build.NativeConfig
import scala.scalanative.linker.ReachabilityAnalysis
import scalanative.build.{Config, ScalaNative}
import scalanative.util.Scope

/** Base class to test code generation */
abstract class CodeGenSpec extends OptimizerSpec {

  /** Inspect the same lowered NIR used by LLVM emission, before text formatting
   *  or LLVM optimization can hide entry ordering and exit paths.
   */
  def lowered[T](
      entry: String,
      sources: Map[String, String],
      setupConfig: NativeConfig => NativeConfig = identity,
      library: Boolean = false
  )(f: Seq[nir.Defn] => T): T =
    optimize(
      entry,
      sources,
      setupConfig.compose(_.withBaseName(entry).withEmitTextualIR(true))
    ) {
      case (config, optimized) =>
        val proxies =
          GenerateReflectiveProxies(optimized.dynimpls, optimized.defns)
        implicit val platform: PlatformInfo = PlatformInfo(config)
        implicit val metadata: Metadata =
          new Metadata(optimized, config, proxies)
        implicit val logger: build.Logger = config.logger
        val generated = Generate(
          if (library) None else ScalaNative.encodedMainClass(config),
          optimized.defns ++ proxies
        )
        f(Await.result(llvm.CodeGen.lower(generated), 1.minute))
    }

  /** Performs code generation on the given sources, as textual IR unless
   *  `setupConfig` says otherwise.
   *
   *  @param entry
   *    The entry point for the linker.
   *  @param sources
   *    Map from file name to file content representing all the code to compile
   *  @param fn
   *    A function to apply to the products of the compilation.
   *  @return
   *    The result of applying `fn` to the resulting file.
   */
  def codegen[T](
      entry: String,
      sources: Map[String, String],
      setupConfig: NativeConfig => NativeConfig = identity
  )(
      f: (Config, ReachabilityAnalysis.Result, Seq[Path]) => T
  ): T =
    optimize(
      entry,
      sources,
      setupConfig.compose(_.withBaseName(entry).withEmitTextualIR(true))
    ) {
      case (config, optimized) =>
        Scope { implicit in =>
          // Await each IR Future: the outer Future only starts them. Listing the
          // workdir early can see *-body.ll files that merge then deletes.
          val generators = Await.result(
            ScalaNative.codegen(config, optimized),
            1.minute
          )
          // Also when one of them fails: the workdir is deleted afterwards
          generators.foreach(Await.ready(_, 1.minute))
          val outfiles =
            Await.result(Future.sequence(generators), 1.minute)

          assertTrue("Empty code generator output", outfiles.nonEmpty)

          f(config, optimized, outfiles)
        }
    }

  protected def emittedIr(outfiles: Seq[Path]): CodeGenSpec.EmittedIr =
    new CodeGenSpec.EmittedIr(outfiles)

  /** Lines of the definition of the only function with `name` in its symbol. */
  protected def functionLines(
      ir: CodeGenSpec.EmittedIr,
      name: String
  ): Seq[String] = {
    def isDefinition(line: String) =
      line.startsWith("define") && line.contains(name)
    assertEquals(
      s"definitions of $name",
      1,
      ir.linesIterator.count(isDefinition)
    )
    ir.linesIterator.dropWhile(!isDefinition(_)).takeWhile(_ != "}").toList
  }
}

object CodeGenSpec {

  /** The textual IR of a program, kept as lines: on Native a fragmented heap
   *  may have no room for a single string of tens of megabytes.
   */
  final class EmittedIr(outfiles: Seq[Path]) {
    private val lines: Seq[String] = {
      val builder = List.newBuilder[String]
      outfiles.foreach { file =>
        val reader = Files.newBufferedReader(file)
        try
          Iterator
            .continually(reader.readLine())
            .takeWhile(_ != null)
            .foreach(builder += _)
        finally reader.close()
      }
      builder.result()
    }

    def linesIterator: Iterator[String] = lines.iterator

    /** Whether a line contains `text`. */
    def contains(text: String): Boolean = lines.exists(_.contains(text))
  }
}
