package scala.scalanative
package codegen

import java.io.ByteArrayInputStream

import scala.collection.mutable
import scala.sys.process._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{Discover, LTO, Mode, NativeConfig}
import scala.scalanative.nir.TargetFeature
import scala.scalanative.optimizer.{calls, optimizedMethod}

/** Features declared by methods, and checks for features of the CPU. */
class TargetFeaturesTest extends CodeGenSpec {
  private val Arm = "aarch64-unknown-linux-gnu"
  private val X86 = "x86_64-unknown-linux-gnu"
  private val X86_32 = "i686-unknown-linux-gnu"
  private val RiscV = "riscv64-unknown-linux-gnu"

  private def source(code: String): Map[String, String] = Map(
    "Test.scala" ->
      s"""|import scala.scalanative.annotation._
          |import scala.scalanative.annotation.TargetFeature._
          |import scala.scalanative.meta.{CpuFeatures, LinktimeInfo}
          |${code.stripMargin}""".stripMargin
  )

  private def config(
      triple: String,
      options: Seq[String] = Nil
  ): NativeConfig => NativeConfig =
    _.withTargetTriple(triple).withCompileOptions(options)

  private val Features = "\"target-features\"=\"([^\"]*)\"".r

  /** Features of the only method with `name` in its symbol. */
  private def featuresOf(
      ir: CodeGenSpec.EmittedIr,
      name: String
  ): Option[String] =
    Features.findFirstMatchIn(functionLines(ir, name).head).map(_.group(1))

  private def llvmIR(
      triple: String,
      lto: LTO = LTO.none,
      options: Seq[String] = Nil
  ): CodeGenSpec.EmittedIr =
    codegen(
      entry = "Test",
      sources = source(
        """|object Test {
           |  @noinline @targetFeatures(AArch64.sha2, X86.sha, "x86.sse4.1")
           |  def featured(n: Int): Int = n
           |  @noinline @targetFeatures(RiscV.v, RiscV.zvl256b)
           |  def withVectors(n: Int): Int = n
           |  @noinline def plain(n: Int): Int = n
           |  def main(args: Array[String]): Unit =
           |    println(featured(args.length) + withVectors(args.length) +
           |      plain(args.length))
           |}"""
      ),
      setupConfig = config(triple, options).andThen(_.withLTO(lto))
    ) { case (_, _, outfiles) => emittedIr(outfiles) }

  @Test def attributesOfMethods(): Unit = {
    def appended(ir: CodeGenSpec.EmittedIr): Set[String] =
      featuresOf(ir, "featured").toSeq.flatMap(_.split(",")).toSet

    val armIR = llvmIR(Arm)
    val arm = appended(armIR)
    assertTrue(arm.toString, arm("+sha2"))
    assertFalse(arm.toString, arm("+sha") || arm("+sse4.1"))
    // The attribute replaces the features that clang uses by default
    assertTrue(arm.toString, arm("+neon"))
    assertEquals(1, armIR.linesIterator.count(_.contains("+sha2")))

    val x86IR = llvmIR(X86)
    val x86 = appended(x86IR)
    assertTrue(x86.toString, x86("+sha") && x86("+sse4.1") && x86("+sse2"))
    assertFalse(x86.toString, x86("+sha2"))
    assertFalse(x86IR.contains("aarch64."))
    val withOptions = appended(llvmIR(X86, options = Seq("-mbmi2")))
    assertTrue(withOptions.toString, withOptions("+bmi2"))
  }

  @Test def attributesOfMethodsOnRiscV(): Unit = {
    def enabled(options: String*): Seq[String] =
      featuresOf(llvmIR(RiscV, options = options), "11withVectors")
        .fold(Seq.empty[String])(_.split(',').toSeq)
    val features = enabled()
    assertTrue(
      features.toString,
      Seq("+d", "+v", "+zvl256b").forall(features.contains)
    )
    // Features that come later win
    val withV = enabled("-march=rv64gcv")
    assertTrue(withV.toString, withV.lastOption.contains("+zvl256b"))
    assertEquals(Nil, enabled("-march=rv64gcv_zvl512b"))
  }

  @Test def noAttributeWithoutFeatures(): Unit = {
    // Every feature belongs to another architecture
    assertEquals(None, featuresOf(llvmIR(RiscV), "8featured"))
    assertEquals(None, featuresOf(llvmIR(Arm), "11withVectors"))
    // Every CPU of the target has the features
    val options = Seq("-march=armv8-a+sha2")
    assertFalse(llvmIR(Arm, options = options).contains("\"target-features\""))
  }

