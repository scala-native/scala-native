package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.build.{Discover, GC, Mode, NativeConfig}

class AllocationFastPathTest extends CodeGenSpec {

  private def source(extra: String = "") = Map(
    "Main.scala" ->
      s"""|import scala.scalanative.unsafe._
          |// Stands for Continuations, which are linked with this define
          |@extern @define("__SCALANATIVE_DELIMCC_MULTISHOT")
          |object MultiShot {
          |  def handlersReset(): Unit = extern
          |}
          |final class P(val x: Int, val y: Int)
          |object OnceInit {
          |  @noinline def use(p: P): P = p
          |  var once = use(new P(1, 2))
          |}
          |object LoopInit {
          |  var last: P = null
          |  var i = 0
          |  while (i < 9) { last = OnceInit.use(new P(i, i)); i += 1 }
          |}
          |object Main {
          |  @noinline def fail(i: Int): P =
          |    if (i > 1) throw new IllegalArgumentException("i" + i)
          |    else new P(i, i)
          |  @noinline def obj(i: Int): AnyRef = new P(i, i)
          |  @noinline def ints(n: Int): Array[Int] = new Array[Int](n)
          |  @noinline def refs(): Array[AnyRef] = new Array[AnyRef](4)
          |  @noinline def strs(n: Int): Array[String] = new Array[String](n)
          |  def main(args: Array[String]): Unit = {
          |    println(obj(1)); println(ints(args.length).length); println(refs().length)
          |    println(strs(args.length).length)
          |    println(fail(args.length)); println(OnceInit.once); println(LoopInit.last)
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
        threadLocalAddress = Discover.features
          .threadLocalAddress(config.compilerConfig)
          .isAvailable
        outfiles
          .map(p => new String(Files.readAllBytes(p), UTF_8))
          .mkString("\n")
    }

  @Test def coldAllocationsCallTheGC(): Unit = {
    val module = ir(_.withMultithreading(false))
    def fastPaths(name: String) = {
      val body = function(module, name)
      assertTrue(s"$name: $body", body.contains("scalanative_GC_alloc_small"))
      "@\"llvm.prefetch.p0\"".r.findAllIn(body).size
    }
    // Only the result, not the exception nor its message
    assertEquals(1, fastPaths("Main$D4fail"))
    assertEquals(0, fastPaths("OnceInit$RE"))
    assertEquals(1, fastPaths("LoopInit$RE"))
  }

  // Of the last `ir`, the layout the C runtime checks
  private var compileOptions: Seq[String] = Nil
  // Of the last `ir`, whether its clang has llvm.threadlocal.address
  private var threadLocalAddress = false

  private def function(ir: String, name: String): String = {
    val lines = ir.linesIterator.dropWhile(l =>
      !(l.startsWith("define ") && l.contains(name))
    )
    assertTrue(s"no definition of $name", lines.hasNext)
    lines.takeWhile(_ != "}").mkString("\n")
  }

  private val threadLocal =
    "@\"currentMutatorThread\" = external thread_local global ptr"
  private val mutatorThreadAddress =
    "@\"llvm.threadlocal.address.p0\"(ptr @\"currentMutatorThread\")"

  private val functions =
    Seq("Main$D3obj", "Main$D4ints", "Main$D4refs", "Main$D4strs")

  // The offset of `cls` from the base of the classes, at 4 bytes from the
  // object that the fast path returns
  private def assertStoresClass(body: String, cls: String): Unit = {
    def value(pattern: String) =
      s"(%\\S+) = $pattern".r
        .findFirstMatchIn(body)
        .getOrElse(throw new AssertionError(s"$pattern: $body"))
        .group(1)
    def quote(str: String) = java.util.regex.Pattern.quote(str)
    val address = value(quote(s"ptrtoint ptr $cls to i64"))
    val base = value(quote("ptrtoint ptr @\"__scalanative_class_base\" to i64"))
    val offset = value(quote(s"sub i64 $address, $base") + "\\b")
    val stored = value(quote(s"trunc i64 $offset to i32"))
    val field = s"store i32 ${quote(stored)}, ptr (%[^,\\s]+)".r
      .findFirstMatchIn(body)
      .getOrElse(throw new AssertionError(s"$cls is not stored: $body"))
      .group(1)
    val obj = s"${quote(field)} = getelementptr i8, ptr (%[^,\\s]+), i64 4\\b".r
      .findFirstMatchIn(body)
      .getOrElse(throw new AssertionError(s"$cls is not in a header: $body"))
      .group(1)
    val fast = value(quote(s"bitcast ptr $obj to ptr"))
    val result = value(s"phi ptr .*\\[${quote(fast)}, .*")
    assertTrue(body, body.contains(s"ret ptr $result"))
  }

  private def assertInline(module: String, mutatorThread: String): Unit = {
    for (name <- functions) {
      val body = function(module, name)
      assertTrue(name, body.contains(mutatorThread))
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
    val strs = function(module, "Main$D4strs")
    // The header stores the class passed to the GC, arrays of references other
    // than Object have one of their own
    assertEquals(
      3,
      Seq(ints, refs, strs)
        .map { body =>
          val cls = "@\"scalanative_GC_alloc_array\"\\(ptr ([^,]+),".r
            .findFirstMatchIn(body)
            .getOrElse(throw new AssertionError(body))
            .group(1)
          assertStoresClass(body, cls)
          cls
        }
        .distinct
        .size
    )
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
    assertInline(module, "load ptr, ptr @\"currentMutatorThread\"")
  }

  @Test def multithreadedUsesTheThreadLocalAddress(): Unit = {
    val module = ir(identity)
    assumeTrue("clang without llvm.threadlocal.address", threadLocalAddress)
    assertTrue(module.contains(threadLocal))
    assertInline(module, mutatorThreadAddress)
    // The collector clears the allocator of a thread stopped at a poll
    for (name <- functions)
      assertTrue(name, function(module, name).contains("load atomic ptr, ptr"))
  }

  @Test def multithreadedWithoutThreadLocalAddressCallsTheGC(): Unit = {
    val module = ir(identity)
    assumeFalse("clang with llvm.threadlocal.address", threadLocalAddress)
    assertCallsOnly(module)
  }

  private def assertCallsOnly(module: String): Unit = {
    assertEquals(Nil, compileOptions)
    val calls = Seq(
      "@\"scalanative_GC_alloc_small\"(",
      "IntArray$D5alloc",
      "ObjectArray$D5allociL",
      "ObjectArray$D5allociR_"
    )
    for ((name, call) <- functions.zip(calls)) {
      val body = function(module, name)
      assertFalse(name, body.contains("@\"currentMutatorThread\""))
      assertTrue(s"$name: $body", body.contains(call))
    }
  }

  // Without multithreading the fast path needs no clang feature
  private def singleThreadedCallsOnly(
      setup: NativeConfig => NativeConfig
  ): Unit = assertCallsOnly(ir(c => setup(c.withMultithreading(false))))

  @Test def boehmCallsTheGC(): Unit = singleThreadedCallsOnly(
    _.withGC(GC.boehm)
  )

  @Test def debugCallsTheGC(): Unit = singleThreadedCallsOnly(
    _.withMode(Mode.debug)
  )

  // The fast path grows binaries
  @Test def releaseSizeCallsTheGC(): Unit =
    singleThreadedCallsOnly(_.withMode(Mode.releaseSize))

  @Test def gcAssertionsCallTheGC(): Unit = {
    singleThreadedCallsOnly(_.withCOptions(Seq("-DGC_ASSERTIONS")))
    singleThreadedCallsOnly(_.withCompileOptions(Seq("-D", "GC_ASSERTIONS")))
  }

  @Test def continuationsCallTheGC(): Unit = {
    val module = ir(identity, "MultiShot.handlersReset()")
    // Without it the fast path is off anyway
    assumeTrue("clang without llvm.threadlocal.address", threadLocalAddress)
    assertCallsOnly(module)
  }
}
