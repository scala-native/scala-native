package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec

/** A callee that throws an exception it does not allocate, inlined into the try
 *  of its caller, as cats-effect does with a preallocated signal.
 */
class ThrowToHandlerTest extends OptimizerSpec {

  private def optimized(
      source: String,
      mode: build.Mode = build.Mode.releaseFull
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

  /** The instructions of each block, its label first, by the id of its label.
   */
  private def blocks(defn: nir.Defn.Define): Map[nir.Local, Seq[nir.Inst]] = {
    val starts =
      defn.insts.indices.filter(defn.insts(_).isInstanceOf[nir.Inst.Label])
    starts
      .zip(starts.tail :+ defn.insts.size)
      .map {
        case (from, until) =>
          val insts = defn.insts.slice(from, until)
          insts.head.asInstanceOf[nir.Inst.Label].id -> insts
      }
      .toMap
  }

  /** The block a branch ends up in and what it is given, through the blocks
   *  that only jump on with what they were given.
   */
  @scala.annotation.tailrec
  private def destination(
      blocks: Map[nir.Local, Seq[nir.Inst]],
      next: nir.Next.Label
  ): nir.Next.Label =
    blocks(next.id) match {
      case Seq(nir.Inst.Label(_, params), nir.Inst.Jump(to: nir.Next.Label)) =>
        val passed = params.map(_.id).zip(next.args).toMap
        val args = to.args.map {
          case nir.Val.Local(id, _) if passed.contains(id) => passed(id)
          case arg                                         => arg
        }
        destination(blocks, nir.Next.Label(to.id, args))
      case _ => next
    }

  /** The block an exception unwinds to, and what it is given. */
  private def handler(
      blocks: Map[nir.Local, Seq[nir.Inst]],
      unwind: nir.Next
  ): nir.Next.Label = unwind match {
    case nir.Next.Unwind(_, next: nir.Next.Label) => destination(blocks, next)
    case _ => throw new AssertionError(s"no handler: ${unwind.show}")
  }

  private def local(value: nir.Val): Option[nir.Local] = value match {
    case nir.Val.Local(id, _) => Some(id)
    case _                    => None
  }

  private val queue =
    """|import java.util.concurrent.atomic.AtomicReference
       |object Signal extends Throwable(null, null, false, false)
       |final class Queue(failure: Throwable) {
       |  private val first = new AtomicReference[String]
       |  private val Failure = failure
       |  def put(s: String): Unit = first.set(s)
       |  def take(): String = {
       |    val taken = first.get()
       |    if (taken ne null) {
       |      if (first.compareAndSet(taken, null)) taken
       |      else take()
       |    } else throw Failure
       |  }
       |}
       |object Test {
       |  @noinline def run(q: Queue): Int =
       |    try q.take().length
       |    catch { case Signal => -1 }
       |  def main(args: Array[String]): Unit = {
       |    val q = new Queue(if (args.length > 1) null else Signal)
       |    if (args.length > 0) q.put(args(0))
       |    println(run(q))
       |  }
       |}
       |""".stripMargin

  /* Once take is inlined, the exception it reads from the field may be null.
   * The block that reads it ends with a null check of it: when it is not null,
   * it is passed to the handler of run with a jump; when it is null, it is
   * thrown, which raises a NullPointerException, unwinding to that handler.
   * That throw is the only one of the exception. Which exception reaches the
   * handler at run time is checked by ExceptionHandlingTest.
   */
  @Test def nullableExceptionIsPassedToItsHandler(): Unit =
    optimized(queue) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      val dump = "\n" + run.show
      assertFalse("take is inlined" + dump, calls(run, "take"))
      val code = blocks(run)

      val Seq((block, failure, inTry)) = code.toSeq.flatMap {
        case (label, insts) =>
          insts.collect {
            case nir.Inst.Let(id, nir.Op.Fieldload(_, _, name), unwind)
                if name.show.contains("F7Failure") =>
              (label, id, unwind)
          }
      }: @unchecked
      // Where an exception raised in the try of run goes
      val catching = handler(code, inTry)

      val (cond, ifNull, ifNotNull) = code(block).last match {
        case nir.Inst.If(
              cond,
              ifNull: nir.Next.Label,
              ifNotNull: nir.Next.Label
            ) =>
          (cond, ifNull, ifNotNull)
        case cf =>
          fail(s"the block reading the exception ends with ${cf.show}" + dump);
          ???
      }
      assertTrue(
        "the block reading the exception branches on its null check" + dump,
        code(block).exists {
          case nir.Inst
                .Let(id, nir.Op.Comp(nir.Comp.Ieq, _, l, nir.Val.Null), _) =>
            local(cond).contains(id) && local(l).contains(failure)
          case _ => false
        }
      )

      val notNull = destination(code, ifNotNull)
      assertEquals(
        "not null, it jumps to the handler" + dump,
        catching.id,
        notNull.id
      )
      assertEquals(
        "the handler is given the exception" + dump,
        Seq(Some(failure)),
        notNull.args.map(local)
      )

      val nullTarget = destination(code, ifNull)
      val (thrown, unwind) = code(nullTarget.id).last match {
        case nir.Inst.Throw(thrown, unwind) => (thrown, unwind)
        case cf => fail(s"null, it goes to ${cf.show}" + dump); ???
      }
      assertEquals("null, it is thrown" + dump, Some(failure), local(thrown))
      val raised = handler(code, unwind)
      assertEquals(
        "thrown, it unwinds to the handler" + dump,
        catching.id,
        raised.id
      )
      val nir.Next.Unwind(npe, _) = unwind: @unchecked
      assertEquals(
        "the handler is given what is raised" + dump,
        Seq(Some(npe.id)),
        raised.args.map(local)
      )

      val throws = run.insts.collect {
        case nir.Inst.Throw(value, _) if local(value).contains(failure) => value
      }
      assertEquals("it is thrown nowhere else" + dump, 1, throws.size)
    }

