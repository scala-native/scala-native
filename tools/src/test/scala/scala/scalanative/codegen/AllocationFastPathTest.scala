package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{GC, Mode, NativeConfig}

class AllocationFastPathTest extends CodeGenSpec {

  private def source(extra: String = "") = Map(
    "Main.scala" ->
      s"""|final class P(val x: Int, val y: Int)
          |object Main {
          |  @noinline def obj(i: Int): AnyRef = new P(i, i)
          |  @noinline def ints(n: Int): Array[Int] = new Array[Int](n)
          |  @noinline def refs(): Array[AnyRef] = new Array[AnyRef](4)
          |  @noinline def strs(n: Int): Array[String] = new Array[String](n)
          |  def main(args: Array[String]): Unit = {
          |    println(obj(1)); println(ints(args.length).length); println(refs().length)
          |    println(strs(args.length).length)
          |    $extra
          |  }
          |}""".stripMargin
  )

  private def ir(
      setup: NativeConfig => NativeConfig,
      extra: String = ""
  ): String =
    codegen(
      entry = "Main",
      sources = source(extra),
      setupConfig = c =>
        setup(
          c.withMode(Mode.releaseFast)
            .withGC(GC.immix)
            .withMultithreading(true)
            .withTargetTriple("arm64-apple-macosx11.0.0")
        )
    ) {
      case (config, analysis, outfiles) =>
        compileOptions = AllocationFastPath
          .compileOptions(config.compilerConfig, analysis)
        outfiles
          .map(p => new String(Files.readAllBytes(p), UTF_8))
          .mkString("\n")
    }

  // Of the last `ir`, the layout the C runtime checks
  private var compileOptions: Seq[String] = Nil

  private def function(ir: String, name: String): String = {
    val lines = ir.linesIterator.dropWhile(l =>
      !(l.startsWith("define ") && l.contains(name))
    )
    lines.takeWhile(_ != "}").mkString("\n")
  }

  private val threadLocal =
    "@\"currentMutatorThread\" = external thread_local global ptr"
  private val mutatorThreadAddress =
    "@\"llvm.threadlocal.address.p0\"(ptr @\"currentMutatorThread\")"

  @Test def allocatesInline(): Unit = {
    val module = ir(identity)
    assertTrue(module.contains(threadLocal))
    for (name <- Seq(
          "Main$D3obj",
          "Main$D4ints",
          "Main$D4refs",
          "Main$D4strs"
        )) {
      val body = function(module, name)
      assertTrue(name, body.contains(mutatorThreadAddress))
      assertTrue(name, body.contains("@\"llvm.prefetch.p0\""))
      assertTrue(name, body.contains("@\"llvm.expect.i1\""))
    }
    val obj = function(module, "Main$D3obj")
    assertTrue(obj, obj.contains("@\"scalanative_GC_alloc_small\"("))
    // Arrays call the GC, the wrapper only throws for a negative length
    val ints = function(module, "Main$D4ints")
    assertTrue(ints, ints.contains("@\"scalanative_GC_alloc_array\"("))
    assertTrue(ints, ints.contains("IntArray$"))
    val refs = function(module, "Main$D4refs")
    assertTrue(refs, refs.contains("@\"scalanative_GC_alloc_array\"("))
    assertFalse(refs, refs.contains("ObjectArray$"))
    // Arrays with a class of their own store it in the header
    val strs = function(module, "Main$D4strs")
    assertTrue(strs, strs.contains("@\"scalanative_GC_alloc_array\"("))
    assertTrue(compileOptions.contains("-DSCALANATIVE_INLINE_ALLOC"))
    assertTrue(
      compileOptions.contains("-DSCALANATIVE_INLINE_ALLOC_ALLOCATOR_CURSOR=8")
    )
  }

  @Test def singleThreadedUsesAGlobal(): Unit = {
    val module = ir(_.withMultithreading(false))
    assertFalse(module.contains(threadLocal))
    assertTrue(
      module.contains("@\"currentMutatorThread\" = external global ptr")
    )
    assertTrue(
      function(module, "Main$D3obj")
        .contains("load ptr, ptr @\"currentMutatorThread\"")
    )
  }

  private def callsOnly(
      setup: NativeConfig => NativeConfig,
      extra: String = ""
  ) = {
    val module = ir(setup, extra)
    assertEquals(Nil, compileOptions)
    for (name <- Seq(
          "Main$D3obj",
          "Main$D4ints",
          "Main$D4refs",
          "Main$D4strs"
        )) {
      val body = function(module, name)
      assertFalse(name, body.contains("@\"currentMutatorThread\""))
    }
    assertTrue(
      function(module, "Main$D3obj").contains(
        "@\"scalanative_GC_alloc_small\"("
      )
    )
  }

  @Test def boehmCallsTheGC(): Unit = callsOnly(_.withGC(GC.boehm))

  @Test def debugCallsTheGC(): Unit = callsOnly(_.withMode(Mode.debug))

  @Test def continuationsCallTheGC(): Unit =
    callsOnly(
      identity,
      "Thread.ofVirtual().start(() => println(obj(2))).join()"
    )
}
