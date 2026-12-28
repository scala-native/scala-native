package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.Mode

/** The atomic intrinsics are NIR ops, emitted as LLVM atomic instructions. */
class AtomicOpsTest extends CodeGenSpec {

  private val sources = Map(
    "Main.scala" ->
      """|import scala.scalanative.unsafe._
         |import scala.scalanative.runtime.toRawPtr
         |import scala.scalanative.runtime.Intrinsics.{stackalloc => _, _}
         |import scala.scalanative.concurrent.atomic.MemoryOrder
         |
         |object Main {
         |  @noinline def direct(p: Ptr[Int], b: Ptr[Boolean], q: Ptr[Ptr[Byte]], l: Ptr[CLong]): Int = {
         |    val raw = toRawPtr(p)
         |    val a = atomicLoadInt(raw, MemoryOrder.Acquire)
         |    atomicStore(raw, a + 1, MemoryOrder.Release)
         |    val swapped = atomicWeakCompareAndSet(raw, a, 3, MemoryOrder.AcqRel, MemoryOrder.AcqRel)
         |    val added = atomicFetchAdd(raw, 2, MemoryOrder.Relaxed)
         |    atomicThreadFence(MemoryOrder.SeqCst)
         |    atomicThreadFence(MemoryOrder.Relaxed)
         |    atomicSignalFence(MemoryOrder.Acquire)
         |    val flag = atomicExchange(toRawPtr(b), true, MemoryOrder.SeqCst)
         |    val flagged = atomicCompareAndSet(toRawPtr(b), true, false, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
         |    val ptr = atomicLoadRawPtr(toRawPtr(q), MemoryOrder.SeqCst)
         |    val sub = atomicFetchSub(toRawPtr(l), castIntToRawSize(3), MemoryOrder.SeqCst)
         |    if (swapped && flag && flagged && castRawPtrToLong(ptr) != 0 && castRawSizeToLong(sub) > 0) added
         |    else atomicCompareAndExchange(raw, a, 4, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
         |  }
         |
         |  @noinline def dynamic(p: Ptr[Int], order: MemoryOrder): Int =
         |    atomicLoadInt(toRawPtr(p), order)
         |
         |  @noinline def fence(p: Ptr[Int], order: MemoryOrder): Int = {
         |    atomicThreadFence(order)
         |    !p
         |  }
         |
         |  @noinline def invalid(p: Ptr[Int]): Int =
         |    atomicLoadInt(toRawPtr(p), MemoryOrder.Release)
         |
         |  @noinline def cas(p: Ptr[Int]): Int =
         |    if (atomicCompareAndSet(toRawPtr(p), 1, 2, MemoryOrder.SeqCst, MemoryOrder.SeqCst)) 1
         |    else 0
         |
         |  @noinline def orders(p: Ptr[Int], success: MemoryOrder, failure: MemoryOrder): Int =
         |    if (atomicCompareAndSet(toRawPtr(p), 1, 2, success, failure)) 1
         |    else 0
         |
         |  @noinline def order(p: Ptr[Int], order: MemoryOrder): Int =
         |    if (atomicCompareAndSet(toRawPtr(p), 1, 2, order, order)) 1
         |    else 0
         |
         |  def main(args: Array[String]): Unit = {
         |    val p = stackalloc[Int]()
         |    val b = stackalloc[Boolean]()
         |    val q = stackalloc[Ptr[Byte]]()
         |    val l = stackalloc[CLong]()
         |    println(direct(p, b, q, l) + dynamic(p, MemoryOrder.SeqCst) + fence(p, args.length) + invalid(p) + cas(p) +
         |      orders(p, args.length, args.length + 1) + order(p, args.length))
         |  }
         |}""".stripMargin
  )

  private val names =
    Seq("direct", "dynamic", "fence", "invalid", "cas", "orders", "order")

