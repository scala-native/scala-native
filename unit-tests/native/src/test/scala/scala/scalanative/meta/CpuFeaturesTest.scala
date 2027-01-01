package scala.scalanative.meta

import scala.io.Source

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.annotation.TargetFeature.{AArch64, RiscV, X86}
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.meta.LinktimeInfo.{isLinux, isMac, target}
import scala.scalanative.unsafe._

class CpuFeaturesTest {
  import CpuFeaturesTest._

  private val x86 = Map(
    X86.cmov -> CpuFeatures.has(X86.cmov),
    X86.cx8 -> CpuFeatures.has(X86.cx8),
    X86.fxsr -> CpuFeatures.has(X86.fxsr),
    X86.mmx -> CpuFeatures.has(X86.mmx),
    X86.sse -> CpuFeatures.has(X86.sse),
    X86.sse2 -> CpuFeatures.has(X86.sse2),
    X86.sse3 -> CpuFeatures.has(X86.sse3),
    X86.ssse3 -> CpuFeatures.has(X86.ssse3),
    X86.sse41 -> CpuFeatures.has(X86.sse41),
    X86.sse42 -> CpuFeatures.has(X86.sse42),
    X86.sse4a -> CpuFeatures.has(X86.sse4a),
    X86.crc32 -> CpuFeatures.has(X86.crc32),
    X86.aes -> CpuFeatures.has(X86.aes),
    X86.pclmul -> CpuFeatures.has(X86.pclmul),
    X86.sha -> CpuFeatures.has(X86.sha),
    X86.gfni -> CpuFeatures.has(X86.gfni),
    X86.avx -> CpuFeatures.has(X86.avx),
    X86.avx2 -> CpuFeatures.has(X86.avx2),
    X86.fma -> CpuFeatures.has(X86.fma),
    X86.fma4 -> CpuFeatures.has(X86.fma4),
    X86.xop -> CpuFeatures.has(X86.xop),
    X86.f16c -> CpuFeatures.has(X86.f16c),
    X86.vaes -> CpuFeatures.has(X86.vaes),
    X86.vpclmulqdq -> CpuFeatures.has(X86.vpclmulqdq),
    X86.avxvnni -> CpuFeatures.has(X86.avxvnni),
    X86.avxvnniint8 -> CpuFeatures.has(X86.avxvnniint8),
    X86.avxvnniint16 -> CpuFeatures.has(X86.avxvnniint16),
    X86.avxifma -> CpuFeatures.has(X86.avxifma),
    X86.avxneconvert -> CpuFeatures.has(X86.avxneconvert),
    X86.sha512 -> CpuFeatures.has(X86.sha512),
    X86.sm3 -> CpuFeatures.has(X86.sm3),
    X86.sm4 -> CpuFeatures.has(X86.sm4),
    X86.avx512f -> CpuFeatures.has(X86.avx512f),
    X86.avx512cd -> CpuFeatures.has(X86.avx512cd),
    X86.avx512bw -> CpuFeatures.has(X86.avx512bw),
    X86.avx512dq -> CpuFeatures.has(X86.avx512dq),
    X86.avx512vl -> CpuFeatures.has(X86.avx512vl),
    X86.avx512ifma -> CpuFeatures.has(X86.avx512ifma),
    X86.avx512vbmi -> CpuFeatures.has(X86.avx512vbmi),
    X86.avx512vbmi2 -> CpuFeatures.has(X86.avx512vbmi2),
    X86.avx512vnni -> CpuFeatures.has(X86.avx512vnni),
    X86.avx512bitalg -> CpuFeatures.has(X86.avx512bitalg),
    X86.avx512vpopcntdq -> CpuFeatures.has(X86.avx512vpopcntdq),
    X86.avx512vp2intersect -> CpuFeatures.has(X86.avx512vp2intersect),
    X86.avx512bf16 -> CpuFeatures.has(X86.avx512bf16),
    X86.avx512fp16 -> CpuFeatures.has(X86.avx512fp16),
    X86.popcnt -> CpuFeatures.has(X86.popcnt),
    X86.lzcnt -> CpuFeatures.has(X86.lzcnt),
    X86.bmi -> CpuFeatures.has(X86.bmi),
    X86.bmi2 -> CpuFeatures.has(X86.bmi2),
    X86.tbm -> CpuFeatures.has(X86.tbm),
    X86.adx -> CpuFeatures.has(X86.adx),
    X86.movbe -> CpuFeatures.has(X86.movbe),
    X86.sahf -> CpuFeatures.has(X86.sahf),
    X86.cx16 -> CpuFeatures.has(X86.cx16),
    X86.cmpccxadd -> CpuFeatures.has(X86.cmpccxadd),
    X86.rtm -> CpuFeatures.has(X86.rtm),
    X86.tsxldtrk -> CpuFeatures.has(X86.tsxldtrk),
    X86.rdrnd -> CpuFeatures.has(X86.rdrnd),
    X86.rdseed -> CpuFeatures.has(X86.rdseed),
    X86.cldemote -> CpuFeatures.has(X86.cldemote),
    X86.clflushopt -> CpuFeatures.has(X86.clflushopt),
    X86.clwb -> CpuFeatures.has(X86.clwb),
    X86.clzero -> CpuFeatures.has(X86.clzero),
    X86.movdiri -> CpuFeatures.has(X86.movdiri),
    X86.movdir64b -> CpuFeatures.has(X86.movdir64b),
    X86.prfchw -> CpuFeatures.has(X86.prfchw),
    X86.prefetchi -> CpuFeatures.has(X86.prefetchi),
    X86.mwaitx -> CpuFeatures.has(X86.mwaitx),
    X86.waitpkg -> CpuFeatures.has(X86.waitpkg),
    X86.serialize -> CpuFeatures.has(X86.serialize),
    X86.rdpid -> CpuFeatures.has(X86.rdpid),
    X86.rdpru -> CpuFeatures.has(X86.rdpru),
    X86.xsave -> CpuFeatures.has(X86.xsave),
    X86.xsavec -> CpuFeatures.has(X86.xsavec),
    X86.xsaveopt -> CpuFeatures.has(X86.xsaveopt)
  )

