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

  private def fieldLoads(defn: nir.Defn.Define, field: String): Seq[nir.Local] =
    defn.insts.collect {
      case nir.Inst.Let(id, nir.Op.Fieldload(_, _, name), _)
          if name.show.contains(s"F${field.length}$field") =>
        id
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

  /* The exception read from the field may be null: a null check passes it to
   * the handler with a jump, and throws it, which throws a
   * NullPointerException, only when it is null.
   */
  @Test def nullableExceptionIsPassedToItsHandler(): Unit =
    optimized(queue) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertFalse("take is inlined\n" + run.show, calls(run, "take"))
      val Seq(failure) = fieldLoads(run, "Failure"): @unchecked
      def isFailure(value: nir.Val) = value match {
        case nir.Val.Local(`failure`, _) => true
        case _                           => false
      }
      assertTrue(
        "the exception is null checked\n" + run.show,
        run.insts.exists {
          case nir.Inst.Let(_, nir.Op.Comp(nir.Comp.Ieq, _, l, r), _) =>
            isFailure(l) && r == nir.Val.Null
          case _ => false
        }
      )
      assertTrue(
        "the exception jumps to the handler\n" + run.show,
        run.insts.exists {
          case nir.Inst.Jump(nir.Next.Label(_, Seq(value))) => isFailure(value)
          case _                                            => false
        }
      )
      val throws = run.insts.collect {
        case nir.Inst.Throw(value, unwind) if isFailure(value) => unwind
      }
      assertEquals("only null is thrown\n" + run.show, 1, throws.size)
      assertTrue(
        "a null exception unwinds to the handler\n" + run.show,
        throws.forall(_.isInstanceOf[nir.Next.Unwind])
      )
    }

  /* The slot of the expected value of the compare-and-swap is allocated in the
   * entry block of the method with the handler, and the stack guards of the
   * loop of the callee are gone.
   */
  @Test def slotOfCompareAndSwapIsAllocatedInEntryBlock(): Unit =
    optimized(queue) { defns =>
      val run = optimizedMethod(defns, "Test$", "run")
      assertFalse("take is inlined\n" + run.show, calls(run, "take"))
      val (entry, others) = run.insts.tail.span {
        case _: nir.Inst.Label => false
        case _                 => true
      }
      def stackallocs(insts: Seq[nir.Inst]) = insts.count {
        case nir.Inst.Let(_, _: nir.Op.Stackalloc, _) => true
        case _                                        => false
      }
      assertTrue(run.show, stackallocs(entry) > 0)
      assertEquals(run.show, 0, stackallocs(others))
      import scala.scalanative.interflow.Interflow.LLVMIntrinsics
      val guards = run.insts.collect {
        case inst @ nir.Inst.Let(
              _,
              nir.Op.Call(_, nir.Val.Global(target, _), _),
              _
            )
            if target == LLVMIntrinsics.StackSave.name ||
              target == LLVMIntrinsics.StackRestore.name =>
          inst
      }
      assertTrue(run.show, guards.isEmpty)
    }

  /* The block of the loop is evaluated again, with its ids: every slot
   * keeps an id of its own.
   */
  @Test def slotsInLoopHaveDistinctIds(): Unit = optimized(
    """|import java.util.concurrent.atomic.AtomicInteger
       |object Test {
       |  @noinline def run(counter: AtomicInteger, n: Int): Int = {
       |    var i = 0
       |    try {
       |      while (i < n) {
       |        if (!counter.compareAndSet(i, i + 1)) throw new IllegalStateException
       |        i += 1
       |      }
       |    } catch { case _: IllegalStateException => i = -i }
       |    i
       |  }
       |  def main(args: Array[String]): Unit =
       |    println(run(new AtomicInteger, args.length))
       |}
       |""".stripMargin
  ) { defns =>
    val run = optimizedMethod(defns, "Test$", "run")
    val ids = run.insts.collect {
      case nir.Inst.Let(id, _, _) => id
      case nir.Inst.Label(id, _)  => id
    }
    assertEquals(run.show, ids.distinct.size, ids.size)
    assertTrue(
      run.show,
      run.insts.exists {
        case nir.Inst.Let(_, _: nir.Op.Stackalloc, _) => true
        case _                                        => false
      }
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