  @Test def attributesUnderLTO(): Unit = {
    val ir = llvmIR(Arm, lto = LTO.thin)
    val ofTarget = featuresOf(ir, "5plain")
    assertTrue("features of the target", ofTarget.exists(!_.isEmpty))
    assertEquals(ofTarget.map(_ + ",+sha2"), featuresOf(ir, "8featured"))
  }

  private def inlining(setup: NativeConfig => NativeConfig)(
      check: (String => Boolean) => Unit
  ): Unit =
    optimize(
      entry = "Test",
      sources = source(
        """|object Test {
           |  @inline @targetFeatures(AArch64.aes, X86.aes)
           |  def callee(n: Int): Int = n + 1
           |  @noinline def plain(n: Int): Int = callee(n)
           |  @noinline @targetFeatures(AArch64.sha2, X86.sha)
           |  def other(n: Int): Int = callee(n)
           |  @noinline @targetFeatures(AArch64.sha2, AArch64.aes, X86.aes)
           |  def both(n: Int): Int = callee(n)
           |  def main(args: Array[String]): Unit =
           |    println(plain(args.length) + other(args.length) + both(args.length))
           |}"""
      ),
      setupConfig = setup.andThen(_.withMode(Mode.releaseFull))
    ) {
      case (_, result) =>
        check(name =>
          calls(optimizedMethod(result.defns, "Test$", name), "callee")
        )
    }

  @Test def inliningKeepsFeatures(): Unit =
    Seq(Arm, X86).foreach { triple =>
      inlining(config(triple)) { callsCallee =>
        assertTrue(s"plain, $triple", callsCallee("plain"))
        assertTrue(s"other, $triple", callsCallee("other"))
        assertFalse(s"both, $triple", callsCallee("both"))
      }
    }

  @Test def inliningOfFeaturesThatDoNotMatter(): Unit = {
    // None applies to the target
    val foreign = config(RiscV)
    // All its CPUs have them
    val guaranteed = config(X86, options = Seq("-maes"))
    Seq(foreign, guaranteed).foreach {
      inlining(_) { callsCallee =>
        Seq("plain", "other", "both").foreach { name =>
          assertFalse(name, callsCallee(name))
        }
      }
    }
  }

  private object Linked extends Enumeration {
    val Fast, Portable, Both = Value
  }

  /** Links `if (condition) fast() else portable()` for each of the conditions.
   */
  private def assertLinked(setup: NativeConfig => NativeConfig)(
      expected: (String, Linked.Value)*
  ): Unit = {
    val tests = expected.zipWithIndex.map {
      case ((condition, linked), n) => (condition, linked, n)
    }
    val methods = tests.map {
      case (condition, _, n) =>
        s"""|  @noinline def fast$n(): Int = 1
            |  @noinline def portable$n(): Int = 2
            |  def test$n(flag: Boolean): Int =
            |    if ($condition) fast$n() else portable$n()
            |""".stripMargin
    }
    val calledTests = tests.map { case (_, _, n) => s"test$n(flag)" }
    link(
      entry = "Test",
      sources = source(
        s"""|object Test {
            |${methods.mkString}
            |  def main(args: Array[String]): Unit = {
            |    val flag = args.length > 0
            |    println(${calledTests.mkString(" + ")})
            |  }
            |}"""
      ),
      setupConfig = setup
    ) {
      case (_, result) =>
        val linkedMethods = result.defns.map(_.name).collect {
          case nir.Global.Member(nir.Global.Top("Test$"), sig) => sig.unmangled
        }
        def isLinked(name: String) = linkedMethods.exists {
          case nir.Sig.Method(`name`, _, _) => true
          case _                            => false
        }
        tests.foreach {
          case (condition, linked, n) =>
            def check(what: String, expected: Boolean, actual: Boolean) =
              assertEquals(s"$condition: $what", expected, actual)
            check("fast", linked != Linked.Portable, isLinked(s"fast$n"))
            check("portable", linked != Linked.Fast, isLinked(s"portable$n"))
            if (linked != Linked.Both) {
              val test = optimizedMethod(result.defns, "Test$", s"test$n")
              check("runtime check", false, calls(test, "isDetected"))
            }
        }
    }
  }

