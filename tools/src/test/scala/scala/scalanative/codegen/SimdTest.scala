package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{BuildException, Mode}

class SimdTest extends CodeGenSpec {
  private val Linux = "aarch64-unknown-linux-gnu"

  private def source(code: String): Map[String, String] = Map(
    "Test.scala" ->
      s"""|import scala.scalanative.annotation._
          |import scala.scalanative.annotation.TargetFeature._
          |import scala.scalanative.meta.LinktimeInfo
          |import scala.scalanative.simd._
          |import scala.scalanative.unsafe._
          |$code""".stripMargin
  )

  private def llvmIR(
      triple: String,
      mode: Mode = Mode.debug,
      options: Seq[String] = Nil,
      optimize: Boolean = true
  )(code: String): CodeGenSpec.EmittedIr =
    codegen(
      entry = "Test",
      sources = source(code.stripMargin),
      setupConfig = _.withTargetTriple(triple)
        .withMode(mode)
        .withCompileOptions(options)
        .withOptimize(optimize)
    ) {
      case (_, _, outfiles) =>
        emittedIr(outfiles)
    }

  private def assertContains(lines: Seq[String], expected: String): Unit =
    assertTrue(
      s"No '$expected' in:\n${lines.mkString("\n")}",
      lines.exists(_.contains(expected))
    )

  /** Checks the only line with `instruction`. */
  private def assertAlignment(
      lines: Seq[String],
      instruction: String,
      expected: Int
  ): Unit = {
    val found = lines.filter(_.contains(instruction))
    assertEquals(s"$instruction in ${found.mkString("\n")}", 1, found.size)
    val alignment = found.head.split(", ").find(_.startsWith("align "))
    assertEquals(found.head, Some(s"align $expected"), alignment)
  }

  @Test def operationsUseVectorTypes(): Unit = {
    val ir = llvmIR(Linux) {
      """|@extern object Intrinsics {
         |  @name("llvm.ctpop.v4i32") def ctpop(v: Int32x4): Int32x4 = extern
         |}
         |object Test {
         |  @noinline def compute(ptr: Ptr[Int], v: Int32x4): Mask32x4 = {
         |    val loaded = Int32x4.load(ptr)
         |    val sum = loaded + v
         |    Intrinsics.ctpop(sum.shuffle(v, 0, 4, 1, 5)).storeAligned(ptr)
         |    sum > v
         |  }
         |  def main(args: Array[String]): Unit =
         |    println(compute(stackalloc[Int](4), Int32x4.splat(args.length)))
         |}"""
    }
    val compute = functionLines(ir, "5Test$D7compute")
    assertContains(compute, "<4 x i32> @")
    assertAlignment(compute, "load <4 x i32>, ptr", 4)
    assertContains(compute, "add <4 x i32>")
    assertContains(compute, "shufflevector <4 x i32>")
    assertContains(compute, "call <4 x i32> @\"llvm.ctpop.v4i32\"(<4 x i32>")
    assertAlignment(compute, "store <4 x i32>", 16)
    assertContains(compute, "icmp sgt <4 x i32>")
    assertContains(compute, "sext <4 x i1>")
  }

  @Test def unsignedLanesAndHalfVectors(): Unit =
    Seq(Linux, "i686-unknown-linux-gnu").foreach { triple =>
      val ir = llvmIR(triple) {
        """|object Test {
           |  @noinline def compute(v: UInt32x4, w: UInt32x4): UInt64x2 = {
           |    val chosen = (v < w).select(v, w) >> 3
           |    println(chosen.toFloat32x4)
           |    chosen.high.toUInt64x2
           |  }
           |  @noinline def signed(v: Int32x4): Int16x8 =
           |    v.toInt16x4.concat(v.toFloat32x4.toInt32x4.toInt16x4)
           |  def main(args: Array[String]): Unit = {
           |    val v = Int32x4.splat(args.length)
           |    println(compute(v.asUInt32x4, v.asUInt32x4))
           |    println(signed(v))
           |  }
           |}"""
      }
      val compute = functionLines(ir, "5Test$D25compute$UInt32x4_UInt32x4")
      assertContains(compute, "<2 x i64> @")
      assertContains(compute, "icmp ult <4 x i32>")
      assertContains(compute, "lshr <4 x i32>")
      assertContains(compute, "uitofp <4 x i32>")
      assertContains(compute, "zext <2 x i32>")
      val signed = functionLines(ir, "5Test$D6signed")
      assertContains(signed, "trunc <4 x i32>")
      assertContains(signed, "to <4 x i16>")
      assertContains(signed, "sitofp <4 x i32>")
      assertContains(signed, "shufflevector <4 x i16>")
    }

