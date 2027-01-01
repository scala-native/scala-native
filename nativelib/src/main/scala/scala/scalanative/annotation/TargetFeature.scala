package scala.scalanative
package annotation

/** Names of CPU features for [[targetFeatures]] and
 *  [[scala.scalanative.meta.CpuFeatures]]: the ones of LLVM with the
 *  architecture as a prefix.
 */
object TargetFeature {
  // This file is compiled also into the compiler plugin and tools.
  // nir.TargetFeature tells how to detect each of the features.

  /** Features of 32-bit and 64-bit x86 */
  object X86 {

    // Part of every 64-bit CPU
    final val cmov = "x86.cmov"
    final val cx8 = "x86.cx8"
    final val fxsr = "x86.fxsr"
    final val mmx = "x86.mmx"
    final val sse = "x86.sse"
    final val sse2 = "x86.sse2"

    final val sse3 = "x86.sse3"
    final val ssse3 = "x86.ssse3"
    final val sse41 = "x86.sse4.1"
    final val sse42 = "x86.sse4.2"
    final val sse4a = "x86.sse4a"

    /** CRC-32C, part of SSE4.2 that does not use vectors */
    final val crc32 = "x86.crc32"

    final val aes = "x86.aes"

    /** Carry-less multiplication */
    final val pclmul = "x86.pclmul"

    /** SHA-1 and SHA-256 */
    final val sha = "x86.sha"

    /** Arithmetic in the Galois field GF(2^8) */
    final val gfni = "x86.gfni"

    final val avx = "x86.avx"
    final val avx2 = "x86.avx2"

    /** Fused multiply-add of vectors, FMA3 */
    final val fma = "x86.fma"
    final val fma4 = "x86.fma4"
    final val xop = "x86.xop"

    /** Conversions of half-precision floating point numbers */
    final val f16c = "x86.f16c"

    /** AES of 256-bit and 512-bit vectors */
    final val vaes = "x86.vaes"

    /** Carry-less multiplication of 256-bit and 512-bit vectors */
    final val vpclmulqdq = "x86.vpclmulqdq"
    final val avxvnni = "x86.avxvnni"
    final val avxvnniint8 = "x86.avxvnniint8"
    final val avxvnniint16 = "x86.avxvnniint16"
    final val avxifma = "x86.avxifma"
    final val avxneconvert = "x86.avxneconvert"
    final val sha512 = "x86.sha512"
    final val sm3 = "x86.sm3"
    final val sm4 = "x86.sm4"

    final val avx512f = "x86.avx512f"
    final val avx512cd = "x86.avx512cd"
    final val avx512bw = "x86.avx512bw"
    final val avx512dq = "x86.avx512dq"
    final val avx512vl = "x86.avx512vl"
    final val avx512ifma = "x86.avx512ifma"
    final val avx512vbmi = "x86.avx512vbmi"
    final val avx512vbmi2 = "x86.avx512vbmi2"
    final val avx512vnni = "x86.avx512vnni"
    final val avx512bitalg = "x86.avx512bitalg"
    final val avx512vpopcntdq = "x86.avx512vpopcntdq"
    final val avx512vp2intersect = "x86.avx512vp2intersect"
    final val avx512bf16 = "x86.avx512bf16"
    final val avx512fp16 = "x86.avx512fp16"

    final val popcnt = "x86.popcnt"
    final val lzcnt = "x86.lzcnt"
    final val bmi = "x86.bmi"
    final val bmi2 = "x86.bmi2"
    final val tbm = "x86.tbm"
    final val adx = "x86.adx"
    final val movbe = "x86.movbe"
    final val sahf = "x86.sahf"

    /** CMPXCHG16B, atomic operations on 128 bits */
    final val cx16 = "x86.cx16"
    final val cmpccxadd = "x86.cmpccxadd"

    /** Transactional memory */
    final val rtm = "x86.rtm"
    final val tsxldtrk = "x86.tsxldtrk"

    /** RDRAND */
    final val rdrnd = "x86.rdrnd"
    final val rdseed = "x86.rdseed"

    final val cldemote = "x86.cldemote"
    final val clflushopt = "x86.clflushopt"
    final val clwb = "x86.clwb"
    final val clzero = "x86.clzero"
    final val movdiri = "x86.movdiri"
    final val movdir64b = "x86.movdir64b"

    /** PREFETCHW */
    final val prfchw = "x86.prfchw"
    final val prefetchi = "x86.prefetchi"
    final val mwaitx = "x86.mwaitx"
    final val waitpkg = "x86.waitpkg"
    final val serialize = "x86.serialize"
    final val rdpid = "x86.rdpid"
    final val rdpru = "x86.rdpru"
    final val xsave = "x86.xsave"
    final val xsavec = "x86.xsavec"
    final val xsaveopt = "x86.xsaveopt"
  }

  /** Features of 64-bit Arm */
  object AArch64 {

    /** AES and polynomial multiplication, PMULL */
    final val aes = "aarch64.aes"

    /** SHA-1 and SHA-256 */
    final val sha2 = "aarch64.sha2"

    /** SHA-3 and SHA-512 */
    final val sha3 = "aarch64.sha3"

    /** SM3 and SM4 */
    final val sm4 = "aarch64.sm4"

    /** CRC-32 and CRC-32C */
    final val crc = "aarch64.crc"