  private val aarch64 = Map(
    AArch64.aes -> CpuFeatures.has(AArch64.aes),
    AArch64.sha2 -> CpuFeatures.has(AArch64.sha2),
    AArch64.sha3 -> CpuFeatures.has(AArch64.sha3),
    AArch64.sm4 -> CpuFeatures.has(AArch64.sm4),
    AArch64.crc -> CpuFeatures.has(AArch64.crc),
    AArch64.rdm -> CpuFeatures.has(AArch64.rdm),
    AArch64.dotprod -> CpuFeatures.has(AArch64.dotprod),
    AArch64.i8mm -> CpuFeatures.has(AArch64.i8mm),
    AArch64.bf16 -> CpuFeatures.has(AArch64.bf16),
    AArch64.fullfp16 -> CpuFeatures.has(AArch64.fullfp16),
    AArch64.fp16fml -> CpuFeatures.has(AArch64.fp16fml),
    AArch64.complxnum -> CpuFeatures.has(AArch64.complxnum),
    AArch64.jsconv -> CpuFeatures.has(AArch64.jsconv),
    AArch64.fptoint -> CpuFeatures.has(AArch64.fptoint),
    AArch64.sve -> CpuFeatures.has(AArch64.sve),
    AArch64.f32mm -> CpuFeatures.has(AArch64.f32mm),
    AArch64.f64mm -> CpuFeatures.has(AArch64.f64mm),
    AArch64.sve2 -> CpuFeatures.has(AArch64.sve2),
    AArch64.sve2Aes -> CpuFeatures.has(AArch64.sve2Aes),
    AArch64.sve2Bitperm -> CpuFeatures.has(AArch64.sve2Bitperm),
    AArch64.sve2Sha3 -> CpuFeatures.has(AArch64.sve2Sha3),
    AArch64.sve2Sm4 -> CpuFeatures.has(AArch64.sve2Sm4),
    AArch64.sme -> CpuFeatures.has(AArch64.sme),
    AArch64.smeF64f64 -> CpuFeatures.has(AArch64.smeF64f64),
    AArch64.smeI16i64 -> CpuFeatures.has(AArch64.smeI16i64),
    AArch64.sme2 -> CpuFeatures.has(AArch64.sme2),
    AArch64.lse -> CpuFeatures.has(AArch64.lse),
    AArch64.lse2 -> CpuFeatures.has(AArch64.lse2),
    AArch64.rcpc -> CpuFeatures.has(AArch64.rcpc),
    AArch64.rcpcImmo -> CpuFeatures.has(AArch64.rcpcImmo),
    AArch64.mops -> CpuFeatures.has(AArch64.mops),
    AArch64.cssc -> CpuFeatures.has(AArch64.cssc),
    AArch64.flagm -> CpuFeatures.has(AArch64.flagm),
    AArch64.altnzcv -> CpuFeatures.has(AArch64.altnzcv),
    AArch64.rand -> CpuFeatures.has(AArch64.rand),
    AArch64.ccpp -> CpuFeatures.has(AArch64.ccpp),
    AArch64.ccdp -> CpuFeatures.has(AArch64.ccdp),
    AArch64.pauth -> CpuFeatures.has(AArch64.pauth),
    AArch64.bti -> CpuFeatures.has(AArch64.bti),
    AArch64.mte -> CpuFeatures.has(AArch64.mte),
    AArch64.dit -> CpuFeatures.has(AArch64.dit),
    AArch64.sb -> CpuFeatures.has(AArch64.sb),
    AArch64.wfxt -> CpuFeatures.has(AArch64.wfxt)
  )