  /** The body of each function of Main, by method name. */
  private def functions(
      mode: Mode,
      debugMetadata: Boolean = false
  ): Map[String, String] =
    codegen(
      entry = "Main",
      sources = sources,
      setupConfig = _.withMode(mode)
        .withOptimize(mode != Mode.debug)
        .withCheck(true)
        .withCheckFatalWarnings(true)
        .withSourceLevelDebuggingConfig(c =>
          if (debugMetadata) c.enableAll else c
        )
    ) {
      case (_, _, outfiles) =>
        val ir = emittedIr(outfiles)
        names.map { name =>
          val start =
            ir.indexOf(
              s"""define hidden i32 @"_SM5Main$$D${name.length}$name"""
            )
          assertTrue(name, start >= 0)
          name -> ir.substring(start, ir.indexOf("\n}\n", start))
        }.toMap
    }

  private def assertEmits(body: String, inst: String): Unit =
    assertTrue(
      s"no `$inst` in\n$body",
      body.linesIterator.exists(_.contains(inst))
    )

  private def assertOps(body: String): Unit = {
    assertEmits(body, "load atomic i32, ptr")
    assertEmits(body, " acquire, align 4")
    assertEmits(body, "store atomic i32")
    assertEmits(body, " release, align 4")
    // The failure order derived as C++ does
    assertEmits(body, "= cmpxchg weak ptr")
    assertEmits(body, ", i32 3 acq_rel acquire, align 4")
    assertEmits(body, "= atomicrmw add ptr")
    assertEmits(body, ", i32 2 monotonic, align 4")
    // A relaxed fence is none
    assertEquals(2, body.linesIterator.count(_.contains("fence ")))
    assertEmits(body, "fence seq_cst")
    assertEmits(body, "fence syncscope(\"singlethread\") acquire")
    // A bool is a byte
    assertEmits(body, "= atomicrmw xchg ptr")
    assertEmits(body, " seq_cst, align 1")
    assertEmits(body, "= cmpxchg ptr")
    assertEmits(body, " seq_cst seq_cst, align 1")
    assertEmits(body, "load atomic ptr, ptr")
    assertEmits(body, " seq_cst, align 8")
    assertEmits(body, "= atomicrmw sub ptr %")
    assertEmits(body, " seq_cst, align 8")
  }

  private def atomics(mode: Mode, debugMetadata: Boolean = false) = {
    val fns = functions(mode, debugMetadata)
    fns.values.foreach { body =>
      assertFalse(body, body.contains("@\"scalanative_atomic_"))
    }
    assertOps(fns("direct"))

    // A variable order is a switch on it, as clang does
    val dynamic = fns("dynamic")
    assertEmits(dynamic, "switch i32")
    Seq(" monotonic, align 4", " acquire, align 4", " seq_cst, align 4")
      .foreach(assertEmits(dynamic, _))
    // None of the 5 for relaxed
    assertEquals(
      4,
      fns("fence").linesIterator.count(_.contains(" fence "))
    )
    // An invalid one is seq_cst
    assertEmits(fns("invalid"), " seq_cst, align 4")

    assertEmits(fns("cas"), "= cmpxchg ptr")
    assertEmits(fns("cas"), ", i32 1, i32 2 seq_cst seq_cst, align 4")

    // Variable success and failure orders are independent
    for {
      success <- Seq("monotonic", "acquire", "release", "acq_rel", "seq_cst")
      failure <- Seq("monotonic", "acquire", "seq_cst")
    } assertEmits(fns("orders"), s" $success $failure, align 4")
    // The same one is a single switch
    assertEquals(5, fns("order").linesIterator.count(_.contains("cmpxchg ")))
  }

  @Test def inDebugMode(): Unit = atomics(Mode.debug)

  @Test def withDebugMetadata(): Unit =
    atomics(Mode.debug, debugMetadata = true)

  @Test def inReleaseMode(): Unit = atomics(Mode.releaseFast)
}