  @Test def constantVectors(): Unit = {
    val ir = llvmIR(Linux) {
      """|object Test {
         |  @noinline def constant(v: Int32x4): Int32x4 =
         |    v + Int32x4(1, 2, 3, 4)
         |  @noinline def splat(v: Int32x4): Int32x4 = v + Int32x4.splat(7)
         |  @noinline def mask(v: Int32x4): Mask32x4 =
         |    (v > Int32x4.zero) & Mask32x4(true, false, true, false)
         |  @noinline def mixed(v: Int32x4, n: Int): Int32x4 =
         |    v + Int32x4(1, 2, 3, n)
         |  def main(args: Array[String]): Unit = {
         |    val v = Int32x4.splat(args.length)
         |    println(constant(v))
         |    println(splat(v))
         |    println(mask(v))
         |    println(mixed(v, args.length))
         |  }
         |}"""
    }
    def inserts(name: String): Int =
      functionLines(ir, name).count(_.contains("insertelement"))
    assertEquals(0, inserts("5Test$D8constant"))
    assertEquals(0, inserts("5Test$D5splat"))
    assertEquals(0, inserts("5Test$D4mask"))
    assertEquals(1, inserts("5Test$D5mixed"))
    assertContains(
      functionLines(ir, "5Test$D8constant"),
      "i32 1, i32 2, i32 3, i32 4"
    )
  }

  @Test def intrinsicsOfOtherArchitecturesAreNotLinked(): Unit = {
    val code =
      """|@extern object Arm {
         |  @name("llvm.aarch64.neon.smax.v8i16")
         |  def max(a: Int16x8, b: Int16x8): Int16x8 = extern
         |}
         |@extern object X86 {
         |  @name("llvm.x86.sse2.pmadd.wd")
         |  def pairs(a: Int16x8, b: Int16x8): Int32x4 = extern
         |}
         |object Test {
         |  def onArm(v: Int16x8): Int16x8 = Arm.max(v, v)
         |  def onX86(v: Int16x8): Int32x4 = X86.pairs(v, v)
         |  def main(args: Array[String]): Unit = {
         |    val v = Int16x8.zero
         |    if (LinktimeInfo.target.arch == "aarch64") println(onArm(v))
         |    else if (LinktimeInfo.target.arch == "x86_64") println(onX86(v))
         |  }
         |}"""
    val arm = llvmIR(Linux)(code)
    assertTrue(arm.contains("llvm.aarch64.neon.smax.v8i16"))
    assertFalse(arm.contains("llvm.x86."))
    val x86 = llvmIR("x86_64-unknown-linux-gnu")(code)
    assertTrue(x86.contains("llvm.x86.sse2.pmadd.wd"))
    assertFalse(x86.contains("llvm.aarch64."))
    val riscv = llvmIR("riscv64-unknown-linux-gnu")(code)
    assertFalse(riscv.contains("llvm.x86."))
    assertFalse(riscv.contains("llvm.aarch64."))
  }

  private val X86_64 = "x86_64-unknown-linux-gnu"
  private val X86_32 = "i686-unknown-linux-gnu"
  private val RiscV = "riscv64-unknown-linux-gnu"

  /** Registers that pass vectors depend there on the features. */
  private val WithoutVectorRegisters = Seq(X86_32, RiscV)

  private def assertRejected(triple: String, options: String*)(
      expected: String
  )(code: String): Unit = {
    val message = assertThrows(
      classOf[BuildException],
      () => llvmIR(triple, options = options)(code)
    ).getMessage
    assertTrue(message, message.contains(expected))
  }

  private def assertRejectedWithoutVectorRegisters(
      expected: String
  )(code: String): Unit = {
    llvmIR(X86_64)(code)
    WithoutVectorRegisters.foreach(assertRejected(_)(expected)(code))
  }

