package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

class UnboxNullTest extends OptimizerSpec {
  @Test def unboxNullAfterInlining(): Unit =
    optimize(
      entry = "Test",
      sources = Map(
        "Test.scala" ->
          """|import scala.scalanative.annotation.alwaysinline
             |import scala.scalanative.unsafe._
             |
             |@extern object Native {
             |  def consume(p: Ptr[Byte], n: CSize, i: CInt, d: CDouble): Unit = extern
             |}
             |
             |object Test {
             |  @alwaysinline def pass(p: Ptr[Byte], n: CSize, x: Any): Unit =
             |    Native.consume(p, n, x.asInstanceOf[Int], x.asInstanceOf[Double])
             |
             |  def main(args: Array[String]): Unit = pass(null, null, null)
             |}
             |""".stripMargin
      ),
      setupConfig = _.withMode(Mode.releaseFast)
    ) {
      case (_, result) =>
        val entry = findEntry(result.defns).get
        val Consume = nir.Val.Global(
          nir.Global.Top("Native$").member(nir.Sig.Extern("consume")),
          nir.Type.Ptr
        )
        val calls = entry.insts.collect {
          case nir.Inst.Let(_, nir.Op.Call(_, Consume, args), _) => args
        }
        val zeros =
          Seq(nir.Val.Null, nir.Val.Size(0), nir.Val.Int(0), nir.Val.Double(0d))
        assertEquals(entry.show, Seq(zeros), calls)
    }
}
