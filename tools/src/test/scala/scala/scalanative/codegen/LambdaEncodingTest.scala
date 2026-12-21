package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit._

import scala.scalanative.build.Mode
import scala.scalanative.buildinfo.ScalaNativeBuildInfo

class LambdaEncodingTest extends CodeGenSpec {

  private def isLambdaClass(name: nir.Global): Boolean =
    name.top.id.contains(nir.LambdaDescriptor.ClassNameInfix)

  private def lambdaClasses(defns: Seq[nir.Defn]): Seq[nir.Defn.Class] =
    defns.flatMap {
      case cls: nir.Defn.Class if isLambdaClass(cls.name) => cls :: Nil
      case _                                              => Nil
    }

  private def lambdaOps(defn: nir.Defn.Define): Seq[nir.Op.Lambda] =
    defn.insts.flatMap {
      case nir.Inst.Let(_, op: nir.Op.Lambda, _) => op :: Nil
      case _                                     => Nil
    }

  private def allocatesLambdaClass(defn: nir.Defn.Define): Boolean =
    defn.insts.exists {
      case nir.Inst.Let(_, nir.Op.Classalloc(name, _), _) => isLambdaClass(name)
      case nir.Inst.Let(_, _: nir.Op.Lambda, _)           => true
      case _                                              => false
    }