  @Test def vectorsInSignaturesOfMethodsWithFeatures(): Unit =
    assertRejectedWithoutVectorRegisters("can't take or return vectors") {
      """|object Test {
         |  @noinline @targetFeatures(X86.avx, "v")
         |  def f(v: Int32x4): Int32x4 = v
         |  def main(args: Array[String]): Unit = println(f(Int32x4.zero))
         |}"""
    }

  @Test def structsWithVectorsInMethodsWithFeatures(): Unit = {
    def code(annotation: String, calleeAnnotation: String) =
      s"""|import scala.scalanative.runtime.struct
          |@struct class Inner(val v: Int32x4)
          |@struct class Outer(val n: Int, val inner: Inner)
          |@extern object C { def outer(): Outer = extern }
          |object Test {
          |  @noinline $calleeAnnotation def callee(s: Outer): Int = s.n
          |  @noinline $annotation def caller(): Int = callee(C.outer())
          |  def main(args: Array[String]): Unit = println(caller())
          |}"""
    val features = """@targetFeatures(X86.avx, "v")"""
    assertRejectedWithoutVectorRegisters("can't take or return vectors")(
      code("", features)
    )
    llvmIR(X86_64)(code(features, ""))
    assertRejected(X86_32)("that takes or returns vectors")(code(features, ""))
    // The C function is rejected first
    assertRejected(RiscV)("can't take or return vectors")(code(features, ""))
  }

  @Test def callsPassingVectorsInMethodsWithFeatures(): Unit = {
    def code(callee: String, call: String) =
      s"""|class Virtual { @noinline def twice(v: Int32x4): Int32x4 = v + v }
          |class Other extends Virtual {
          |  @noinline override def twice(v: Int32x4): Int32x4 = v
          |}
          |@extern object C { def twice(v: Int32x4): Int32x4 = extern }
          |object Test {
          |  $callee
          |  @noinline @targetFeatures(X86.avx, "v")
          |  def featured(ptr: Ptr[Int], obj: Virtual): Unit =
          |    $call(Int32x4.load(ptr)).store(ptr)
          |  def main(args: Array[String]): Unit =
          |    featured(stackalloc[Int](4),
          |      if (args.isEmpty) new Virtual else new Other)
          |}"""
    val twice = "def twice(v: Int32x4): Int32x4 = v + v"
    assertRejectedWithoutVectorRegisters("twice")(
      code(s"@noinline $twice", "twice")
    )
    assertRejectedWithoutVectorRegisters("call a method that takes")(
      code("", "obj.twice")
    )
    assertRejectedWithoutVectorRegisters("twice")(code("", "C.twice"))
    // Nothing is called after inlining
    llvmIR(RiscV)(code(s"@alwaysinline $twice", "twice"))
  }

  /** A method with features calls `helper`, which makes a `call` that passes
   *  vectors to the `callee`.
   */
  private def callerOfHelper(
      callee: String,
      call: String,
      annotation: String = "@alwaysinline",
      featured: String = "helper(ptr)"
  ): String =
    s"""|object Test {
        |  $callee
        |  $annotation def helper(ptr: Ptr[Int]): Unit = $call.store(ptr)
        |  @noinline @targetFeatures(X86.avx, "v")
        |  def featured(ptr: Ptr[Int]): Unit = $featured
        |  def main(args: Array[String]): Unit = featured(stackalloc[Int](4))
        |}"""

  // `featured` would pass vectors to `twice` differently
  @Test def callersOfMethodsWithVectorsAreNotInlined(): Unit = {
    def code(annotation: String) = callerOfHelper(
      "@noinline def twice(v: Int32x4): Int32x4 = v + v",
      "twice(Int32x4.load(ptr))",
      annotation
    )
    def helper(ir: CodeGenSpec.EmittedIr) =
      functionLines(ir, "5Test$D6helper").head
    def definition(triple: String, mode: Mode, annotation: String = "") =
      helper(llvmIR(triple, mode)(code(annotation)))
    // By LLVM
    val riscv = definition(RiscV, Mode.debug)
    assertTrue(riscv, riscv.contains("noinline"))
    val x86 = definition(X86_64, Mode.debug)
    assertFalse(x86, x86.contains("noinline"))
    // No method has features
    val withoutFeatures =
      helper(
        llvmIR(RiscV)(code("").replaceFirst("@targetFeatures\\(.*\\)", ""))
      )
    assertFalse(withoutFeatures, withoutFeatures.contains("noinline"))
    // By Interflow
    definition(RiscV, Mode.debug, "@alwaysinline")
    definition(RiscV, Mode.releaseFast)
    definition(RiscV, Mode.releaseFast, "@alwaysinline")
  }