  /* The slot for the expected value of the compare-and-swap in take is
   * allocated in the entry block of run, which has the handler. It is still
   * zeroed in the block of the compare-and-swap, before the expected value is
   * stored to it and its address is passed to the compare-and-swap. The stack
   * guards of the loop of take are gone.
   */
  @Test def slotOfCompareAndSwapIsAllocatedInEntryBlock(): Unit =
    optimized(queue) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      val dump = "\n" + run.show
      assertFalse("take is inlined" + dump, calls(run, "take"))
      val code = blocks(run)
      val entry = code(run.insts.head.asInstanceOf[nir.Inst.Label].id)

      val slots = run.insts.collect {
        case inst @ nir.Inst.Let(id, nir.Op.Stackalloc(_, n), _) =>
          assertTrue("in the entry block" + dump, entry.contains(inst))
          assertEquals("of one element" + dump, nir.Val.Size(1), n)
          id
      }
      val Seq(slot) = slots: @unchecked

      val Seq(cas) = code.values.toSeq.filter(_.exists {
        case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(f, _), _), _) =>
          f.show.contains("compare_exchange_strong")
        case _ => false
      }): @unchecked
      val uses = cas.collect {
        case nir.Inst.Let(_, nir.Op.Store(_, ptr, value, None), _)
            if local(ptr).contains(slot) =>
          if (value == nir.Val.Null) "zero" else "plain store"
        case nir.Inst.Let(_, nir.Op.Store(_, ptr, _, Some(_)), _)
            if local(ptr).contains(slot) =>
          "expected"
        case nir.Inst.Let(_, nir.Op.Call(_, _, args), _)
            if args.flatMap(local).contains(slot) =>
          "compare-and-swap"
      }
      assertEquals(
        "the slot is zeroed, given the expected value, then passed" + dump,
        Seq("zero", "expected", "compare-and-swap"),
        uses
      )

      import scala.scalanative.interflow.Interflow.LLVMIntrinsics
      val guards = run.insts.collect {
        case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(target, _), _), _)
            if target == LLVMIntrinsics.StackSave.name ||
              target == LLVMIntrinsics.StackRestore.name =>
          target
      }
      assertEquals("no stack guards" + dump, Nil, guards)
    }

  /* Inlined into run, the loop of spin is evaluated with i known to be 0,
   * then again once i is a phi, and its body with it: the body is the same
   * block and takes the same ids up to the slot, as the compare-and-swap comes
   * first and does not use i. The slot of each evaluation needs an id of its
   * own, as the entry block holds the slots of both until the one that is not
   * used is left out. This is the shape of ForkJoinTask.trySetCancelled.
   */
  @Test def slotsInLoopHaveDistinctIds(): Unit = optimized(
    """|import java.util.concurrent.atomic.AtomicReference
       |object Signal extends Throwable(null, null, false, false)
       |final class Spin(ref: AtomicReference[String]) {
       |  def spin(n: Int): Int = {
       |    var i = 0
       |    while (i < n) {
       |      if (!ref.compareAndSet(null, null)) throw Signal
       |      i += 1
       |    }
       |    i
       |  }
       |}
       |object Test {
       |  @noinline def run(s: Spin, n: Int): Int =
       |    try s.spin(n)
       |    catch { case Signal => -1 }
       |  def main(args: Array[String]): Unit =
       |    println(run(new Spin(new AtomicReference[String]), args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val dump = "\n" + run.show
    assertFalse("spin is inlined" + dump, calls(run, "spin"))
    val slots = run.insts.collect {
      case nir.Inst.Let(id, _: nir.Op.Stackalloc, _) => id
    }
    assertEquals(
      "the slot of the evaluation that is kept" + dump,
      1,
      slots.size
    )
    val ids = run.insts.collect {
      case nir.Inst.Let(id, _, _) => id
      case nir.Inst.Label(id, _)  => id
    }
    assertEquals(
      "ids are distinct" + dump,
      Nil,
      ids.diff(ids.distinct).map(_.show)
    )
  }

  @Test def calleeThrowingAllocatedExceptionIsNotInlined(): Unit = optimized(
    """|object Test {
       |  @noinline def opaque(x: Int): Int = x
       |  def check(x: Int): Int = {
       |    val sum = opaque(x) + opaque(x + 1) + opaque(x + 2) + opaque(x + 3)
       |    if (sum < 0) throw new IllegalStateException
       |    sum * opaque(sum)
       |  }
       |  @noinline def run(x: Int): Int =
       |    try check(x)
       |    catch { case _: IllegalStateException => -1 }
       |  def main(args: Array[String]): Unit = println(run(args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    assertTrue("check is not inlined\n" + run.show, calls(run, "check"))
  }
}