  private val riscv = Map(
    RiscV.v -> CpuFeatures.has(RiscV.v),
    RiscV.zvl256b -> CpuFeatures.has(RiscV.zvl256b),
    RiscV.zvl512b -> CpuFeatures.has(RiscV.zvl512b),
    RiscV.zvfh -> CpuFeatures.has(RiscV.zvfh),
    RiscV.zvbb -> CpuFeatures.has(RiscV.zvbb),
    RiscV.zvkb -> CpuFeatures.has(RiscV.zvkb),
    RiscV.zvbc -> CpuFeatures.has(RiscV.zvbc),
    RiscV.zvkg -> CpuFeatures.has(RiscV.zvkg),
    RiscV.zvkned -> CpuFeatures.has(RiscV.zvkned),
    RiscV.zvknha -> CpuFeatures.has(RiscV.zvknha),
    RiscV.zvknhb -> CpuFeatures.has(RiscV.zvknhb),
    RiscV.zvksed -> CpuFeatures.has(RiscV.zvksed),
    RiscV.zvksh -> CpuFeatures.has(RiscV.zvksh),
    RiscV.zba -> CpuFeatures.has(RiscV.zba),
    RiscV.zbb -> CpuFeatures.has(RiscV.zbb),
    RiscV.zbs -> CpuFeatures.has(RiscV.zbs),
    RiscV.zbc -> CpuFeatures.has(RiscV.zbc),
    RiscV.zbkb -> CpuFeatures.has(RiscV.zbkb),
    RiscV.zbkc -> CpuFeatures.has(RiscV.zbkc),
    RiscV.zbkx -> CpuFeatures.has(RiscV.zbkx),
    RiscV.zicond -> CpuFeatures.has(RiscV.zicond),
    RiscV.zknd -> CpuFeatures.has(RiscV.zknd),
    RiscV.zkne -> CpuFeatures.has(RiscV.zkne),
    RiscV.zknh -> CpuFeatures.has(RiscV.zknh),
    RiscV.zksed -> CpuFeatures.has(RiscV.zksed),
    RiscV.zksh -> CpuFeatures.has(RiscV.zksh),
    RiscV.zfh -> CpuFeatures.has(RiscV.zfh),
    RiscV.zfhmin -> CpuFeatures.has(RiscV.zfhmin),
    RiscV.zfa -> CpuFeatures.has(RiscV.zfa)
  )

  @Test def featuresOfOtherArchitectures(): Unit = {
    if (!isX86) assertFalse(x86.toString, x86.exists(_._2))
    if (!isAArch64) assertFalse(aarch64.toString, aarch64.exists(_._2))
    if (!isRiscV) assertFalse(riscv.toString, riscv.exists(_._2))
  }

  /** Combines features that are known at link time with detected ones, on CPUs
   *  that have all, some or none of them.
   */
  @Test def combinedFeatures(): Unit = {
    def check(result: Boolean, features: Boolean*): Unit =
      assertEquals(s"$x86 $aarch64 $riscv", features.forall(identity), result)
    import CpuFeatures.hasAllOf
    check(hasAllOf(X86.sse2), x86(X86.sse2))
    check(hasAllOf(X86.avx2, X86.fma), x86(X86.avx2), x86(X86.fma))
    check(
      hasAllOf(X86.sse2, X86.avx2, X86.avx512f, X86.avx512bw),
      x86(X86.sse2),
      x86(X86.avx2),
      x86(X86.avx512f),
      x86(X86.avx512bw)
    )
    check(hasAllOf(X86.avx2, X86.xop), x86(X86.avx2), x86(X86.xop))
    check(
      hasAllOf(AArch64.crc, AArch64.lse),
      aarch64(AArch64.crc),
      aarch64(AArch64.lse)
    )
    check(
      hasAllOf(AArch64.crc, AArch64.sve2),
      aarch64(AArch64.crc),
      aarch64(AArch64.sve2)
    )
    check(
      hasAllOf(RiscV.v, RiscV.zvl256b),
      riscv(RiscV.v),
      riscv(RiscV.zvl256b)
    )
    check(hasAllOf(RiscV.zba, RiscV.v), riscv(RiscV.zba), riscv(RiscV.v))
    check(hasAllOf(X86.sse2, AArch64.crc), false)
  }