  /** Debug builds keep the calls of `callee`, so also the one of `helper`. */
  private def assertHelperIsNotInlined(callee: String, call: String): Unit = {
    val ir = llvmIR(RiscV)(callerOfHelper(callee, call))
    assertContains(functionLines(ir, "5Test$D8featured"), "D6helper")
  }

  @Test def callersOfMethodsWithVectorsAndHandlersAreNotInlined(): Unit =
    assertHelperIsNotInlined(
      """|@alwaysinline def twice(v: Int32x4, ptr: Ptr[Int]): Int32x4 =
         |    try v + Int32x4.load(ptr)
         |    catch { case _: Exception => v }""".stripMargin,
      "twice(Int32x4.load(ptr), ptr)"
    )

  @Test def callersOfConstructorsWithVectorsAreNotInlined(): Unit = {
    def check(annotation: String, stores: Int) = {
      val body = "v.store(ptr); " * stores
      assertHelperIsNotInlined(
        s"class Holder $annotation(v: Int32x4, ptr: Ptr[Int]) { $body }",
        "{ new Holder(Int32x4.load(ptr), ptr); Int32x4.load(ptr) }"
      )
    }
    check("@noinline() ", stores = 1)
    // Too big to be inlined
    check("", stores = 300)
  }

  @Test def callersOfRecursiveMethodsWithVectorsAreNotInlined(): Unit =
    assertHelperIsNotInlined(
      """|@alwaysinline def twice(v: Int32x4, stop: Boolean): Int32x4 =
         |    if (stop) v else twice(v, true) + v""".stripMargin,
      "twice(Int32x4.load(ptr), ptr == null)"
    )

  // `loop` is being inlined when it calls `helper`
  @Test def callersOfMethodsBeingInlinedAreNotInlined(): Unit = {
    val ir = llvmIR(RiscV) {
      """|object Test {
         |  @alwaysinline
         |  def loop(v: Int32x4, ptr: Ptr[Int], n: Int): Int32x4 = {
         |    if (n > 0) helper(ptr, n - 1)
         |    v
         |  }
         |  @alwaysinline def helper(ptr: Ptr[Int], n: Int): Unit =
         |    loop(Int32x4.load(ptr), ptr, n).store(ptr)
         |  @noinline @targetFeatures(X86.avx, "v")
         |  def featured(ptr: Ptr[Int], n: Int): Unit =
         |    loop(Int32x4.load(ptr), ptr, n).store(ptr)
         |  def main(args: Array[String]): Unit =
         |    featured(stackalloc[Int](4), args.length)
         |}"""
    }
    assertContains(functionLines(ir, "5Test$D8featured"), "D6helper")
  }

  // Not inlining `twice`, which looks recursive, would leave its call
  @Test def methodsTakingVectorsAreInlined(): Unit = {
    val ir = llvmIR(RiscV)(
      callerOfHelper(
        """|@alwaysinline def twice(v: Int32x4): Int32x4 = add(v, true)
           |  @alwaysinline def add(v: Int32x4, stop: Boolean): Int32x4 =
           |    if (stop) v + v else twice(v)""".stripMargin,
        "twice(Int32x4.load(ptr))",
        featured = "twice(Int32x4.load(ptr)).store(ptr)"
      )
    )
    assertContains(functionLines(ir, "5Test$D8featured"), "add <4 x i32>")
  }

  // Every method is called twice by the previous one
  @Test def chainsOfCallsWithVectorsAreCheckedOnce(): Unit = {
    val depth = 40
    val methods = (0 until depth).map { i =>
      s"@alwaysinline def f$i(v: Int32x4, stop: Boolean): Int32x4 = " +
        s"if (stop) v else f${i + 1}(v, true) + f${i + 1}(v, true)"
    } :+ s"@alwaysinline def f$depth(v: Int32x4, stop: Boolean): Int32x4 = v"
    val ir = llvmIR(RiscV)(
      callerOfHelper(
        methods.mkString("\n  "),
        "f0(Int32x4.load(ptr), ptr == null)"
      )
    )
    val featured = functionLines(ir, "5Test$D8featured")
    assertContains(featured, "add <4 x i32>")
    assertFalse(featured.exists(_.contains("D6helper")))
  }

