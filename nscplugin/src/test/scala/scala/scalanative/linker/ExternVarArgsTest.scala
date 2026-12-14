package scala.scalanative
package linker

import org.junit.Assert._
import org.junit.Test

class ExternVarArgsTest {

  // Since 3.8.0 when having 'extern trait FFI; extern object FFI extends FFI' both references to extern member would use trait member
  def refersOnlyToExternMember = buildinfo.ScalaNativeBuildInfo.scalaVersion
    .split("\\D")
    .take(3)
    .map(_.toInt) match {
    case Array(3, minor, _) => minor >= 8
    case _                  => false
  }

  private val MainMethod =
    nir.Global.Top("Test$").member(nir.Sig.Method("main", Seq(nir.Type.Unit)))

  private def mainInsts(defns: Seq[nir.Defn]): Seq[nir.Inst] = defns
    .collectFirst { case nir.Defn.Define(_, MainMethod, _, insts, _) => insts }
    .ensuring(_.isDefined, "Not found main method")
    .head

  @Test def unboxesVarArgs(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|import scala.scalanative.unsafe._
           | 
           |@extern trait FFI {
           |  def printf(format: CString, args: Any*): Unit = extern
           |}
           |@extern object FFI extends FFI
           |
           |object Test{
           |  def main(): Unit = {
           |    def string: Ptr[Byte] = ???
           |    def size: Ptr[Size] = ???
           |    def long: Ptr[Long] = ???
           |    def float: Ptr[Float] = ???
           |    FFI.printf(c"", !(string + 1), string, !size, !long, long, !float)
           |    val ffi: FFI = null
           |    ffi.printf(c"", !(string + 1), string, !size, !long, long, !float)
           |  }
           |}
           |""".stripMargin
    ) { defns =>
      val FFIModule = nir.Global.Top("FFI$")
      val FFITrait = nir.Global.Top("FFI")
      val PrintfSig = nir.Sig.Extern("printf")
      val PrintfMethod = FFIModule.member(PrintfSig)
      val PrintfTraitMethod = FFITrait.member(PrintfSig)

      // Enusre has correct signature
      defns
        .collect {
          case d @ nir.Defn.Declare(_, name @ PrintfMethod, ty)      => ty
          case d @ nir.Defn.Declare(_, name @ PrintfTraitMethod, ty) => ty
        }
        .ensuring(_.size == (if (refersOnlyToExternMember) 1 else 2))
        .foreach { ty =>
          assertEquals(ty.args.last, nir.Type.Vararg)
        }

      val expectedCallArgs = Seq(
        nir.Type.Ptr, // format CString
        nir.Type.Int, // byte extended to Int
        nir.Type.Ptr, // Ptr[Byte]
        nir.Type.Size, // size,
        nir.Type.Long, // long
        nir.Type.Ptr, // Ptr[Long]
        nir.Type.Double // float extended to double
      )
      mainInsts(defns)
        .collect {
          case nir.Inst.Let(
                _,
                nir.Op.Call(
                  _,
                  nir.Val.Global(PrintfMethod | PrintfTraitMethod, _),
                  args
                ),
                _
              ) =>
            args
        }
        .ensuring(
          _.size == 2,
          "Not found either tested method or the extern calls"
        )
        .foreach { callArgs =>
          assertEquals(expectedCallArgs.toList, callArgs.map(_.ty).toList)
        }
    }
  }

  @Test def resolvesLayoutIntrinsicsInVarArgs(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|import scala.scalanative.unsafe._
           |
           |@extern object FFI {
           |  def printf(format: CString, args: Any*): Unit = extern
           |}
           |
           |object Test{
           |  def main(): Unit =
           |    FFI.printf(c"", sizeOf[Long], sizeof[Long], alignmentOf[Long])
           |}
           |""".stripMargin
    ) { defns =>
      val PrintfMethod = nir.Global.Top("FFI$").member(nir.Sig.Extern("printf"))
      val insts = mainInsts(defns)
      val show = insts.map(_.show).mkString("\n")

      assertEquals(show, Nil, unresolvedLayoutIntrinsics(insts))
      assertEquals(
        show,
        Seq(
          Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Size, nir.Type.Int)
        ),
        insts.collect {
          case nir.Inst.Let(
                _,
                nir.Op.Call(_, nir.Val.Global(PrintfMethod, _), args),
                _
              ) =>
            args.map(_.ty)
        }
      )
    }
  }

  @Test def keepsLayoutTypesOfIntrinsicVarArgs(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|import scala.scalanative.unsafe._
           |import scala.scalanative.runtime.Intrinsics
           |
           |@extern object FFI {
           |  def printf(format: CString, args: Any*): Unit = extern
           |}
           |
           |object Test{
           |  def main(): Unit = FFI.printf(
           |    c"",
           |    Intrinsics.sizeOf[Long],
           |    Intrinsics.alignmentOf[Long],
           |    Intrinsics.stackalloc[Long]()
           |  )
           |}
           |""".stripMargin
    ) { defns =>
      val PrintfMethod = nir.Global.Top("FFI$").member(nir.Sig.Extern("printf"))
      val insts = mainInsts(defns)
      val show = insts.map(_.show).mkString("\n")

      assertEquals(
        show,
        Seq(nir.Type.Long, nir.Type.Long, nir.Type.Long),
        insts.collect {
          case nir.Inst.Let(_, nir.Op.SizeOf(ty), _)        => ty
          case nir.Inst.Let(_, nir.Op.AlignmentOf(ty), _)   => ty
          case nir.Inst.Let(_, nir.Op.Stackalloc(ty, _), _) => ty
        }
      )
      assertEquals(
        show,
        Seq(
          Seq(nir.Type.Ptr, nir.Type.Size, nir.Type.Size, nir.Type.Ptr)
        ),
        insts.collect {
          case nir.Inst.Let(
                _,
                nir.Op.Call(_, nir.Val.Global(PrintfMethod, _), args),
                _
              ) =>
            args.map(_.ty)
        }
      )
    }
  }
}
