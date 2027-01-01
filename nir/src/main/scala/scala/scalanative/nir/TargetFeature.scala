package scala.scalanative
package nir

import scala.scalanative.annotation.{TargetFeature => Name}

/** Features of CPUs, by names with the architecture as a prefix, e.g.
 *  `x86.sse4.1`, the rest is LLVM's name.
 */
private[scalanative] object TargetFeature {

  sealed abstract class Architecture(val prefix: String) {

    /** Features that programs can check for, see
     *  `scala.scalanative.meta.CpuFeatures`.
     */
    def detections: Map[String, Detection]
  }

  /** How to tell from the result of `scalanative_detectCpuFeatures`, an array
   *  of 32-bit words, that a CPU has a feature. The words are as the CPU or the
   *  operating system reports them, see cpuFeatures.c.
   *
   *  @param word
   *    index of the word with the feature
   *  @param mask
   *    bits that have to be set in the word
   *  @param osState
   *    bits that have to be set in the first word, the state of the CPU that
   *    the operating system preserves
   */
  final case class Detection(word: Int, mask: Int, osState: Int) {
    def needsOsState(mask: Int): Detection = copy(osState = mask)
  }

  private final class Word(index: Int) {
    def apply(bits: Int*): Detection =
      Detection(index, bits.map(1 << _).reduce(_ | _), osState = 0)
  }

  /** Both 32-bit and 64-bit. Numbers of bits come from the documentation of
   *  CPUID.
   */
  case object X86 extends Architecture("x86") {
    // Registers, the same order as in cpuFeatures.c
    private val Leaf1Ecx = new Word(1)
    private val Leaf1Edx = new Word(2)
    private val Leaf7Ebx = new Word(3)
    private val Leaf7Ecx = new Word(4)
    private val Leaf7Edx = new Word(5)
    private val Leaf7Sub1Eax = new Word(6)
    private val Leaf7Sub1Edx = new Word(7)
    private val Leaf13Sub1Eax = new Word(8)
    private val Extended1Ecx = new Word(9)
    private val Extended8Ebx = new Word(10)

    // Bits of XCR0
    private final val Xsave = 0x1
    private final val Avx = 0x6 // XMM, YMM
    private final val Avx512 = 0xe6 // and opmask, ZMM

    import Name.X86._
    val detections: Map[String, Detection] = Map(
      cx8 -> Leaf1Edx(8),
      cmov -> Leaf1Edx(15),
      mmx -> Leaf1Edx(23),
      fxsr -> Leaf1Edx(24),
      sse -> Leaf1Edx(25),
      sse2 -> Leaf1Edx(26),
      sse3 -> Leaf1Ecx(0),
      pclmul -> Leaf1Ecx(1),
      ssse3 -> Leaf1Ecx(9),
      fma -> Leaf1Ecx(12).needsOsState(Avx),
      cx16 -> Leaf1Ecx(13),
      sse41 -> Leaf1Ecx(19),
      sse42 -> Leaf1Ecx(20),
      crc32 -> Leaf1Ecx(20), // came with SSE4.2
      movbe -> Leaf1Ecx(22),
      popcnt -> Leaf1Ecx(23),
      aes -> Leaf1Ecx(25),
      xsave -> Leaf1Ecx(26).needsOsState(Xsave),
      avx -> Leaf1Ecx(28).needsOsState(Avx),
      f16c -> Leaf1Ecx(29).needsOsState(Avx),
      rdrnd -> Leaf1Ecx(30),
      bmi -> Leaf7Ebx(3),
      avx2 -> Leaf7Ebx(5).needsOsState(Avx),
      bmi2 -> Leaf7Ebx(8),
      rtm -> Leaf7Ebx(11),
      avx512f -> Leaf7Ebx(16).needsOsState(Avx512),
      avx512dq -> Leaf7Ebx(17).needsOsState(Avx512),
      rdseed -> Leaf7Ebx(18),
      adx -> Leaf7Ebx(19),
      avx512ifma -> Leaf7Ebx(21).needsOsState(Avx512),
      clflushopt -> Leaf7Ebx(23),
      clwb -> Leaf7Ebx(24),
      avx512cd -> Leaf7Ebx(28).needsOsState(Avx512),
      sha -> Leaf7Ebx(29),
      avx512bw -> Leaf7Ebx(30).needsOsState(Avx512),
      avx512vl -> Leaf7Ebx(31).needsOsState(Avx512),
      avx512vbmi -> Leaf7Ecx(1).needsOsState(Avx512),
      waitpkg -> Leaf7Ecx(5),
      avx512vbmi2 -> Leaf7Ecx(6).needsOsState(Avx512),
      gfni -> Leaf7Ecx(8),
      vaes -> Leaf7Ecx(9).needsOsState(Avx),
      vpclmulqdq -> Leaf7Ecx(10).needsOsState(Avx),
      avx512vnni -> Leaf7Ecx(11).needsOsState(Avx512),
      avx512bitalg -> Leaf7Ecx(12).needsOsState(Avx512),
      avx512vpopcntdq -> Leaf7Ecx(14).needsOsState(Avx512),
      rdpid -> Leaf7Ecx(22),
      cldemote -> Leaf7Ecx(25),
      movdiri -> Leaf7Ecx(27),
      movdir64b -> Leaf7Ecx(28),
      avx512vp2intersect -> Leaf7Edx(8).needsOsState(Avx512),
      serialize -> Leaf7Edx(14),
      tsxldtrk -> Leaf7Edx(16),
      avx512fp16 -> Leaf7Edx(23).needsOsState(Avx512),
      sha512 -> Leaf7Sub1Eax(0).needsOsState(Avx),
      sm3 -> Leaf7Sub1Eax(1).needsOsState(Avx),
      sm4 -> Leaf7Sub1Eax(2).needsOsState(Avx),
      avxvnni -> Leaf7Sub1Eax(4).needsOsState(Avx),
      avx512bf16 -> Leaf7Sub1Eax(5).needsOsState(Avx512),
      cmpccxadd -> Leaf7Sub1Eax(7),
      avxifma -> Leaf7Sub1Eax(23).needsOsState(Avx),
      avxvnniint8 -> Leaf7Sub1Edx(4).needsOsState(Avx),
      avxneconvert -> Leaf7Sub1Edx(5).needsOsState(Avx),
      avxvnniint16 -> Leaf7Sub1Edx(10).needsOsState(Avx),
      prefetchi -> Leaf7Sub1Edx(14),
      xsaveopt -> Leaf13Sub1Eax(0).needsOsState(Xsave),
      xsavec -> Leaf13Sub1Eax(1).needsOsState(Xsave),
      sahf -> Extended1Ecx(0),
      lzcnt -> Extended1Ecx(5),
      sse4a -> Extended1Ecx(6),
      prfchw -> Extended1Ecx(8),
      xop -> Extended1Ecx(11).needsOsState(Avx),
      fma4 -> Extended1Ecx(16).needsOsState(Avx),
      tbm -> Extended1Ecx(21),
      mwaitx -> Extended1Ecx(29),
      clzero -> Extended8Ebx(0),
      rdpru -> Extended8Ebx(4)
    )
  }

  /** Numbers of bits are the ones that Linux and BSDs use for AT_HWCAP and
   *  AT_HWCAP2.
   */
  case object AArch64 extends Architecture("aarch64") {
    // The same order as in cpuFeatures.c
    private val HwcapLow = new Word(1)
    private val Hwcap2Low = new Word(3)
    private val Hwcap2High = new Word(4)

    import Name.AArch64._
    val detections: Map[String, Detection] = Map(
      aes -> HwcapLow(3, 4), // AES, PMULL
      sha2 -> HwcapLow(5, 6), // SHA1, SHA2
      crc -> HwcapLow(7),
      lse -> HwcapLow(8),
      fullfp16 -> HwcapLow(9, 10), // scalars, vectors
      rdm -> HwcapLow(12),
      jsconv -> HwcapLow(13),
      complxnum -> HwcapLow(14),
      rcpc -> HwcapLow(15),
      ccpp -> HwcapLow(16),
      sha3 -> HwcapLow(17, 21), // SHA3, SHA512
      sm4 -> HwcapLow(18, 19), // SM3, SM4
      dotprod -> HwcapLow(20),
      sve -> HwcapLow(22),
      fp16fml -> HwcapLow(23),
      dit -> HwcapLow(24),
      lse2 -> HwcapLow(25),
      rcpcImmo -> HwcapLow(26),
      flagm -> HwcapLow(27),
      sb -> HwcapLow(29),
      pauth -> HwcapLow(30, 31), // addresses, generic
      ccdp -> Hwcap2Low(0),
      sve2 -> Hwcap2Low(1),
      sve2Aes -> Hwcap2Low(2, 3), // AES, PMULL
      sve2Bitperm -> Hwcap2Low(4),
      sve2Sha3 -> Hwcap2Low(5),
      sve2Sm4 -> Hwcap2Low(6),
      altnzcv -> Hwcap2Low(7),
      fptoint -> Hwcap2Low(8),
      f32mm -> Hwcap2Low(10),
      f64mm -> Hwcap2Low(11),
      i8mm -> Hwcap2Low(13),
      bf16 -> Hwcap2Low(14),
      rand -> Hwcap2Low(16),
      bti -> Hwcap2Low(17),
      mte -> Hwcap2Low(18),
      sme -> Hwcap2Low(23),
      smeI16i64 -> Hwcap2Low(24),
      smeF64f64 -> Hwcap2Low(25),
      wfxt -> Hwcap2Low(31),
      cssc -> Hwcap2High(2),
      sme2 -> Hwcap2High(5),
      mops -> Hwcap2High(11)
    )
  }

  /** Both 32-bit and 64-bit. Numbers of bits are the ones of the key IMA_EXT_0
   *  of riscv_hwprobe in Linux.
   */
  case object RiscV extends Architecture("riscv") {
    // The same order as in cpuFeatures.c
    private val ExtensionsLow = new Word(1)
    private val ExtensionsHigh = new Word(2)
    // 2 * VLEN - 1, so the bit N is set if registers have at least N bits
    private val VectorBits = new Word(3)

    // Programs can use vectors
    private final val Vectors = 0x1

    import Name.RiscV._
    val detections: Map[String, Detection] = Map(
      v -> ExtensionsLow(2).needsOsState(Vectors),
      zba -> ExtensionsLow(3),
      zbb -> ExtensionsLow(4),
      zbs -> ExtensionsLow(5),
      zbc -> ExtensionsLow(7),
      zbkb -> ExtensionsLow(8),
      zbkc -> ExtensionsLow(9),
      zbkx -> ExtensionsLow(10),
      zknd -> ExtensionsLow(11),
      zkne -> ExtensionsLow(12),
      zknh -> ExtensionsLow(13),
      zksed -> ExtensionsLow(14),
      zksh -> ExtensionsLow(15),
      zvbb -> ExtensionsLow(17).needsOsState(Vectors),
      zvbc -> ExtensionsLow(18).needsOsState(Vectors),
      zvkb -> ExtensionsLow(19).needsOsState(Vectors),
      zvkg -> ExtensionsLow(20).needsOsState(Vectors),
      zvkned -> ExtensionsLow(21).needsOsState(Vectors),
      zvknha -> ExtensionsLow(22).needsOsState(Vectors),
      zvknhb -> ExtensionsLow(23).needsOsState(Vectors),
      zvksed -> ExtensionsLow(24).needsOsState(Vectors),
      zvksh -> ExtensionsLow(25).needsOsState(Vectors),
      zfh -> ExtensionsLow(27),
      zfhmin -> ExtensionsLow(28),
      zvfh -> ExtensionsLow(30).needsOsState(Vectors),
      zfa -> ExtensionsHigh(0),
      zicond -> ExtensionsHigh(3),
      zvl256b -> VectorBits(8).needsOsState(Vectors),
      zvl512b -> VectorBits(9).needsOsState(Vectors)
    )
  }

  final val Architectures: Seq[Architecture] = Seq(X86, AArch64, RiscV)

  /** Matches names with a prefix of a known architecture. LLVM names can have
   *  dots too, `sse4.1` has no prefix.
   */
  object Prefixed {
    def unapply(name: String): Option[(Architecture, String)] =
      name.split("\\.", 2) match {
        case Array(prefix, feature) =>
          Architectures.find(_.prefix == prefix).map(_ -> feature)
        case _ => None
      }
  }

  /** Matches names of features that can be checked for. */
  object Checkable {
    def unapply(name: String): Option[(Architecture, String, Detection)] =
      for {
        (arch, feature) <- Prefixed.unapply(name)
        detection <- arch.detections.get(name)
      } yield (arch, feature, detection)
  }

  /** Link-time properties generated by the plugins for a check of a CPU
   *  feature.
   */
  object LinktimeProperty {
    private final val Prefix = "scala.scalanative.meta.linktimeinfo.cpuFeatures"

    /** Whether CPUs of the target have the feature: [[Always]], [[Never]] or
     *  [[Unknown]].
     */
    object Presence extends Property("presence") {
      final val Always = "always"
      final val Never = "never"
      final val Unknown = "unknown"
    }

    /** Arguments of `CpuFeatures.isDetected` */
    object Word extends DetectionProperty("word", _.word)
    object Mask extends DetectionProperty("mask", _.mask)
    object OsState extends DetectionProperty("osState", _.osState)
    val Detections: Seq[DetectionProperty] = Seq(Word, Mask, OsState)

    sealed abstract class Property(kind: String) {
      private val prefix = s"$Prefix.$kind."
      def apply(feature: String): String = prefix + feature
      def unapply(property: String): Option[String] =
        if (property.startsWith(prefix)) Some(property.stripPrefix(prefix))
        else None
    }

    sealed abstract class DetectionProperty(
        kind: String,
        val valueOf: Detection => Int
    ) extends Property(kind)

    private val All: Seq[Property] = Presence +: Detections

    /** Matches names of the properties, with the feature. */
    def unapply(name: String): Option[(Property, String)] =
      All.flatMap(kind => kind.unapply(name).map(kind -> _)).headOption
  }
}