  @Test def checksResolvedAtLinktime(): Unit = {
    import Linked._
    val arm = "CpuFeatures.has(AArch64.sha2)"
    val x86 = "CpuFeatures.has(X86.avx)"
    val size16 = "LinktimeInfo.target.vectorSize == 16"
    assertLinked(config(Arm))(arm -> Both, x86 -> Portable, size16 -> Fast)
    assertLinked(config(X86))(arm -> Portable, x86 -> Both, size16 -> Fast)
    assertLinked(config(X86_32))(arm -> Portable, x86 -> Both)
    assertLinked(config(RiscV))(
      arm -> Portable,
      x86 -> Portable,
      size16 -> Fast
    )
    // Vectors of 32 bytes need FMA too
    assertLinked(config(X86, Seq("-mavx2")))(
      arm -> Portable,
      x86 -> Fast,
      size16 -> Fast
    )
    val armWithSha2 = config(Arm, Seq("-march=armv8-a+sha2"))
    assertLinked(armWithSha2)(arm -> Fast, x86 -> Portable)
    // Same with LTO
    assertLinked(armWithSha2.andThen(_.withLTO(LTO.thin)))(arm -> Fast)
    // Every Mac with an Arm CPU has it
    assertLinked(config("arm64-apple-macosx11.0.0"))(arm -> Fast)
  }

  @Test def vectorSizeOfTarget(): Unit = {
    def check(triple: String, options: String*)(expected: Int): Unit =
      assertLinked(config(triple, options))(
        s"LinktimeInfo.target.vectorSize == $expected" -> Linked.Fast
      )
    check(X86, "-march=x86-64-v3")(32)
    check(X86, "-march=x86-64-v4")(64)
    check(RiscV, "-march=rv64gcv")(16)
    check(RiscV, "-march=rv64gc_zve32x_zvl256b")(16)
    check(RiscV, "-march=rv64gcv_zvl256b")(32)
    check(RiscV, "-march=rv64gcv_zvl512b")(64)
  }

  @Test def checksOfRiscV(): Unit = {
    import Linked._
    val vectors = "CpuFeatures.has(RiscV.v)"
    val of256 = "CpuFeatures.hasAllOf(RiscV.v, RiscV.zvl256b)"
    Seq(Arm, X86).foreach { triple =>
      assertLinked(config(triple))(vectors -> Portable, of256 -> Portable)
    }
    assertLinked(config(RiscV))(vectors -> Both, of256 -> Both)
    assertLinked(config(RiscV, Seq("-march=rv64gcv")))(
      vectors -> Fast,
      of256 -> Both
    )
    assertLinked(config(RiscV, Seq("-march=rv64gcv_zvl512b")))(of256 -> Fast)
  }

  @Test def checksInConditions(): Unit = {
    import Linked._
    val absent = "CpuFeatures.has(X86.sha)"
    val present = "CpuFeatures.has(AArch64.sha2)"
    val unknown = "CpuFeatures.has(AArch64.sha3)"
    val isArm = """LinktimeInfo.target.arch == "aarch64""""
    assertLinked(config(Arm, Seq("-march=armv8-a+sha2")))(
      s"!$absent" -> Fast,
      s"!$present" -> Portable,
      s"!$unknown" -> Both,
      s"$absent || $present" -> Fast,
      s"$absent && $present" -> Portable,
      s"!($absent && $unknown)" -> Fast,
      s"$present && $unknown" -> Both,
      s"$present || flag" -> Fast,
      s"flag && $absent" -> Portable,
      s"flag && $present" -> Both,
      s"!flag && $present" -> Both,
      s"$isArm && $present" -> Fast,
      s"$isArm && flag && $absent" -> Portable,
      s"!LinktimeInfo.isWindows && $present && !$absent" -> Fast,
      "CpuFeatures.hasAllOf(AArch64.sha2)" -> Fast,
      "CpuFeatures.hasAllOf(AArch64.sha2, X86.sha)" -> Portable,
      "CpuFeatures.hasAllOf(X86.sha, AArch64.sha3)" -> Portable,
      "CpuFeatures.hasAllOf(AArch64.sha2, AArch64.sha3)" -> Both,
      "!CpuFeatures.hasAllOf(X86.sha, AArch64.sha3)" -> Fast,
      "flag && CpuFeatures.hasAllOf(AArch64.sha2, X86.sha)" -> Portable
    )
  }

  @Test def checksInValues(): Unit = optimize(
    entry = "Test",
    sources = source(
      """|object Test {
         |  @noinline def fast(): Int = 1
         |  @noinline def always(): Int = {
         |    val has = CpuFeatures.has(AArch64.sha2)
         |    if (has) 1 else fast()
         |  }
         |  @noinline def unknown(): Boolean = CpuFeatures.has(AArch64.sha3)
         |  def main(args: Array[String]): Unit = {
         |    println(always())
         |    println(unknown())
         |  }
         |}"""
    ),
    setupConfig = config(Arm, Seq("-march=armv8-a+sha2"))
      .andThen(_.withMode(Mode.releaseFast))
  ) {
    case (_, result) =>
      val always = optimizedMethod(result.defns, "Test$", "always")
      assertFalse(calls(always, "fast"))
      // The runtime check is inlined, without a call when the answer is known
      val unknown = optimizedMethod(result.defns, "Test$", "unknown")
      assertFalse(calls(unknown, "isDetected"))
      assertTrue(unknown.insts.exists {
        case nir.Inst.Let(_, nir.Op.Fieldload(_, _, name), _) =>
          name.top.id.endsWith("CpuFeatureDetection$")
        case _ => false
      })
  }

