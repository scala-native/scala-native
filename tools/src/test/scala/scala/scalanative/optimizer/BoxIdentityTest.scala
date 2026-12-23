package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** Boxing a Double or a Float allocates: equal boxes are distinct objects. */
class BoxIdentityTest extends OptimizerSpec {

  @Test def equalDoubleBoxesStayDistinct(): Unit = {
    optimize(
      entry = "Test",
      sources = Map(
        "Test.scala" ->
          """|import scala.scalanative.annotation.nooptimize
             |object Test {
             |  @noinline @nooptimize def same(a: AnyRef, b: AnyRef): Boolean = a eq b
             |  def main(args: Array[String]): Unit = {
             |    val d = args.length.toDouble
             |    println(same(d.asInstanceOf[AnyRef], d.asInstanceOf[AnyRef]))
             |  }
             |}
             |""".stripMargin
      ),
      setupConfig = _.withMode(Mode.releaseFull)
    ) {
      case (_, result) =>
        val entry = findEntry(result.defns).get
        // The Boolean passed to println may be boxed here too
        val boxes = entry.insts.collect {
          case nir.Inst.Let(_, op @ nir.Op.Box(nir.Type.Ref(name, _, _), _), _)
              if name.id == "java.lang.Double" =>
            op
        }
        assertEquals(entry.show, 2, boxes.size)
    }
  }
}