  @Test def methodsInliningCallsWithVectorsAreInlined(): Unit =
    Seq(Mode.debug, Mode.releaseFast).foreach { mode =>
      val ir = llvmIR(RiscV, mode)(
        callerOfHelper(
          "@alwaysinline def twice(v: Int32x4): Int32x4 = v + v",
          "twice(twice(Int32x4.load(ptr)))"
        )
      )
      val featured = functionLines(ir, "5Test$D8featured")
      assertContains(featured, "add <4 x i32>")
      assertFalse(mode.toString, featured.exists(_.contains("D6helper")))
    }

  // All of these are calls of methods in Scala 2, in Scala 3 only the ones
  // implemented with intrinsics of LLVM
  @Test def operationsAreInlinedWithoutOptimizer(): Unit =
    for {
      triple <- Seq(X86_64, Linux)
      mode <- Seq(Mode.debug, Mode.releaseFast)
    } {
      val ir = llvmIR(triple, mode, optimize = false) {
        """|object Test {
           |  @noinline @targetFeatures(X86.avx2, AArch64.sha3)
           |  def featured(xs: Array[Int], fs: Array[Float]): Int = {
           |    val a = Int32x8.load(xs, 0)
           |    val b = (a.max(a << 1) + a).saturatingAdd(a)
           |    val f = Float32x8.load(fs, 0)
           |    f.fma(f, f.sqrt).min(f).store(fs, 0)
           |    b.asUInt8x32.swizzle(b.asUInt8x32).asInt32x8.store(xs, 0)
           |    (b > a).select(b, a).sum + b.reduceMax + b(3)
           |  }
           |  @noinline def plain(xs: Array[Int]): Int = Int32x8.load(xs, 0).sum
           |  def main(args: Array[String]): Unit =
           |    println(featured(new Array(8), new Array(8)) + plain(new Array(8)))
           |}"""
      }
      def callsWithVectors(name: String) =
        functionLines(ir, name).filter { line =>
          line.contains("call ") && line.contains("<8 x ") &&
          !line.contains("@\"llvm.")
        }
      assertEquals(
        s"$triple, $mode",
        Nil,
        callsWithVectors("5Test$D8featured").toList
      )
      // Other methods are left as they are
      assertTrue(callsWithVectors("5Test$D5plain").nonEmpty)
    }

  @Test def methodsWithFeaturesCallIntrinsics(): Unit =
    WithoutVectorRegisters.foreach { triple =>
      llvmIR(triple) {
        """|@extern object Intrinsics {
           |  @name("llvm.ctpop.v4i32") def ctpop(v: Int32x4): Int32x4 = extern
           |}
           |object Test {
           |  @noinline @targetFeatures(X86.avx, "v")
           |  def count(ptr: Ptr[Int]): Unit =
           |    Intrinsics.ctpop(Int32x4.load(ptr)).store(ptr)
           |  def main(args: Array[String]): Unit = count(stackalloc[Int](4))
           |}"""
      }
    }

  @Test def wideVectorsInMethodsWithFeaturesOn32BitX86(): Unit =
    for (optimize <- Seq(true, false)) {
      val ir = llvmIR("i686-unknown-linux-gnu", optimize = optimize) {
        """|@extern object Intrinsics {
           |  @name("llvm.x86.avx2.psad.bw")
           |  def sumOfDifferences(a: UInt8x32, b: UInt8x32): Int64x4 = extern
           |}
           |object Test {
           |  @noinline @targetFeatures(X86.avx2)
           |  def sum(bytes: Array[Byte]): Long = {
           |    var acc = Int64x4.zero
           |    var i = 0
           |    while (i < bytes.length) {
           |      acc = acc + Intrinsics.sumOfDifferences(
           |        UInt8x32.load(bytes, i), UInt8x32.zero)
           |      i += 32
           |    }
           |    acc.sum
           |  }
           |  def main(args: Array[String]): Unit = println(sum(new Array(64)))
           |}"""
      }
      assertContains(functionLines(ir, "5Test$D3sum"), "add <4 x i64>")
    }

