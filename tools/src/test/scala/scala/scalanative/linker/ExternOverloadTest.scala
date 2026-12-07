package scala.scalanative
package linker

import org.junit.Assert._
import org.junit.Test

/** An overload of an extern method implemented in Scala is called as a Scala
 *  method also from other compilation units, where its body is not seen.
 */
class ExternOverloadTest extends LinkerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|import scala.scalanative.unsafe._
         |import scala.scalanative.libc.stdlib.malloc
         |
         |object Test {
         |  @noinline def ofInt(): Ptr[Byte] = malloc(64)
         |  @noinline def ofLong(): Ptr[Byte] = malloc(64L)
         |  def main(args: Array[String]): Unit = {
         |    println(ofInt())
         |    println(ofLong())
         |  }
         |}
         |""".stripMargin
  )

  @Test def callsDeclaredSignature(): Unit =
    link("Test", sources) {
      case (_, result) =>
        // Varargs are called with the types of their arguments
        val declared = result.defns.collect {
          case defn: nir.Defn.Declare
              if defn.attrs.isExtern &&
                !defn.ty.args.contains(nir.Type.Vararg) =>
            (defn.name: nir.Global) -> defn.ty
        }.toMap
        val externCalls = result.defns.flatMap {
          case defn: nir.Defn.Define =>
            defn.insts.collect {
              case nir.Inst.Let(
                    _,
                    nir.Op.Call(ty, nir.Val.Global(name, _), _),
                    _
                  ) if declared.contains(name) =>
                (defn.name, name, ty)
            }
          case _ => Nil
        }

        assertTrue(
          "malloc is not called",
          externCalls.exists(_._2.show.contains("malloc"))
        )
        externCalls.foreach {
          case (caller, name, ty) =>
            assertEquals(
              s"call of ${name.show} in ${caller.show}",
              declared(name),
              ty
            )
        }
    }

  // With the signature of its target it is another name of the extern
  @Test def aliasStaysExtern(): Unit = {
    val sources = Map(
      "Test.scala" ->
        """|import scala.scalanative.unsafe._
           |
           |@extern object Lib {
           |  def puts(s: CString): CInt = extern
           |  @name("puts") def print(s: CString): CInt = puts(s)
           |  def printf(format: CString, args: Any*): CInt = extern
           |  def free(ptr: Ptr[Byte]): Unit = extern
           |}
           |@extern object Alias {
           |  def printf(format: CString, args: Any*): CInt =
           |    Lib.printf(format, args: _*)
           |}
           |// Other Scala types, the same erased signature
           |@extern object Typed {
           |  def printf(format: CString, args: CInt*): CInt =
           |    Lib.printf(format, args: _*)
           |  def free(ptr: Ptr[CInt]): Unit =
           |    Lib.free(ptr.asInstanceOf[Ptr[Byte]])
           |}
           |object Test {
           |  def main(args: Array[String]): Unit = {
           |    Lib.print(null)
           |    Alias.printf(null)
           |    Typed.printf(null)
           |    Typed.free(null)
           |  }
           |}
           |""".stripMargin
    )
    val externObjects = Set("Lib$", "Alias$", "Typed$")
    link("Test", sources) {
      case (_, result) =>
        val scalaMethods = result.defns.collect {
          case defn: nir.Defn.Define
              if externObjects(defn.name.top.id) && !defn.name.sig.isExtern =>
            defn.name.show
        }
        assertEquals(Nil, scalaMethods)
    }
  }
}
