package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.Class

/* The GC finds the referent of every reference object right after the object
 * header, and never marks it through the reference map.
 */
class WeakReferenceLayoutTest extends CodeGenSpec {

  private val sources = Map(
    "Test.scala" ->
      """|class Holder {
         |  var a: AnyRef = null
         |}
         |// Only a subclass is allocated, never WeakReference itself
         |class Ref(value: AnyRef, val extra: AnyRef)
         |    extends java.lang.ref.WeakReference[AnyRef](value)
         |object Test {
         |  def main(args: Array[String]): Unit = {
         |    val h = new Holder
         |    h.a = args
         |    val ref = new Ref(h, args)
         |    val soft = new java.lang.ref.SoftReference[AnyRef](h)
         |    val queue = new java.lang.ref.ReferenceQueue[AnyRef]()
         |    val phantom = new java.lang.ref.PhantomReference[AnyRef](h, queue)
         |    println(ref.get().## + ref.extra.## + h.a.## + soft.get().##)
         |    println(phantom.refersTo(h))
         |  }
         |}
         |""".stripMargin
  )

  private def referenceMap(meta: Metadata, name: String): Seq[Int] = {
    val cls = meta.analysis.infos(nir.Global.Top(name)).asInstanceOf[Class]
    meta.layout(cls).referenceOffsetsValue match {
      case nir.Val.Const(nir.Val.ArrayValue(_, values)) =>
        values.collect { case nir.Val.Int(value) => value }
      case other => fail(s"Unexpected reference map $other"); Nil
    }
  }

  private def referentOffset(meta: Metadata, name: String): Int = {
    val cls = meta.analysis.infos(nir.Global.Top(name)).asInstanceOf[Class]
    val layout = meta.layout(cls)
    val referent = layout.entries.find(_.name == FieldLayout.Referent).get
    layout.layout.tys(layout.index(referent)).offset.toInt
  }

  @Test def referentFollowsTheHeader(): Unit =
    optimize("Test", sources) {
      case (config, optimized) =>
        implicit val platform: PlatformInfo = PlatformInfo(config)
        val proxies =
          GenerateReflectiveProxies(optimized.dynimpls, optimized.defns)
        val meta = new Metadata(optimized, config, proxies)

        val headerSize =
          MemoryLayout.sizeOf(meta.layouts.ObjectHeader.layout)(platform)
        val references = Seq(
          "Ref",
          "java.lang.ref.SoftReference",
          "java.lang.ref.PhantomReference"
        )
        for (name <- references)
          assertEquals(
            s"referent of $name follows the header",
            headerSize,
            referentOffset(meta, name).toLong
          )

        def marked(name: String) = {
          val map = referenceMap(meta, name)
          assertEquals(s"$name has two map sections", 2, map.count(_ == -1))
          map.take(map.indexOf(-1))
        }
        val offset = referentOffset(meta, "Ref")
        val ref = marked("Ref")
        assertFalse("weak referent is not marked", ref.contains(offset))
        assertTrue("other reference fields are marked", ref.nonEmpty)
        for (name <- references.tail)
          assertFalse(
            s"referent of $name is not marked",
            marked(name).contains(offset)
          )
        assertEquals(
          "plain classes keep two sections",
          Seq(-1, -1),
          referenceMap(meta, "Holder").drop(1)
        )
    }

  @Test def arrayBlockingQueueIteratorRegistrationIsWeak(): Unit = {
    val queueSources = Map(
      "Test.scala" ->
        """|object Test {
           |  def main(args: Array[String]): Unit = {
           |    val queue = new java.util.concurrent.ArrayBlockingQueue[AnyRef](1)
           |    queue.add(args)
           |    println(queue.iterator().hasNext())
           |  }
           |}
           |""".stripMargin
    )
    // Observe the library's actual emitted layout without an optimizer being
    // able to remove an otherwise unaccessed strong field.
    optimize("Test", queueSources, _.withOptimize(false)) {
      case (config, linked) =>
        implicit val platform: PlatformInfo = PlatformInfo(config)
        val proxies =
          GenerateReflectiveProxies(linked.dynimpls, linked.defns)
        val meta = new Metadata(linked, config, proxies)

        val queue = "java.util.concurrent.ArrayBlockingQueue"
        val nodeName = queue + "$Itrs$Node"
        val node = linked.infos(nir.Global.Top(nodeName)).asInstanceOf[Class]
        assertTrue(
          "The queue must allocate an iterator tracker",
          node.allocated
        )
        val layout = meta.layout(node)
        val marked = referenceMap(meta, nodeName).takeWhile(_ != -1)
        def marksType(className: String): Boolean =
          layout.entries.exists { field =>
            field.ty match {
              case nir.Type.Ref(name, _, _) =>
                name.id == className &&
                  marked.contains(
                    layout.layout.tys(layout.index(field)).offset.toInt
                  )
              case _ => false
            }
          }

        assertFalse(
          "The inherited iterator referent must be weak",
          marked.contains(referentOffset(meta, nodeName))
        )
        assertTrue("The tracker link must remain strong", marksType(nodeName))
        assertFalse(
          "The iterator tracker must not mark its iterator strongly",
          marksType(queue + "$Itr")
        )
    }
  }
}
