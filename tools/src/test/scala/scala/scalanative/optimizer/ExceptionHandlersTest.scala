package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec

class ExceptionHandlersTest extends OptimizerSpec {

  private def optimized(
      source: String,
      mode: build.Mode = build.Mode.releaseFast
  )(
      fn: Seq[nir.Defn] => Unit
  ): Unit =
    optimize(
      entry = "Test",
      sources = Map("Test.scala" -> source),
      setupConfig = _.withMode(mode)
    ) { case (_, result) => fn(result.defns) }

  private def calls(defn: nir.Defn.Define, name: String): Boolean =
    defn.insts.exists {
      case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(callee, _), _), _) =>
        callee.show.contains(s"D${name.length}$name")
      case _ => false
    }

  private def callsTo(defn: nir.Defn.Define, name: String): Seq[nir.Inst.Let] =
    defn.insts.collect {
      case inst @ nir.Inst.Let(
            _,
            nir.Op.Call(_, nir.Val.Global(callee, _), _),
            _
          ) if callee.show.contains(s"D${name.length}$name") =>
        inst
    }

  private def unwinds(defn: nir.Defn.Define): Seq[nir.Inst.Let] =
    defn.insts.collect {
      case inst @ nir.Inst.Let(_, _, _: nir.Next.Unwind) => inst
    }

  private def allocates(inst: nir.Inst, cls: String): Boolean = inst match {
    case nir.Inst.Let(_, nir.Op.Classalloc(name, _), _) => name.id == cls
    case _                                              => false
  }
  private def allocates(defn: nir.Defn.Define, cls: String): Boolean =
    defn.insts.exists(allocates(_, cls))

  private def stackallocs(defn: nir.Defn.Define): Boolean =
    defn.insts.exists {
      case nir.Inst.Let(_, _: nir.Op.Stackalloc, _) => true
      case _                                        => false
    }

  private def returnedInts(defn: nir.Defn.Define): Set[Int] =
    defn.insts.flatMap {
      case nir.Inst.Ret(nir.Val.Int(value)) => Seq(value)
      case nir.Inst.Jump(nir.Next.Label(_, Seq(nir.Val.Int(value)))) =>
        Seq(value)
      case _ => Nil
    }.toSet

  @Test def methodWithHandlerIsOptimized(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  def twice(x: Int): Int = x + x
       |  @noinline def run(x: Int): Int =
       |    try twice(opaque(x))
       |    catch { case _: IllegalStateException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertFalse("twice is inlined\n" + run.show, calls(run, "twice"))
    assertTrue("opaque may throw\n" + run.show, calls(run, "opaque"))
    assertEquals(
      "only the call unwinds to the handler\n" + run.show,
      1,
      unwinds(run).size
    )
  }

  @Test def handlerIsDroppedWhenNothingThrows(): Unit = optimized(
    """|object Test {
       |  @noinline def run(x: Int): Int =
       |    try x + 1
       |    catch { case _: Throwable => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertTrue(run.show, unwinds(run).isEmpty)
    assertFalse(run.show, returnedInts(run).contains(-1))
  }

  @Test def calleeWithHandlerIsInlined(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  @inline def guarded(x: Int): Int =
       |    try opaque(x)
       |    catch { case _: IllegalStateException => -1 }
       |  @noinline def run(x: Int): Int = guarded(x) + guarded(x + 1)
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse("guarded is inlined\n" + run.show, calls(run, "guarded"))
    assertEquals(run.show, 2, unwinds(run).size)
  }

  /* The exception thrown by an inlined callee is passed to the handler of
   * the call with a jump. What is still thrown is an exception of another
   * class, which the handler throws again.
   */
  @Test def thrownExceptionIsPassedToItsHandler(): Unit = optimized(
    """|object Test {
       |  final class Failure(val code: Int)
       |      extends Throwable(null, null, false, false)
       |  def check(x: Int): Int = {
       |    if (x < 0) throw new Failure(x)
       |    x
       |  }
       |  @noinline def run(x: Int): Int =
       |    try check(x)
       |    catch { case failure: Failure => failure.code + 1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse("check is inlined\n" + run.show, calls(run, "check"))
    assertFalse(
      "the exception reaches the handler without being thrown\n" + run.show,
      run.insts.exists {
        case nir.Inst.Throw(value, _) =>
          value.ty != nir.Rt.Throwable
        case _ => false
      }
    )
  }

  /* The handler sees the object as it was when the callee threw: after the
   * first update of the field, before the second one.
   */
  @Test def handlerSeesTheStateAtTheThrowingInstruction(): Unit = optimized(
    """|object Test {
       |  final class Box(var value: Int)
       |  @noinline def mayThrow(x: Int): Unit =
       |    if (x < 0) throw new IllegalStateException
       |  def update(box: Box, x: Int): Unit = {
       |    box.value += 5
       |    mayThrow(x)
       |    box.value += 7
       |  }
       |  @noinline def run(x: Int): Int = {
       |    val box = new Box(1)
       |    try { update(box, x); box.value += 1000 }
       |    catch { case _: IllegalStateException => box.value += 100 }
       |    box.value
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse(
      "the box is not allocated\n" + run.show,
      allocates(run, "Test$Box")
    )
    assertEquals(run.show, Set(1013, 106), returnedInts(run))
  }

  /* An object that only the handler lets escape is allocated on the
   * exceptional path. The handler does not return, otherwise the object would
   * be allocated on both paths when they merge.
   */
  @Test def allocationNeededByHandlerIsDelayedToIt(): Unit = optimized(
    """|object Test {
       |  final class Box(var value: Int)
       |  @noinline def mayThrow(x: Int): Int = {
       |    if (x < 0) throw new IllegalStateException
       |    x
       |  }
       |  @noinline def escape(box: Box): Int = box.value
       |  @noinline def run(x: Int): Int = {
       |    val box = new Box(x)
       |    try mayThrow(x)
       |    catch {
       |      case _: IllegalStateException =>
       |        escape(box)
       |        throw new Error
       |    }
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val cfg = nir.ControlFlow.Graph(run.insts)
    val allocating =
      cfg.all.filter(_.insts.exists(allocates(_, "Test$Box")))
    assertEquals(run.show, 1, allocating.size)
    assertFalse(
      "the entry block does not allocate\n" + run.show,
      allocating.contains(cfg.entry)
    )
    assertFalse(
      "the block of the call does not allocate\n" + run.show,
      allocating.head.insts.exists {
        case nir.Inst.Let(_, _: nir.Op.Call, _: nir.Next.Unwind) => true
        case _                                                   => false
      }
    )
  }

  /* The handler needs an object that refers to itself. It is allocated once
   * on the way to the handler, although its fields are written while it is
   * being materialized.
   */
  @Test def cyclicObjectNeededByHandlerIsAllocatedOnce(): Unit = optimized(
    """|object Test {
       |  final class Node(val value: Int) { var self: Node = null }
       |  @noinline def mayThrow(x: Int): Int = {
       |    if (x < 0) throw new IllegalStateException
       |    x
       |  }
       |  @noinline def escape(node: Node): Int = node.value
       |  @noinline def run(x: Int): Int = {
       |    val node = new Node(x)
       |    node.self = node
       |    try mayThrow(x) + mayThrow(x + 1)
       |    catch { case _: IllegalStateException => escape(node) }
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val cfg = nir.ControlFlow.Graph(run.insts)
    assertEquals(run.show, 2, unwinds(run).size)
    assertEquals(
      "a block allocates the object at most once\n" + run.show,
      1,
      cfg.all.map(_.insts.count(allocates(_, "Test$Node"))).max
    )
  }

  /* A stack allocation outside of the entry block makes a frame dynamically
   * sized, and such a frame cannot be relocated when a virtual thread is
   * suspended in it. Methods with handlers were not inlined into, so they keep
   * the frames they had. The slot of `onStack` is used in two blocks.
   */
  @Test def stackAllocationIsNotInlinedIntoMethodWithHandlers(): Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  @noinline def opaque(x: Int): Int = x
         |  @inline def onStack(x: Int): Int = {
         |    val ptr = stackalloc[Int]()
         |    if (x > 0) !ptr = opaque(x)
         |    !ptr
         |  }
         |  @noinline def guarded(x: Int): Int =
         |    try onStack(x)
         |    catch { case _: IllegalStateException => -1 }
         |  @noinline def plain(x: Int): Int = onStack(x)
         |  def main(args: Array[String]): Unit =
         |    println(guarded(args.length) + plain(args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val guarded = optimizedMethod(defns, "Test$", "guarded")
      val plain = optimizedMethod(defns, "Test$", "plain")
      assertTrue(guarded.show, calls(guarded, "onStack"))
      assertFalse(guarded.show, stackallocs(guarded))
      assertFalse(plain.show, calls(plain, "onStack"))
      assertTrue(plain.show, stackallocs(plain))
    }

  @Test def stackAllocationIsNotInlinedAfterCalleeWithHandlers(): Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  @noinline def opaque(x: Int): Int = x
         |  @inline def onStack(x: Int): Int = {
         |    val ptr = stackalloc[Int]()
         |    if (x > 0) !ptr = opaque(x)
         |    !ptr
         |  }
         |  @inline def guarded(x: Int): Int =
         |    try opaque(x)
         |    catch { case _: IllegalStateException => -1 }
         |  @noinline def run(x: Int): Int = guarded(x) + onStack(x)
         |  def main(args: Array[String]): Unit = println(run(args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertFalse(run.show, calls(run, "guarded"))
      assertTrue(run.show, calls(run, "onStack"))
      assertFalse(run.show, stackallocs(run))
    }

  /* A slot used only in the block that allocates it is allocated in the entry
   * block of the method with handlers instead.
   */
  @Test def transientStackAllocationIsInlinedIntoMethodWithHandlers(): Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  @noinline def opaque(x: Int): Int = x
         |  @inline def onStack(x: Int): Int = {
         |    val ptr = stackalloc[Int]()
         |    !ptr = opaque(x)
         |    !ptr
         |  }
         |  @noinline def guarded(x: Int): Int =
         |    try if (x > 0) onStack(x) else -2
         |    catch { case _: IllegalStateException => -1 }
         |  def main(args: Array[String]): Unit = println(guarded(args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val guarded = optimizedMethod(defns, "Test$", "guarded")
      assertFalse(guarded.show, calls(guarded, "onStack"))
      assertTrue(guarded.show, stackallocs(guarded))
      val entry = guarded.insts.tail.takeWhile(!_.isInstanceOf[nir.Inst.Label])
      assertTrue(
        "the slot is allocated in the entry block\n" + guarded.show,
        entry.exists {
          case nir.Inst.Let(_, _: nir.Op.Stackalloc, _) => true
          case _                                        => false
        }
      )
    }

  /* An integer computed from the address of the slot is kept by an object,
   * so the slot does not serve every execution of the allocation.
   */
  @Test def stackAllocationWhoseAddressIsKeptIsNotInlinedIntoMethodWithHandlers()
      : Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  final class Holder(var address: Long)
         |  @noinline def opaque(x: Int): Int = x
         |  @inline def onStack(holder: Holder, x: Int): Int = {
         |    val ptr = stackalloc[Int]()
         |    !ptr = opaque(x)
         |    holder.address = ptr.toLong + 1
         |    !ptr
         |  }
         |  @noinline def guarded(holder: Holder, x: Int): Int =
         |    try onStack(holder, x)
         |    catch { case _: IllegalStateException => -1 }
         |  def main(args: Array[String]): Unit =
         |    println(guarded(new Holder(0), args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val guarded = optimizedMethod(defns, "Test$", "guarded")
      assertTrue(guarded.show, calls(guarded, "onStack"))
      assertFalse(guarded.show, stackallocs(guarded))
    }

  /* A call given the address of the slot may store it there, encoded, for
   * the callee to read it back and keep it.
   */
  @Test def stackAllocationReadAfterCallIsNotInlinedIntoMethodWithHandlers()
      : Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  final class Holder(var address: Long)
         |  @noinline def fill(ptr: Ptr[Long]): Unit = !ptr = ptr.toLong
         |  @inline def onStack(holder: Holder, x: Int): Int = {
         |    val ptr = stackalloc[Long]()
         |    fill(ptr)
         |    holder.address = !ptr
         |    x
         |  }
         |  @noinline def guarded(holder: Holder, x: Int): Int =
         |    try onStack(holder, x)
         |    catch { case _: IllegalStateException => -1 }
         |  def main(args: Array[String]): Unit =
         |    println(guarded(new Holder(0), args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val guarded = optimizedMethod(defns, "Test$", "guarded")
      assertTrue(guarded.show, calls(guarded, "onStack"))
      assertFalse(guarded.show, stackallocs(guarded))
    }

  @Test def calleeWithHandlersIsNotInlinedAfterStackAllocation(): Unit =
    optimized(
      """|import scala.scalanative.unsafe._
         |object Test {
         |  @noinline def opaque(x: Int): Int = x
         |  @inline def onStack(x: Int): Int = {
         |    val ptr = stackalloc[Int]()
         |    if (x > 0) !ptr = opaque(x)
         |    !ptr
         |  }
         |  @inline def guarded(x: Int): Int =
         |    try opaque(x)
         |    catch { case _: IllegalStateException => -1 }
         |  @noinline def run(x: Int): Int = onStack(x) + guarded(x)
         |  def main(args: Array[String]): Unit = println(run(args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertFalse(run.show, calls(run, "onStack"))
      assertTrue(run.show, calls(run, "guarded"))
      assertTrue(run.show, unwinds(run).isEmpty)
    }

  /* The address of a field of a null object throws before the side effects
   * that follow it, and outside of a handler it was not written under.
   */
  @Test def fieldAddressTakenOutsideOfTryStaysInPlace(): Unit = optimized(
    """|import scala.scalanative.runtime.Intrinsics
       |import scala.scalanative.runtime.RawPtr
       |object Test {
       |  final class Box(var value: Int)
       |  @noinline def box(x: Int): Box = if (x > 0) new Box(x) else null
       |  @noinline def sideEffect(): Unit = ()
       |  @noinline def consume(ptr: RawPtr): Int = 0
       |  @noinline def run(x: Int): Int = {
       |    val ptr = Intrinsics.classFieldRawPtr(box(x), "value")
       |    sideEffect()
       |    try consume(ptr)
       |    catch { case _: NullPointerException => -1 }
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val field = run.insts.indexWhere {
      case nir.Inst.Let(_, _: nir.Op.Field, nir.Next.None) => true
      case _                                               => false
    }
    val sideEffect = run.insts.indexOf(callsTo(run, "sideEffect").head)
    assertTrue("the lookup does not unwind\n" + run.show, field >= 0)
    assertTrue(
      "the lookup is before the side effect\n" + run.show,
      field < sideEffect
    )
  }

  /* The address of a field of a null object throws where it is taken, and
   * not where it is used.
   */
  @Test def fieldAddressOfNullableObjectUnwindsToItsHandler(): Unit =
    optimized(
      """|import scala.scalanative.runtime.Intrinsics
         |import scala.scalanative.runtime.RawPtr
         |object Test {
         |  final class Box(var value: Int)
         |  @noinline def box(x: Int): Box = if (x > 0) new Box(x) else null
         |  @noinline def run(x: Int): RawPtr = {
         |    val obj = box(x)
         |    try Intrinsics.classFieldRawPtr(obj, "value")
         |    catch { case _: NullPointerException => null }
         |  }
         |  def main(args: Array[String]): Unit = println(run(args.length))
         |}
         |""".stripMargin
    ) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertTrue(
        run.show,
        run.insts.exists {
          case nir.Inst.Let(_, _: nir.Op.Field, _: nir.Next.Unwind) => true
          case _                                                    => false
        }
      )
    }

  /* A virtual call that is not inlined looks its method up under the handler
   * of the call, where a null receiver throws.
   */
  @Test def methodLookupUnwindsToTheHandlerOfItsCall(): Unit = optimized(
    """|object Test {
       |  abstract class Shape { def area(x: Int): Int }
       |  final class Square extends Shape { def area(x: Int): Int = x }
       |  final class Circle extends Shape { def area(x: Int): Int = x + 1 }
       |  final class Line extends Shape { def area(x: Int): Int = 0 }
       |  @noinline def shape(x: Int): Shape =
       |    if (x > 2) new Square
       |    else if (x > 1) new Circle
       |    else if (x > 0) new Line
       |    else null
       |  @noinline def run(x: Int): Int = {
       |    val obj = shape(x)
       |    try obj.area(x)
       |    catch { case _: NullPointerException => -1 }
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val lookups = run.insts.collect {
      case inst @ nir.Inst.Let(_, _: nir.Op.Method, _) => inst
    }
    assertTrue(run.show, lookups.nonEmpty)
    assertTrue(
      run.show,
      lookups.forall(_.unwind.isInstanceOf[nir.Next.Unwind])
    )
  }

  /* The call of a callee that always throws is left only by its exceptions.
   * The handler sees the state at the throw, and not the one before the call.
   */
  @Test def calleeThatAlwaysThrowsIsLeftOnlyByItsThrow(): Unit = optimized(
    """|object Test {
       |  final class Box(var value: Int)
       |  final class Failure extends Throwable(null, null, false, false)
       |  @noinline def failure(): Failure = new Failure
       |  def fail(box: Box, failure: Failure): Nothing = {
       |    box.value = 7
       |    throw failure
       |  }
       |  @noinline def run(x: Int): Int = {
       |    val box = new Box(x)
       |    val thrown = failure()
       |    try fail(box, thrown)
       |    catch { case _: Failure => () }
       |    box.value
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse("fail is inlined\n" + run.show, calls(run, "fail"))
    assertFalse(
      "the box is not allocated\n" + run.show,
      allocates(run, "Test$Box")
    )
    assertEquals(run.show, Set(7), returnedInts(run))
  }

  /* An access to a field of an object that is not null does not throw. */
  @Test def fieldOfNonNullObjectDoesNotUnwind(): Unit = optimized(
    """|object Test {
       |  final class Box(var value: Int)
       |  @noinline def escape(box: Box): Unit = ()
       |  @noinline def run(x: Int): Int = {
       |    val box = new Box(x)
       |    escape(box)
       |    try { box.value += 1; box.value }
       |    catch { case _: Throwable => -1 }
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertTrue(run.show, unwinds(run).isEmpty)
    assertFalse(run.show, returnedInts(run).contains(-1))
  }

  @Test def calleeThatDoesNotReturnKeepsItsUnwindEdge(): Unit = optimized(
    """|object Test {
       |  @noinline def fail(x: Int): Nothing = throw new IllegalStateException
       |  @noinline def run(x: Int): Int =
       |    try fail(x)
       |    catch { case _: IllegalStateException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertTrue(
      run.show,
      callsTo(run, "fail").forall(_.unwind.isInstanceOf[nir.Next.Unwind])
    )
    assertEquals(run.show, Set(-1), returnedInts(run))
  }

  @Test def throwingNullUnwindsToTheHandler(): Unit = optimized(
    """|object Test {
       |  def nothing: Throwable = null
       |  @noinline def run(x: Int): Int =
       |    try throw nothing
       |    catch { case _: NullPointerException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertTrue(
      "the exception is thrown\n" + run.show,
      run.insts.exists {
        case nir.Inst.Throw(_, _: nir.Next.Unwind) => true
        case _                                     => false
      }
    )
    assertTrue(run.show, returnedInts(run).contains(-1))
  }

  @Test def nestedHandlersAreEvaluated(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  def twice(x: Int): Int = x + x
       |  @noinline def run(x: Int): Int =
       |    try {
       |      try twice(opaque(x))
       |      catch { case _: IllegalStateException => -1 }
       |    } catch { case _: IllegalArgumentException => -2 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertFalse("twice is inlined\n" + run.show, calls(run, "twice"))
    assertEquals(run.show, 1, unwinds(run).size)
    assertEquals(run.show, Set(-1, -2), returnedInts(run))
  }

  @Test def handlerInLoopIsEvaluated(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  def twice(x: Int): Int = x + x
       |  @noinline def run(n: Int): Int = {
       |    var i = 0
       |    var sum = 0
       |    while (i < n) {
       |      try sum += twice(opaque(i))
       |      catch { case _: IllegalStateException => sum -= 1 }
       |      i += 1
       |    }
       |    sum
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
    assertFalse("twice is inlined\n" + run.show, calls(run, "twice"))
    assertEquals(run.show, 1, unwinds(run).size)
  }

  /* The state seen by the handler is put together from the frames of all
   * the methods inlined at the throwing call.
   */
  @Test def handlerSeesTheStateOfEveryInlinedFrame(): Unit = optimized(
    """|object Test {
       |  final class Box(var value: Int)
       |  @noinline def mayThrow(x: Int): Unit =
       |    if (x < 0) throw new IllegalStateException
       |  @inline def inner(box: Box, x: Int): Unit = {
       |    box.value += 1
       |    mayThrow(x)
       |    box.value += 2
       |  }
       |  @inline def middle(box: Box, x: Int): Unit = {
       |    box.value += 10
       |    inner(box, x)
       |    box.value += 20
       |  }
       |  @inline def outer(box: Box, x: Int): Unit = {
       |    box.value += 100
       |    middle(box, x)
       |    box.value += 200
       |  }
       |  @noinline def run(x: Int): Int = {
       |    val box = new Box(0)
       |    try { outer(box, x); box.value += 1000 }
       |    catch { case _: IllegalStateException => box.value += 5000 }
       |    box.value
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse(
      "the box is not allocated\n" + run.show,
      allocates(run, "Test$Box")
    )
    assertEquals(run.show, Set(1333, 5111), returnedInts(run))
  }

  /* Each target of a virtual call is inlined in a branch of its own, and
   * what it calls unwinds to the handler of the virtual call.
   */
  @Test def targetsOfVirtualCallUnwindToItsHandler(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  abstract class Shape { def area(x: Int): Int }
       |  final class Square extends Shape { def area(x: Int): Int = opaque(x) }
       |  final class Circle extends Shape {
       |    def area(x: Int): Int = opaque(x + 1)
       |  }
       |  @noinline def shape(x: Int): Shape =
       |    if (x > 0) new Square else new Circle
       |  @noinline def run(x: Int): Int =
       |    try shape(x).area(x)
       |    catch { case _: IllegalStateException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val opaque = callsTo(run, "opaque")
    assertEquals("both targets are inlined\n" + run.show, 2, opaque.size)
    assertTrue(
      run.show,
      opaque.forall(_.unwind.isInstanceOf[nir.Next.Unwind])
    )
  }

  @Test def debugModeLeavesHandlersAlone(): Unit = optimized(
    """|object Test {
       |  def twice(x: Int): Int = x + x
       |  @noinline def run(x: Int): Int =
       |    try twice(x)
       |    catch { case _: IllegalStateException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin,
    mode = build.Mode.debug
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertNotEquals(run.show, nir.Attr.DidOpt, run.attrs.opt)
  }

  // 200 calls: more than `maxCalleeSize` instructions
  private def alwaysInlineCallee(withHandler: Boolean): String = {
    val body =
      (1 to 200).map(i => s"    acc += opaque(acc + $i)").mkString("\n")
    val (open, close) =
      if (withHandler)
        ("try {", "} catch { case _: IllegalStateException => -1 }")
      else ("{", "}")
    s"""|import scala.scalanative.annotation.alwaysinline
        |object Test {
        |  @noinline def opaque(x: Int): Int = x
        |  @alwaysinline def big(x: Int): Int = $open
        |    var acc = x
        |$body
        |    acc
        |  $close
        |  @noinline def run(x: Int): Int = big(x) + 1
        |  def main(args: Array[String]): Unit = println(run(args.length))
        |}
        |""".stripMargin
  }

  // Like a Scala 3 lazy val getter: always-inline, with the initializer in a handler
  @Test def largeAlwaysInlineCalleeWithHandlerIsNotInlined(): Unit = optimized(
    alwaysInlineCallee(withHandler = true),
    mode = build.Mode.releaseFull
  ) { defns =>
    val big = optimizedMethod(defns, "Test$", "big")
    assertTrue(
      s"big has ${big.insts.size} instructions",
      big.insts.size > build.OptimizerConfig.empty.maxCalleeSize
    )
    val run = optimizedMethod(defns, "Test$", "run")
    assertTrue("big is not inlined\n" + run.show, calls(run, "big"))
  }

  @Test def largeAlwaysInlineCalleeWithoutHandlerIsInlined(): Unit = optimized(
    alwaysInlineCallee(withHandler = false),
    mode = build.Mode.releaseFull
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse("big is inlined\n" + run.show, calls(run, "big"))
  }

  @Test def smallAlwaysInlineCalleeWithHandlerIsInlined(): Unit = optimized(
    """|import scala.scalanative.annotation.alwaysinline
       |object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  @alwaysinline def guarded(x: Int): Int =
       |    try opaque(x)
       |    catch { case _: IllegalStateException => -1 }
       |  @noinline def run(x: Int): Int = guarded(x) + 1
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin,
    mode = build.Mode.releaseFull
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse("guarded is inlined\n" + run.show, calls(run, "guarded"))
  }

  private def assumeSafeZones(): Unit = {
    val Version = """3\.(\d+)\..*""".r
    val supported = buildinfo.ScalaNativeBuildInfo.scalaVersion match {
      case Version(minor) => minor.toInt >= 9
      case _              => false
    }
    Assume.assumeTrue("safe zones need Scala 3.9", supported)
  }

  private val zoneAllocation =
    """|import scala.language.experimental.captureChecking
       |import scala.scalanative.memory.SafeZone
       |import scala.scalanative.runtime.SafeZoneAllocator.allocate
       |
       |class A(val x: Int)
       |object Test {
       |  @noinline def run(x: Int): Int =
       |    SafeZone { sz ?=>
       |      try allocate(sz, new A(x)).hashCode()
       |      catch { case _: IllegalStateException => -1 }
       |    }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin

  /* An allocation in a zone throws when the zone is closed, which a handler
   * next to it has to see.
   */
  @Test def zoneAllocationUnwindsToItsHandler(): Unit = {
    assumeSafeZones()
    optimized(zoneAllocation, mode = build.Mode.releaseFull) { defns =>
      val allocations = defns.flatMap {
        case defn: nir.Defn.Define if defn.name.show.contains("Test") =>
          defn.insts.collect {
            case inst @ nir.Inst.Let(_, nir.Op.Classalloc(_, Some(_)), _) =>
              inst
          }
        case _ => Nil
      }
      assertEquals(allocations.map(_.show).toString, 1, allocations.size)
      assertTrue(
        allocations.map(_.show).toString,
        allocations.forall(_.unwind.isInstanceOf[nir.Next.Unwind])
      )
    }
  }

  /* An allocation written before a try region and first needed inside it
   * does not unwind to the handler of the region, which the program would not
   * enter.
   */
  @Test def zoneAllocationBeforeTryDoesNotUnwindToItsHandler(): Unit = {
    assumeSafeZones()
    optimized(
      """|import scala.language.experimental.captureChecking
         |import scala.scalanative.memory.SafeZone
         |import scala.scalanative.runtime.SafeZoneAllocator.allocate
         |
         |class A(val x: Int)
         |object Test {
         |  @noinline def sink(a: AnyRef^): Int = a.hashCode()
         |  @noinline def run(sz: SafeZone^, x: Int): Int = {
         |    val a = allocate(sz, new A(x))
         |    try sink(a)
         |    catch { case _: IllegalStateException => -1 }
         |  }
         |  def main(args: Array[String]): Unit =
         |    println(SafeZone { sz ?=> run(sz, args.length) })
         |}
         |""".stripMargin
    ) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      val allocations = run.insts.collect {
        case inst @ nir.Inst.Let(_, nir.Op.Classalloc(_, Some(_)), _) => inst
      }
      assertEquals(run.show, 1, allocations.size)
      assertTrue(run.show, allocations.forall(_.unwind == nir.Next.None))
    }
  }

  /* Inlining the method that opens a zone tells the class of the zone, and
   * may leave the allocation the only user of the method that allocates.
   */
  @Test def zoneAllocationKeepsItsAllocator(): Unit = {
    assumeSafeZones()
    optimized(zoneAllocation, mode = build.Mode.releaseFull) { defns =>
      val allocators = defns.collect {
        case defn @ nir.Defn.Define(_, nir.Global.Member(_, sig), _, _, _)
            if sig == codegen.Lower.safeZoneAllocImpl.sig =>
          defn
      }
      assertTrue(
        "the method allocating in a zone is not linked",
        allocators.nonEmpty
      )
    }
  }

  private val detachedAlias =
    """|final class Node(var next: Node, var value: Int)
       |object Test {
       |  @noinline def mayThrow(x: Int): Unit =
       |    if (x > 0) throw new IllegalStateException
       |  @inline def update(a: Node, x: Int): Unit = {
       |    val b = a.next
       |    a.next = null
       |    b.next = new Node(null, x)
       |    THROW
       |  }
       |  @noinline def run(x: Int): Int = {
       |    val b = new Node(null, 1)
       |    val a = new Node(b, 2)
       |    BODY
       |  }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin

  /* The callee reaches an object of the caller, detaches it from the argument
   * and attaches a new object to it. The caller still refers to the object,
   * and has to find the new one.
   */
  @Test def calleeAttachesObjectToDetachedAliasOfCaller(): Unit = optimized(
    detachedAlias
      .replace("THROW", "()")
      .replace("BODY", "update(a, x); b.next.value")
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertFalse(run.show, allocates(run, "Node"))
  }

  @Test def handlerSeesObjectAttachedToDetachedAliasOfCaller(): Unit =
    optimized(
      detachedAlias
        .replace("THROW", "mayThrow(x)")
        .replace(
          "BODY",
          "try { update(a, x); 0 } " +
            "catch { case _: IllegalStateException => b.next.value }"
        )
    ) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertFalse(run.show, allocates(run, "Node"))
    }
}
