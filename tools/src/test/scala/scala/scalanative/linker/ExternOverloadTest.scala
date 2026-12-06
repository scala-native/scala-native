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
        val declared: Map[nir.Global, nir.Type.Function] =
          result.defns.collect {
            case defn: nir.Defn.Declare if defn.attrs.isExtern =>
              (defn.name: nir.Global) -> defn.ty
          }.toMap
        val externCalls = result.defns.flatMap {
          case defn: nir.Defn.Define =>
            defn.insts.collect {
              case nir.Inst.Let(
                    _,
                    nir.Op.Call(ty, nir.Val.Global(name, _), _),
                    _
                  )
                  if declared
                    .get(name)
                    .exists(!_.args.contains(nir.Type.Vararg)) =>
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
}