  @Test def impliedFeatures(): Unit = {
    def implies(feature: Boolean, implied: Boolean*): Unit =
      if (feature) assertFalse(s"$x86 $aarch64 $riscv", implied.contains(false))
    implies(x86(X86.ssse3), x86(X86.sse3))
    implies(x86(X86.sse41), x86(X86.ssse3))
    implies(x86(X86.sse42), x86(X86.sse41))
    implies(x86(X86.avx), x86(X86.sse42))
    implies(x86(X86.avx2), x86(X86.avx))
    implies(x86(X86.fma), x86(X86.avx))
    implies(x86(X86.f16c), x86(X86.avx))
    implies(x86(X86.avx512f), x86(X86.avx2), x86(X86.fma), x86(X86.f16c))
    implies(x86(X86.avx512vbmi), x86(X86.avx512bw))
    implies(aarch64(AArch64.sha3), aarch64(AArch64.sha2))
    implies(aarch64(AArch64.sve2), aarch64(AArch64.sve))
    implies(riscv(RiscV.zvl512b), riscv(RiscV.zvl256b))
    implies(riscv(RiscV.zvbb), riscv(RiscV.zvkb))
    implies(riscv(RiscV.zvknhb), riscv(RiscV.v))
    // Programs can't use any of them without vectors
    riscv.foreach {
      case (name, value) =>
        if (name.startsWith("riscv.zv")) implies(value, riscv(RiscV.v))
    }
  }

  /** The user mode of QEMU emulates the CPU described by a variable, for
   *  example `QEMU_CPU=rv64,v=true,vlen=256`.
   */
  @Test def sameAsInQemu(): Unit = if (isRiscV) {
    val options = sys.env
      .getOrElse("QEMU_CPU", "")
      .split(',')
      .map(_.split('='))
      .collect { case Array(key, value) => key -> value }
      .toMap
    assumeTrue("QEMU_CPU does not tell about vectors", options.contains("v"))
    val hasVectors = options("v") == "true"
    val bits = if (hasVectors) options.get("vlen").fold(128)(_.toInt) else 0
    assertSame(
      riscv,
      Map(
        RiscV.v -> hasVectors,
        RiscV.zvl256b -> (bits >= 256),
        RiscV.zvl512b -> (bits >= 512)
      )
    )
  }

  /** @param reported
   *    what the operating system tells about some of the features
   */
  private def assertSame(
      features: Map[String, Boolean],
      reported: Map[String, Boolean]
  ): Unit = {
    assumeTrue("the system does not list features", reported.nonEmpty)
    reported.foreach {
      case (name, value) => assertEquals(name, value, features(name))
    }
  }