    /** Rounding doubling multiply-add */
    final val rdm = "aarch64.rdm"

    /** Dot product of vectors of bytes */
    final val dotprod = "aarch64.dotprod"

    /** Multiplication of matrices of bytes */
    final val i8mm = "aarch64.i8mm"
    final val bf16 = "aarch64.bf16"

    /** Arithmetic of half-precision floating point numbers */
    final val fullfp16 = "aarch64.fullfp16"
    final val fp16fml = "aarch64.fp16fml"

    /** Arithmetic of complex numbers */
    final val complxnum = "aarch64.complxnum"

    /** Conversion of floating point numbers as in JavaScript */
    final val jsconv = "aarch64.jsconv"

    /** Rounding of floating point numbers to integers */
    final val fptoint = "aarch64.fptoint"

    final val sve = "aarch64.sve"
    final val f32mm = "aarch64.f32mm"
    final val f64mm = "aarch64.f64mm"
    final val sve2 = "aarch64.sve2"
    final val sve2Aes = "aarch64.sve2-aes"
    final val sve2Bitperm = "aarch64.sve2-bitperm"
    final val sve2Sha3 = "aarch64.sve2-sha3"
    final val sve2Sm4 = "aarch64.sve2-sm4"
    final val sme = "aarch64.sme"
    final val smeF64f64 = "aarch64.sme-f64f64"
    final val smeI16i64 = "aarch64.sme-i16i64"
    final val sme2 = "aarch64.sme2"

    /** Atomic instructions, Large System Extensions */
    final val lse = "aarch64.lse"

    /** Atomic access to unaligned data and pairs of registers */
    final val lse2 = "aarch64.lse2"

    /** Loads with weaker ordering, used for acquire */
    final val rcpc = "aarch64.rcpc"
    final val rcpcImmo = "aarch64.rcpc-immo"

    /** Copying and setting of memory */
    final val mops = "aarch64.mops"

    /** Count of set bits, minimum and maximum of integers */
    final val cssc = "aarch64.cssc"

    /** Manipulation of condition flags */
    final val flagm = "aarch64.flagm"
    final val altnzcv = "aarch64.altnzcv"

    /** Random numbers */
    final val rand = "aarch64.rand"

    /** Cleaning of data caches to the point of persistence */
    final val ccpp = "aarch64.ccpp"
    final val ccdp = "aarch64.ccdp"

    /** Pointer authentication */
    final val pauth = "aarch64.pauth"

    /** Branch target identification */
    final val bti = "aarch64.bti"

    /** Memory tagging */
    final val mte = "aarch64.mte"

    /** Timing that does not depend on data */
    final val dit = "aarch64.dit"
    final val sb = "aarch64.sb"
    final val wfxt = "aarch64.wfxt"
  }

  /** Features of RISC-V, names of its extensions */
  object RiscV {

    /** Vectors, in registers of at least 128 bits */
    final val v = "riscv.v"

    /** Registers of vectors have at least 256 bits. It does not enable vectors,
     *  use it together with [[v]].
     */
    final val zvl256b = "riscv.zvl256b"

    /** Registers of vectors have at least 512 bits. It does not enable vectors,
     *  use it together with [[v]].
     */
    final val zvl512b = "riscv.zvl512b"

    /** Arithmetic of vectors of half-precision floating point numbers */
    final val zvfh = "riscv.zvfh"

    /** Manipulation of bits in vectors */
    final val zvbb = "riscv.zvbb"

    /** Subset of [[zvbb]] used by cryptography */
    final val zvkb = "riscv.zvkb"

    /** Carry-less multiplication of vectors */
    final val zvbc = "riscv.zvbc"

    /** GHASH, used by AES-GCM */
    final val zvkg = "riscv.zvkg"

    /** AES of vectors */
    final val zvkned = "riscv.zvkned"

    /** SHA-256 of vectors */
    final val zvknha = "riscv.zvknha"

    /** SHA-256 and SHA-512 of vectors */
    final val zvknhb = "riscv.zvknhb"

    /** SM4 of vectors */
    final val zvksed = "riscv.zvksed"

    /** SM3 of vectors */
    final val zvksh = "riscv.zvksh"

    /** Shifts with addition, for addresses */
    final val zba = "riscv.zba"

    /** Counts of bits, minimum and maximum, rotations */
    final val zbb = "riscv.zbb"

    /** Operations on single bits */
    final val zbs = "riscv.zbs"

    /** Carry-less multiplication */
    final val zbc = "riscv.zbc"
    final val zbkb = "riscv.zbkb"
    final val zbkc = "riscv.zbkc"
    final val zbkx = "riscv.zbkx"

    /** Conditional operations on integers */
    final val zicond = "riscv.zicond"

    /** Decryption of AES */
    final val zknd = "riscv.zknd"

    /** Encryption of AES */
    final val zkne = "riscv.zkne"

    /** SHA-256 and SHA-512 */
    final val zknh = "riscv.zknh"

    /** SM4 */
    final val zksed = "riscv.zksed"

    /** SM3 */
    final val zksh = "riscv.zksh"

    /** Arithmetic of half-precision floating point numbers */
    final val zfh = "riscv.zfh"

    /** Conversions of half-precision floating point numbers */
    final val zfhmin = "riscv.zfhmin"

    /** Additional floating point instructions, such as rounding */
    final val zfa = "riscv.zfa"
  }
}