  @Test def lambdasOfTheSameShapeShareSynthesizedClass(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |object Test {
          |  @noinline def run(f: Int => Int): Int = f(42)
          |  def main(args: Array[String]): Unit = {
          |    val a = args.length
          |    val b = args.length * 2
          |    println(run(x => x + a))
          |    println(run(x => x * b))
          |    println(run(x => x - a - b))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.debug)
  ) {
    case (_, result) =>
      val entry = findEntry(result.defns).get
      val descriptors = lambdaOps(entry).map(_.desc).distinct
      assertEquals(
        s"Expected 2 lambda shapes in:\n${entry.show}",
        2,
        descriptors.size
      )
      val classNames = lambdaClasses(result.defns).map(_.name).toSet
      descriptors.foreach { desc =>
        assertTrue(
          s"${desc.className.show} not synthesized",
          classNames.contains(desc.className)
        )
      }
      assertFalse(
        "No per-lambda anonymous classes should be emitted",
        result.defns.exists {
          case cls: nir.Defn.Class => cls.name.id.startsWith("Test$$$Lambda$")
          case _                   => false
        }
      )
  }

  @Test def lambdaImplementsNarrowedSamAndItsBridge(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |trait Base[A] { def apply(a: A): String }
          |trait Narrowed extends Base[String] { def apply(s: String): String }
          |object Other extends Narrowed { def apply(s: String) = s }
          |object Test {
          |  @noinline def run(f: Base[String]): String = f("x")
          |  def main(args: Array[String]): Unit = {
          |    val a = args.length
          |    val f: Narrowed = s => s + a
          |    // A second implementation keeps the calls virtual
          |    println(run(f) + run(Other) + f("y") + Other("z"))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.debug)
  ) {
    case (_, result) =>
      val entry = findEntry(result.defns).get
      val Seq(desc) = lambdaOps(entry).map(_.desc).distinct
      def show(sig: nir.Sig) = sig.unmangled.show
      assertEquals(
        "D5applyL16java.lang.StringL16java.lang.StringEO",
        desc.sam.mangle
      )
      assertEquals(
        Seq("D5applyL16java.lang.ObjectL16java.lang.StringEO"),
        desc.bridges.map(_.mangle)
      )
      val methods = result.defns.collect {
        case defn: nir.Defn.Define if defn.name.top == desc.genericClassName =>
          defn.name.asInstanceOf[nir.Global.Member].sig
      }.toSet
      // Calls through `Base` use the bridge, others were inlined
      assertEquals(desc.bridges.map(show).toSet, methods.map(show))
  }

  // Interflow materializes a lambda as `lambda` followed by a bitcast to its
  // exact class. Storing that value in a field of the module under
  // construction must not make the module impure, otherwise loads of
  // modules such as `ArrayOps` can no longer be elided.
  @Test def moduleStoringLambdaInFieldStaysPure(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |class HolderBase { val inc: Int => Int = x => x + 1 }
          |object Holder extends HolderBase { def answer: Int = 42 }
          |object Test {
          |  @noinline def run(): Int = Holder.answer
          |  def main(args: Array[String]): Unit = println(run())
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
  ) {
    case (_, result) =>
      val run = result.defns
        .collectFirst {
          case defn: nir.Defn.Define
              if defn.name.top.id == "Test$" && defn.name.show.contains(
                "run"
              ) =>
            defn
        }
        .getOrElse(fail("Test.run not found").asInstanceOf[Nothing])
      val loadsHolder = run.insts.exists {
        case nir.Inst.Let(_, nir.Op.Module(name), _) => name.id == "Holder$"
        case _                                       => false
      }
      assertFalse(
        s"Holder should be a pure module, its load should be elided:\n${run.show}",
        loadsHolder
      )
  }

  @Test def lambdaPassedToInlinedHigherOrderFunctionIsNotAllocated(): Unit =
    optimize(
      entry = "Test",
      sources = Map(
        "Test.scala" ->
          """
            |object Test {
            |  def twice(f: Int => Int, x: Int): Int = f(f(x))
            |  def main(args: Array[String]): Unit = {
            |    val k = args.length
            |    println(twice(x => x + k, args.length))
            |  }
            |}
            |""".stripMargin
      ),
      setupConfig = _.withMode(Mode.releaseFast)
    ) {
      case (_, result) =>
        val entry = findEntry(result.defns).get
        assertFalse(
          s"Lambda should be scalar replaced:\n${entry.show}",
          allocatesLambdaClass(entry)
        )
    }

  // Scala 2 lambdas capture the enclosing instance, a module included
  private def assumeScala3(): Unit =
    Assume.assumeTrue(ScalaNativeBuildInfo.scalaVersion.startsWith("3"))

  @Test def nonCapturingLambdaUsesStaticInstance(): Unit = {
    assumeScala3()
    lowered(
      entry = "Test",
      sources = Map(
        "Test.scala" ->
          """
            |object Test {
            |  @noinline def run(f: Int => Int): Int = f(42)
            |  def main(args: Array[String]): Unit =
            |    println(run(x => x + 1))
            |}
            |""".stripMargin
      ),
      setupConfig = _.withMode(Mode.releaseFast)
    ) { defns =>
      val instances = defns.collect {
        case nir.Defn.Var(_, name @ nir.Global.Member(_, sig), _, _)
            if sig.isGenerated && sig.mangle.endsWith("$lambdaInstance") &&
              name.top.id == "Test$" =>
          name
      }
      assertEquals(s"Expected single static instance", 1, instances.size)
      val users = defns.collect {
        case defn: nir.Defn.Define if defn.insts.exists {
              case nir.Inst.Let(_, nir.Op.Copy(nir.Val.Global(name, _)), _) =>
                name == instances.head
              case _ => false
            } =>
          defn
      }
      assertTrue("Static instance is not used", users.nonEmpty)
      users.foreach { defn =>
        assertFalse(
          s"Non-capturing lambda should not be allocated:\n${defn.show}",
          defn.insts.exists {
            case nir.Inst.Let(_, op: nir.Op.Call, _) =>
              op.args.exists {
                case nir.Val.Global(name, _) => isLambdaClass(name)
                case _                       => false
              }
            case _ => false
          }
        )
      }
    }
  }

  @Test def capturingLambdaEscapingToNonInlinedMethod(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |object Test {
          |  @noinline def run(f: Int => Int): Int = f(42)
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    println(run(x => x + k))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFull)
  ) {
    case (_, result) =>
      val entry = findEntry(result.defns).get
      val ops = lambdaOps(entry)
      assertEquals(
        s"Lambda should be materialized once:\n${entry.show}",
        1,
        ops.size
      )
      assertEquals(nir.Type.Int, ops.head.desc.captureTypes.last)
  }

  @Test def nonEscapingCapturingLambdaIsStackAllocated(): Unit = lowered(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |object Test {
          |  @noinline def run(f: Int => Int): Int = f(42) + f(1)
          |  @noinline def keep(f: Int => Int): Int => Int = f
          |  var stored: Int => Int = null
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    var i = 0
          |    var acc = 0
          |    while (i < 10) {
          |      val n = i
          |      acc += run(x => x + k + n)
          |      i += 1
          |    }
          |    stored = keep(x => x * k)
          |    println(acc + stored(2))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
      .withOptimizerConfig(_.withStackAllocateLambdas(true))
  ) { defns =>
    val main = defns.collectFirst {
      case defn: nir.Defn.Define
          if defn.name.top.id == "Test$" && defn.name.sig.toString.contains(
            "main"
          ) =>
        defn
    }.get
    val stackSlots = main.insts.count {
      case nir.Inst.Let(_, nir.Op.Stackalloc(nir.Type.StructValue(_), _), _) =>
        true
      case _ => false
    }
    val guarded = main.insts.exists {
      case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(name, _), _), _) =>
        name == Lower.ContinuationInBoundaryName
      case _ => false
    }
    assertEquals(
      s"Expected one stack allocated lambda:\n${main.show}",
      1,
      stackSlots
    )
    // When continuations are linked, frames inside of continuation
    // boundaries fall back to heap allocation
    val usesContinuations = defns.exists(
      _.name.top.id == "scala.scalanative.runtime.Continuations$Impl$"
    )
    assertEquals(
      s"Continuation guard:\n${main.show}",
      usesContinuations,
      guarded
    )
  }

  @Test def escapingLambdaUsesSpecializedClassWithDirectCall(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |object Test {
          |  @noinline def run(f: Int => Int): Int = f(42)
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    println(run(x => x + k))
          |    println(run(x => x * k))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
  ) {
    case (_, result) =>
      val entry = findEntry(result.defns).get
      val ops = lambdaOps(entry)
      assertEquals(2, ops.size)
      ops.foreach { op =>
        val implName = op.impl.name.asInstanceOf[nir.Global.Member]
        val specialized = op.desc.specializedClassName(implName)
        val sam = result.defns.collectFirst {
          case defn: nir.Defn.Define
              if defn.name == specialized.member(op.desc.sam) =>
            defn
        }
        assertTrue(
          s"Missing specialized class ${specialized.show}",
          sam.isDefined
        )
        // Implementation is called directly (or inlined), never through `fn`
        assertFalse(
          s"SAM should not use the `fn` field:\n${sam.get.show}",
          sam.get.insts.exists {
            case nir.Inst.Let(_, nir.Op.Fieldload(_, _, name), _) =>
              name == op.desc.implField
            case nir.Inst.Let(_, nir.Op.Call(_, _: nir.Val.Local, _), _) => true
            case _ => false
          }
        )
      }
  }

  @Test def embeddedLambdaWithLinktimeCondition(): Unit = optimize(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |import scala.scalanative.meta.LinktimeInfo
          |object Test {
          |  @noinline def run(f: Int => Int): Int = f(42)
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    println(run(x => if (LinktimeInfo.isWindows) x - k else x + k))
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
  ) {
    case (_, result) =>
      assertFalse(
        result.defns.exists {
          case defn: nir.Defn.Define =>
            defn.insts.exists(_.isInstanceOf[nir.Inst.LinktimeCf])
          case _ => false
        }
      )
  }

  @Test def lambdaPassedToItsOwnSamEscapes(): Unit = lowered(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |import java.util.function.Consumer
          |object Test {
          |  var stored: AnyRef = null
          |  @noinline def self(f: Consumer[AnyRef]): Unit = f.accept(f)
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    self(x => { stored = x; println(k) })
          |    println(stored)
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
      .withOptimizerConfig(_.withStackAllocateLambdas(true))
  ) { defns =>
    val stackSlots = defns.collect {
      case defn: nir.Defn.Define if defn.name.top.id == "Test$" =>
        defn.insts.count {
          case nir.Inst.Let(
                _,
                nir.Op.Stackalloc(nir.Type.StructValue(_), _),
                _
              ) =>
            true
          case _ => false
        }
    }.sum
    assertEquals("The lambda is stored by its SAM", 0, stackSlots)
  }

  @Test def lambdaPassedToMergedReceiverEscapes(): Unit = lowered(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |import java.util.function.Consumer
          |object Test {
          |  var stored: AnyRef = null
          |  @noinline def use(f: Consumer[AnyRef], g: Consumer[AnyRef], b: Boolean): Unit = {
          |    val r = if (b) f else g
          |    r.accept(f)
          |  }
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    val l = k.toLong
          |    use(x => println(k), x => { stored = x; println(l) }, k > 0)
          |    println(stored)
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
      .withOptimizerConfig(_.withStackAllocateLambdas(true))
  ) { defns =>
    val intSlots = defns.collect {
      case defn: nir.Defn.Define if defn.name.top.id == "Test$" =>
        defn.insts.count {
          case nir.Inst.Let(
                _,
                nir.Op.Stackalloc(nir.Type.StructValue(tys), _),
                _
              ) =>
            tys.contains(nir.Type.Int)
          case _ => false
        }
    }.sum
    assertEquals("The lambda is stored through the other receiver", 0, intSlots)
  }

  @Test def lambdaPassedToReturnedReceiverEscapes(): Unit = lowered(
    entry = "Test",
    sources = Map(
      "Test.scala" ->
        """
          |import java.util.function.Consumer
          |object Test {
          |  var stored: AnyRef = null
          |  @noinline def choose(f: Consumer[AnyRef], g: Consumer[AnyRef], b: Boolean) =
          |    if (b) f else g
          |  @noinline def use(f: Consumer[AnyRef], g: Consumer[AnyRef], b: Boolean): Unit = {
          |    val r = choose(f, g, b)
          |    r.accept(f)
          |  }
          |  def main(args: Array[String]): Unit = {
          |    val k = args.length
          |    val l = k.toLong
          |    use(x => println(k), x => { stored = x; println(l) }, k > 0)
          |    println(stored)
          |  }
          |}
          |""".stripMargin
    ),
    setupConfig = _.withMode(Mode.releaseFast)
      .withOptimizerConfig(_.withStackAllocateLambdas(true))
  ) { defns =>
    val intSlots = defns.collect {
      case defn: nir.Defn.Define if defn.name.top.id == "Test$" =>
        defn.insts.count {
          case nir.Inst.Let(
                _,
                nir.Op.Stackalloc(nir.Type.StructValue(tys), _),
                _
              ) =>
            tys.contains(nir.Type.Int)
          case _ => false
        }
    }.sum
    assertEquals("The lambda is stored through the other receiver", 0, intSlots)
  }
}