  @Test def sameAsInProcCpuinfo(): Unit = if (isLinux) {
    def flags(key: String): Set[String] =
      Source
        .fromFile("/proc/cpuinfo")
        .getLines()
        .find(_.takeWhile(_ != ':').trim == key)
        .toSeq
        .flatMap(_.dropWhile(_ != ':').drop(1).trim.split("\\s+"))
        .toSet
    def reported(listed: Set[String], names: Map[String, Seq[String]]) =
      if (listed.isEmpty) Map.empty[String, Boolean]
      else names.map { case (name, flags) => name -> flags.forall(listed) }

    if (isX86)
      assertSame(
        x86,
        reported(
          flags("flags"),
          Map(
            X86.sse -> Seq("sse"),
            X86.sse2 -> Seq("sse2"),
            X86.sse3 -> Seq("pni"),
            X86.ssse3 -> Seq("ssse3"),
            X86.sse41 -> Seq("sse4_1"),
            X86.sse42 -> Seq("sse4_2"),
            X86.crc32 -> Seq("sse4_2"),
            X86.aes -> Seq("aes"),
            X86.pclmul -> Seq("pclmulqdq"),
            X86.sha -> Seq("sha_ni"),
            X86.gfni -> Seq("gfni"),
            X86.avx -> Seq("avx"),
            X86.avx2 -> Seq("avx2"),
            X86.fma -> Seq("fma"),
            X86.f16c -> Seq("f16c"),
            X86.vaes -> Seq("vaes"),
            X86.vpclmulqdq -> Seq("vpclmulqdq"),
            X86.avxvnni -> Seq("avx_vnni"),
            X86.avx512f -> Seq("avx512f"),
            X86.avx512cd -> Seq("avx512cd"),
            X86.avx512bw -> Seq("avx512bw"),
            X86.avx512dq -> Seq("avx512dq"),
            X86.avx512vl -> Seq("avx512vl"),
            X86.avx512ifma -> Seq("avx512ifma"),
            X86.avx512vbmi -> Seq("avx512vbmi"),
            X86.avx512vbmi2 -> Seq("avx512_vbmi2"),
            X86.avx512vnni -> Seq("avx512_vnni"),
            X86.avx512bitalg -> Seq("avx512_bitalg"),
            X86.avx512vpopcntdq -> Seq("avx512_vpopcntdq"),
            X86.avx512vp2intersect -> Seq("avx512_vp2intersect"),
            X86.avx512bf16 -> Seq("avx512_bf16"),
            X86.avx512fp16 -> Seq("avx512_fp16"),
            X86.popcnt -> Seq("popcnt"),
            X86.lzcnt -> Seq("abm"),
            X86.bmi -> Seq("bmi1"),
            X86.bmi2 -> Seq("bmi2"),
            X86.adx -> Seq("adx"),
            X86.movbe -> Seq("movbe"),
            X86.sahf -> Seq("lahf_lm"),
            X86.cx16 -> Seq("cx16"),
            X86.clflushopt -> Seq("clflushopt"),
            X86.clwb -> Seq("clwb")
          )
        )
      )
    else if (isAArch64)
      assertSame(
        aarch64,
        reported(
          flags("Features"),
          Map(
            AArch64.aes -> Seq("aes", "pmull"),
            AArch64.sha2 -> Seq("sha1", "sha2"),
            AArch64.sha3 -> Seq("sha3", "sha512"),
            AArch64.sm4 -> Seq("sm3", "sm4"),
            AArch64.crc -> Seq("crc32"),
            AArch64.rdm -> Seq("asimdrdm"),
            AArch64.dotprod -> Seq("asimddp"),
            AArch64.i8mm -> Seq("i8mm"),
            AArch64.bf16 -> Seq("bf16"),
            AArch64.fullfp16 -> Seq("fphp", "asimdhp"),
            AArch64.fp16fml -> Seq("asimdfhm"),
            AArch64.complxnum -> Seq("fcma"),
            AArch64.jsconv -> Seq("jscvt"),
            AArch64.fptoint -> Seq("frint"),
            AArch64.sve -> Seq("sve"),
            AArch64.sve2 -> Seq("sve2"),
            AArch64.lse -> Seq("atomics"),
            AArch64.lse2 -> Seq("uscat"),
            AArch64.rcpc -> Seq("lrcpc"),
            AArch64.rcpcImmo -> Seq("ilrcpc"),
            AArch64.flagm -> Seq("flagm"),
            AArch64.altnzcv -> Seq("flagm2"),
            AArch64.rand -> Seq("rng"),
            AArch64.ccpp -> Seq("dcpop"),
            AArch64.ccdp -> Seq("dcpodp"),
            AArch64.dit -> Seq("dit"),
            AArch64.sb -> Seq("sb")
          )
        )
      )
  }

