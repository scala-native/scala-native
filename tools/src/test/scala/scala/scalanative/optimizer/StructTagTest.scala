package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.build.Mode

/** Field access on a `Ptr[CStructN]` materializes a `Tag.CStructN`, which must
 *  not survive optimization, whatever the number of fields
 */
class StructTagTest extends OptimizerSpec {

  private def assertTagFolded(mode: Mode): Unit =
    optimize(
      entry = "Test",
      sources = Map(
        "Test.scala" ->
          """|import scala.scalanative.unsafe._
             |object Test {
             |  type S = CStruct14[CInt, CLongLong, CInt, CLongLong, CInt, CLongLong, CInt,
             |    CLongLong, CInt, CLongLong, CInt, CLongLong, CInt, CLongLong]
             |  def main(args: Array[String]): Unit = {
             |    val p = stackalloc[S]()
             |    p._1 = args.length
             |    p._14 = 42L
             |    println(p._1 + p._14)
             |  }
             |}
             |""".stripMargin
      ),
      setupConfig = _.withMode(mode)
    ) {
      case (_, result) =>
        val entry = findEntry(result.defns).get
        def isTag(name: nir.Global) = name.top.id.startsWith(
          "scala.scalanative.unsafe.Tag$CStruct14"
        )
        assertFalse(
          entry.show,
          entry.insts.exists {
            case nir.Inst.Let(_, nir.Op.Classalloc(cls, _), _) => isTag(cls)
            case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(m, _), _), _) =>
              isTag(m)
            case _ => false
          }
        )
    }

  @Test def releaseFast(): Unit = assertTagFolded(Mode.releaseFast)
  @Test def releaseFull(): Unit = assertTagFolded(Mode.releaseFull)
}