  @Test def wideVectors(): Unit =
    Seq(Linux, X86_64, RiscV).foreach { triple =>
      val ir = llvmIR(triple) {
        """|object Test {
           |  @noinline def compute(ptr: Ptr[Int], v: Int32x8): Int64x8 = {
           |    val sum = Int32x8.load(ptr) + v
           |    sum.low.concat(v.high).storeAligned(ptr)
           |    sum.toInt64x8
           |  }
           |  @noinline def bits(v: Int8x64): Long = (v < Int8x64.zero).toBitMask
           |  def main(args: Array[String]): Unit = {
           |    println(compute(stackalloc[Int](8), Int32x8.splat(args.length)))
           |    println(bits(Int8x64.splat(args.length.toByte)))
           |  }
           |}"""
      }
      val compute = functionLines(ir, "5Test$D7compute")
      assertContains(compute, "<8 x i64> @")
      assertContains(compute, "load <8 x i32>, ptr")
      assertContains(compute, "align 4")
      assertContains(compute, "store <8 x i32>")
      assertContains(compute, "align 32")
      assertContains(compute, "sext <8 x i32>")
      val bits = functionLines(ir, "5Test$D4bits")
      assertContains(bits, "bitcast <64 x i1>")
    }

  // Registers of 256 bits come with AVX, of 512 bits with AVX-512. On AArch64
  // all vectors are passed in registers of NEON.
  @Test def wideVectorsInMethodsWithFeatures(): Unit = {
    def signatures(vectors: String*) = {
      val methods = vectors.map { vector =>
        val value =
          if (vector == "Mask8x32") "Int8x32.zero < Int8x32.zero"
          else s"$vector.zero"
        s"""|  @noinline @targetFeatures(X86.avx512f, AArch64.sve)
            |  def f$vector(v: $vector): $vector = v
            |  println(f$vector($value))"""
      }
      s"""|object Test {
          ${methods.mkString("\n")}
          |  def main(args: Array[String]): Unit = ()
          |}"""
    }
    def rejected(options: String*)(vector: String): Unit =
      assertRejected(X86_64, options: _*)("can't take or return vectors")(
        signatures(vector)
      )
    def accepted(triple: String, options: String*)(vectors: String*): Unit =
      llvmIR(triple, options = options)(signatures(vectors: _*))

    val wide = Seq("Int32x8", "Mask8x32", "Float64x8")
    wide.foreach(rejected()(_))
    accepted(Linux)(wide: _*)
    accepted(X86_64, "-mavx2")("Int32x8")
    rejected("-mavx2")("Int32x16")
    // Then the method is like any other
    accepted(X86_64, "-mavx512f")("Int32x16")
  }

  @Test def callsPassingWideVectors(): Unit = {
    def code(call: String) =
      s"""|trait Generic[T] { def twice(v: T): T }
          |class Ints extends Generic[Int32x8] {
          |  @noinline override def twice(v: Int32x8): Int32x8 = v + v
          |}
          |class Others extends Ints {
          |  @noinline override def twice(v: Int32x8): Int32x8 = v
          |}
          |object Test {
          |  @noinline def static(v: Int32x8): Int32x8 = v + v
          |  @inline def plain(ptr: Ptr[Int], v: Int32x8): Unit =
          |    static(v).store(ptr)
          |  @inline def twice(ptr: Ptr[Int]): Unit = plain(ptr, Int32x8.load(ptr))
          |  @noinline @targetFeatures(X86.avx2, AArch64.sve)
          |  def featured(
          |      ptr: Ptr[Int],
          |      obj: Ints,
          |      generic: Generic[Int32x8],
          |      function: Int32x8 => Int32x8
          |  ): Unit = {
          |    val v = Int32x8.load(ptr)
          |    val result = $call
          |    result.store(ptr)
          |  }
          |  def main(args: Array[String]): Unit = {
          |    val step = Int32x8.splat(args.length)
          |    val obj = if (args.isEmpty) new Ints else new Others
          |    featured(stackalloc[Int](8), obj, obj, v => static(v + step))
          |  }
          |}"""
    assertRejected(X86_64)("static")(code("static(v)"))
    assertRejected(X86_64)("call a method that takes")(code("obj.twice(v)"))
    llvmIR(X86_64, options = Seq("-mavx"))(code("static(v)"))
    llvmIR(Linux)(code("static(obj.twice(v))"))
    // Not inlined, it would pass the vector in a different way
    llvmIR(X86_64, Mode.releaseFull)(code("{ twice(ptr); v }"))
    // Boxed vectors are references
    llvmIR(X86_64)(code("function(generic.twice(v))"))
  }