  @Test def sameAsInSysctl(): Unit = if (isMac) {
    def reported(names: Map[String, Seq[String]]) = {
      val keys = names.toSeq.flatMap(_._2).distinct.map("hw.optional." + _)
      // Otherwise a program translated by Rosetta starts it for Arm
      val arch = if (isX86) "-x86_64" else "-arm64"
      val command = Seq("/usr/bin/arch", arch, "/usr/sbin/sysctl") ++ keys
      val process = new ProcessBuilder(command: _*)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
      val values = Source
        .fromInputStream(process.getInputStream())
        .getLines()
        .map(_.stripPrefix("hw.optional.").split(": "))
        .collect { case Array(key, value) => key -> (value == "1") }
        .toMap
      process.waitFor()
      names.collect {
        case (name, keys) if keys.forall(values.contains) =>
          name -> keys.forall(values)
      }
    }

    if (isX86)
      assertSame(
        x86,
        reported(
          Map(
            X86.sse3 -> Seq("sse3"),
            X86.ssse3 -> Seq("supplementalsse3"),
            X86.sse41 -> Seq("sse4_1"),
            X86.sse42 -> Seq("sse4_2"),
            X86.avx -> Seq("avx1_0"),
            X86.avx2 -> Seq("avx2_0"),
            X86.bmi -> Seq("bmi1"),
            X86.bmi2 -> Seq("bmi2")
          )
        )
      )
    else {
      def arm(names: String*) = names.map("arm.FEAT_" + _)
      assertSame(
        aarch64,
        reported(
          Map(
            AArch64.aes -> arm("AES", "PMULL"),
            AArch64.sha2 -> arm("SHA1", "SHA256"),
            AArch64.sha3 -> arm("SHA3", "SHA512"),
            AArch64.crc -> arm("CRC32"),
            AArch64.rdm -> arm("RDM"),
            AArch64.dotprod -> arm("DotProd"),
            AArch64.i8mm -> arm("I8MM"),
            AArch64.bf16 -> arm("BF16"),
            AArch64.fullfp16 -> arm("FP16"),
            AArch64.fp16fml -> arm("FHM"),
            AArch64.complxnum -> arm("FCMA"),
            AArch64.jsconv -> arm("JSCVT"),
            AArch64.fptoint -> arm("FRINTTS"),
            AArch64.sme -> arm("SME"),
            AArch64.smeF64f64 -> arm("SME_F64F64"),
            AArch64.smeI16i64 -> arm("SME_I16I64"),
            AArch64.sme2 -> arm("SME2"),
            AArch64.lse -> arm("LSE"),
            AArch64.lse2 -> arm("LSE2"),
            AArch64.rcpc -> arm("LRCPC"),
            AArch64.rcpcImmo -> arm("LRCPC2"),
            AArch64.cssc -> arm("CSSC"),
            AArch64.flagm -> arm("FlagM"),
            AArch64.altnzcv -> arm("FlagM2"),
            AArch64.ccpp -> arm("DPB"),
            AArch64.ccdp -> arm("DPB2"),
            AArch64.pauth -> arm("PAuth"),
            AArch64.bti -> arm("BTI"),
            AArch64.mte -> arm("MTE2"),
            AArch64.dit -> arm("DIT"),
            AArch64.sb -> arm("SB"),
            AArch64.wfxt -> arm("WFxT")
          )
        )
      )
    }
  }

  @Test def guardsInstructionsOfTheCpu(): Unit = {
    val values = Seq(0, 1, -1, 0x12345678)
    values.foreach { value =>
      assertEquals(crc32cPortable(-1, value), crc32c(-1, value))
    }
  }
}

object CpuFeaturesTest {
  private def isX86: Boolean = target.arch == "x86_64" || target.arch == "i386"
  private def isAArch64: Boolean = target.arch == "aarch64"
  private def isRiscV: Boolean =
    target.arch == "riscv64" || target.arch == "riscv32"

  @extern private object Intrinsics {
    @name("llvm.aarch64.crc32cw")
    def armCrc32c(crc: Int, data: Int): Int = extern
    @name("llvm.x86.sse42.crc32.32.32")
    def x86Crc32c(crc: Int, data: Int): Int = extern
  }

  @targetFeatures(AArch64.crc)
  private def crc32cArm(crc: Int, data: Int): Int =
    Intrinsics.armCrc32c(crc, data)

  @targetFeatures(X86.crc32)
  private def crc32cX86(crc: Int, data: Int): Int =
    Intrinsics.x86Crc32c(crc, data)

  private def crc32cPortable(crc: Int, data: Int): Int =
    (0 until 32).foldLeft(crc ^ data) { (crc, _) =>
      (crc >>> 1) ^ (if ((crc & 1) != 0) 0x82f63b78 else 0)
    }

  /** Intrinsics of other architectures do not compile, they can't be linked */
  private def crc32c(crc: Int, data: Int): Int =
    if (CpuFeatures.has(AArch64.crc)) crc32cArm(crc, data)
    else if (CpuFeatures.has(X86.crc32)) crc32cX86(crc, data)
    else crc32cPortable(crc, data)
}