  /** Assembly and lines of stderr from compiling LLVM IR. */
  private def compileIR(triple: String, ir: String): (String, Seq[String]) = {
    val command = Seq(Discover.clang().toString, "-target", triple) ++
      Seq("-Wno-override-module", "-x", "ir", "-S", "-o", "-", "-")
    val stdout, stderr = mutable.ListBuffer.empty[String]
    val exitCode = (Process(command) #< new ByteArrayInputStream(ir.getBytes))
      .!(
        ProcessLogger(
          line => stdout.synchronized(stdout += line),
          line => stderr.synchronized(stderr += line)
        )
      )
    assertEquals(s"$triple: $stderr", 0, exitCode)
    (stdout.mkString("\n"), stderr.toList)
  }

  /** Some versions of LLVM need one more feature for them. */
  @Test def registersOf512Bits(): Unit =
    Seq(Nil, Seq("-march=x86-64-v3")).foreach { options =>
      val ir = codegen(
        entry = "Test",
        sources = source(
          """|import scala.scalanative.simd._
             |import scala.scalanative.unsafe._
             |object Test {
             |  @noinline @targetFeatures(X86.avx512f)
             |  def twice(ptr: Ptr[Int]): Unit = {
             |    val v = Int32x16.load(ptr)
             |    (v + v).store(ptr)
             |  }
             |  def main(args: Array[String]): Unit = twice(stackalloc[Int](16))
             |}"""
        ),
        setupConfig = config(X86, options)
      ) { case (_, _, outfiles) => emittedIr(outfiles) }
      val features = featuresOf(ir, "5twice").getOrElse("")
      val function =
        s"""|define void @test(ptr %p) "target-cpu"="x86-64-v3" "target-features"="$features" {
            |  %a = load <16 x i32>, ptr %p, align 4
            |  %b = add <16 x i32> %a, %a
            |  store <16 x i32> %b, ptr %p, align 4
            |  ret void
            |}
            |""".stripMargin
      val (assembly, _) = compileIR(X86, function)
      assertTrue(s"$features\n$assembly", assembly.contains("zmm"))
    }

  /** LLVM only warns about features that it does not know. */
  @Test def featuresAreKnownToLLVM(): Unit = {
    def unknownTo(triple: String, features: Iterable[String]): Set[String] = {
      val ir =
        s"""|target triple = "$triple"
            |define void @test() "target-features"="${features
             .map("+" + _)
             .mkString(",")}" {
            |  ret void
            |}
            |""".stripMargin
      val (_, stderr) = compileIR(triple, ir)
      val NotRecognized = "'\\+(.*)' is not a recognized feature.*".r
      stderr.collect { case NotRecognized(name) => name }.toSet
    }
    val Unknown = "surely-unknown"
    // LLVM 15 is supported too
    val addedIn16Or17 =
      Set("avxifma", "avxneconvert", "avxvnniint8", "cmpccxadd") ++
        Set("prefetchi", "cssc", "sme2", "sme-f64f64", "sme-i16i64") ++
        Set("avxvnniint16", "sha512", "sm3", "sm4")
    // Before they had `experimental-` in names
    val riscVAddedUntil18 = Set("zvfh", "zvbb", "zvkb", "zvbc", "zvkg") ++
      Set("zvkned", "zvknha", "zvknhb", "zvksed", "zvksh", "zicond", "zfa")
    val hasRiscV = Process(
      Seq(Discover.clang().toString, "-print-targets")
    ).!!.contains("riscv64")
    for {
      (arch, triples) <- Seq(
        TargetFeature.X86 -> Seq(X86, X86_32),
        TargetFeature.AArch64 -> Seq(Arm),
        // Clang of Xcode can't compile for it
        TargetFeature.RiscV -> Seq(RiscV).filter(_ => hasRiscV)
      )
      triple <- triples
    } {
      val features =
        arch.detections.keySet.map(_.stripPrefix(arch.prefix + "."))
      val unknown = unknownTo(triple, features + Unknown)
      assertTrue(triple, unknown.contains(Unknown))
      // The newest for each architecture
      val isOld = unknown("avxvnniint16") || unknown("cssc")
      val allowed =
        if (isOld) addedIn16Or17
        else if (unknown("zvbb")) riscVAddedUntil18
        else Set.empty[String]
      assertEquals(triple, Set.empty, unknown - Unknown -- allowed)
    }
  }
}