  @Test def wideVectorsInFunctionsOfC(): Unit = {
    def declared(vector: String) =
      s"""|@extern object C { def twice(v: $vector): $vector = extern }
          |object Test {
          |  def main(args: Array[String]): Unit = println(C.twice($vector.zero))
          |}"""
    val inStruct =
      """|import scala.scalanative.runtime.struct
         |@struct class Pair(val n: Int, val v: Int32x8)
         |@extern object C { def twice(): Pair = extern }
         |object Test {
         |  def main(args: Array[String]): Unit = println(C.twice().n)
         |}"""
    val exported =
      """|object Test {
         |  @exported("twice") def twice(v: Int32x8): Int32x8 = v + v
         |  def main(args: Array[String]): Unit = println(twice(Int32x8.zero))
         |}"""
    val expected = "C function twice can't take or return vectors"
    llvmIR(X86_64)(declared("Int32x4"))
    assertRejected(X86_64)(expected + " of 256 bits")(declared("Int32x8"))
    assertRejected(RiscV)(expected + " of 512 bits")(declared("Int8x64"))
    assertRejected(Linux)(expected + " of 256 bits")(exported)
    assertRejected(Linux)(expected + " of 256 bits")(inStruct)
    llvmIR(X86_64, options = Seq("-mavx2"))(declared("Int32x8"))
    llvmIR(X86_64, options = Seq("-mavx2"))(exported)
    assertRejected(X86_64, "-mavx2")(expected)(declared("Int32x16"))
  }

  // Passed in registers of integers, also if there are ones for vectors
  @Test def vectorsInFunctionsOfCOnRiscV(): Unit = {
    def declared(vector: String, condition: String = "true") =
      s"""|@extern object C { def twice(v: $vector): $vector = extern }
          |object Test {
          |  def main(args: Array[String]): Unit =
          |    if ($condition) println(C.twice($vector.zero))
          |}"""
    val exported =
      """|object Test {
         |  @exported("twice") def twice(v: Int32x4): Int32x4 = v + v
         |  def main(args: Array[String]): Unit = ()
         |}"""
    def expected(size: Int) =
      s"C function twice can't take or return vectors of $size bits"
    for (options <- Seq(Nil, Seq("-march=rv64gcv"))) {
      def rejected(size: Int)(code: String) =
        assertRejected(RiscV, options: _*)(expected(size))(code)
      rejected(64)(declared("Int32x2"))
      rejected(128)(declared("Int32x4"))
      rejected(256)(declared("Int32x8"))
      rejected(128)(exported)
    }
    // It is not linked
    llvmIR(RiscV)(
      declared("Int32x4", """LinktimeInfo.target.arch == "x86_64"""")
    )
  }

  @Test def vectorsInMethodsWithFeaturesOnRiscV(): Unit = {
    def code(vector: String) =
      s"""|object Test {
          |  @noinline @targetFeatures(RiscV.zbb, RiscV.zvl512b)
          |  def f(v: $vector): $vector = v
          |  def main(args: Array[String]): Unit = println(f($vector.zero))
          |}"""
    def rejected(options: String*)(vector: String): Unit =
      assertRejected(RiscV, options: _*)("can't take or return vectors")(
        code(vector)
      )
    def accepted(options: String*)(vector: String): Unit =
      llvmIR(RiscV, options = options)(code(vector))
    rejected()("Int32x2")
    accepted("-march=rv64gcv")("Int32x2")
    accepted("-march=rv64gcv")("Int32x4")
    rejected("-march=rv64gcv")("Int32x8")
    accepted("-march=rv64gcv_zvl256b")("Int32x8")
    rejected("-march=rv64gcv_zvl256b")("Int32x16")
    rejected("-march=rv64gc_zve32x_zvl256b")("Int32x4")
  }
}
