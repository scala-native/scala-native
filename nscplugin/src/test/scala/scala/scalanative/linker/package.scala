package scala.scalanative

import java.nio.file.{Files, Path, Paths}

import org.junit.Assert.{assertEquals, assertThrows, assertTrue}

import scala.scalanative.api.CompilationFailedException
import scala.scalanative.io._
import scala.scalanative.util.Scope

package object linker {
  def compileAndLoad(
      sources: (String, String)*
  )(fn: Seq[nir.Defn] => Unit): Unit = {
    Scope { implicit in =>
      val outDir = Files.createTempDirectory("native-test-out")
      val compiler = NIRCompiler.getCompiler(outDir)
      val sourcesDir = NIRCompiler.writeSources(sources.toMap)
      val dir = VirtualDirectory.real(outDir)

      val defns = compiler
        .compile(sourcesDir)
        .toSeq
        .filter(_.toString.endsWith(".nir"))
        .map(outDir.relativize(_))
        .flatMap { path =>
          nir.serialization.deserializeBinary(dir, path)
        }
      fn(defns)
    }
  }

  def assertCompileError(code: String, expected: String): Unit = {
    val err = assertThrows(
      classOf[CompilationFailedException],
      () => NIRCompiler(_.compile(code))
    )
    assertTrue(err.getMessage(), err.getMessage().contains(expected))
  }

  def methodName(sig: nir.Sig): Option[String] = sig.unmangled match {
    case nir.Sig.Method(name, _, _) => Some(name)
    case _                          => None
  }

  def findMethod(
      defns: Seq[nir.Defn],
      name: String,
      owner: String = "Test$"
  ): nir.Defn.Define = {
    val matches = defns.collect {
      case d: nir.Defn.Define if (d.name match {
            case nir.Global.Member(nir.Global.Top(`owner`), sig) =>
              methodName(sig).contains(name)
            case _ => false
          }) =>
        d
    }
    assertEquals(s"Expected one $owner.$name definition", 1, matches.size)
    matches.head
  }

  def allInsts(defns: Seq[nir.Defn]): Seq[nir.Inst] =
    defns.collect { case defn: nir.Defn.Define => defn.insts }.flatten

  /** All operations whose results are named, in the order of evaluation */
  def allOps(defns: Seq[nir.Defn]): Seq[nir.Op] =
    allInsts(defns).collect { case nir.Inst.Let(_, op, _) => op }

  /** All lambdas created by given definitions */
  def lambdaOps(defns: Seq[nir.Defn]): Seq[nir.Op.Lambda] =
    allInsts(defns).flatMap {
      case nir.Inst.Let(_, op: nir.Op.Lambda, _) => op :: Nil
      case _                                     => Nil
    }

  /** Names of the SAM and bridge methods of a lambda */
  def lambdaMethodNames(op: nir.Op.Lambda): Seq[String] =
    (op.desc.sam +: op.desc.bridges).flatMap(methodName)

  /** Names of layout intrinsics left unresolved by the compiler plugin */
  def unresolvedLayoutIntrinsics(insts: Seq[nir.Inst]): Seq[String] =
    insts
      .collect { case nir.Inst.Let(_, nir.Op.Method(_, sig), _) => sig }
      .flatMap(methodName(_))
      .filter(Set("sizeOf", "alignmentOf"))
}
