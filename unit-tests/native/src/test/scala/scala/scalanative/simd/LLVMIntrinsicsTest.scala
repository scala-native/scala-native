package scala.scalanative
package simd

import java.nio.charset.StandardCharsets

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.annotation.TargetFeature.{AArch64, X86 => X86Feature}
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.{CpuFeatures, LinktimeInfo}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object LLVMIntrinsicsTest {

  /** Available on every target. */
  @extern object Portable {
    @name("llvm.ctpop.v4i32")
    def countBits(v: Int32x4): Int32x4 = extern
    @name("llvm.vector.reduce.add.v4i32")
    def sum(v: Int32x4): Int = extern
    @name("llvm.fma.v2f64")
    def fma(a: Float64x2, b: Float64x2, c: Float64x2): Float64x2 = extern
    @name("llvm.uadd.sat.v8i8")
    def addSaturated(a: UInt8x8, b: UInt8x8): UInt8x8 = extern
  }

  /** A part of SSE2, which every x86-64 CPU has. */
  @extern object X86 {
    @name("llvm.x86.sse2.pmadd.wd")
    def multiplyAndAddPairs(a: Int16x8, b: Int16x8): Int32x4 = extern

    // Not every x86-64 CPU has these
    @name("llvm.x86.avx2.psad.bw")
    def sumOfDifferences(a: UInt8x32, b: UInt8x32): Int64x4 = extern
    @name("llvm.x86.avx512.psad.bw.512")
    def sumOfDifferences(a: UInt8x64, b: UInt8x64): Int64x8 = extern
  }

  @extern object Arm {

    /** A part of NEON, which every AArch64 CPU has. */
    @name("llvm.aarch64.neon.umull.v8i16")
    def multiplyWidening(a: UInt8x8, b: UInt8x8): UInt16x8 = extern

    // Not every AArch64 CPU has these
    @name("llvm.aarch64.crypto.sha256h")
    def sha256h(abcd: Int32x4, efgh: Int32x4, wk: Int32x4): Int32x4 = extern
    @name("llvm.aarch64.crypto.sha256h2")
    def sha256h2(efgh: Int32x4, abcd: Int32x4, wk: Int32x4): Int32x4 = extern
    @name("llvm.aarch64.crypto.sha256su0")
    def sha256su0(w0: Int32x4, w4: Int32x4): Int32x4 = extern
    @name("llvm.aarch64.crypto.sha256su1")
    def sha256su1(w0: Int32x4, w8: Int32x4, w12: Int32x4): Int32x4 = extern
  }

  // Methods with target features cannot return wide vectors

  /** Sum of unsigned bytes, the length has to be a multiple of 32. */
  @targetFeatures(X86Feature.avx2)
  def sumWithAvx2(bytes: Array[Byte]): Long = {
    var acc = Int64x4.zero
    var i = 0
    while (i < bytes.length) {
      acc = acc + X86.sumOfDifferences(UInt8x32.load(bytes, i), UInt8x32.zero)
      i += 32
    }
    val pairs = acc.low + acc.high
    pairs(0) + pairs(1)
  }

  /** The same, the length has to be a multiple of 64. */
  @targetFeatures(X86Feature.avx512f, X86Feature.avx512bw)
  def sumWithAvx512(bytes: Array[Byte]): Long = {
    var acc = Int64x8.zero
    var i = 0
    while (i < bytes.length) {
      acc = acc + X86.sumOfDifferences(UInt8x64.load(bytes, i), UInt8x64.zero)
      i += 64
    }
    val quarters = acc.low + acc.high
    val pairs = quarters.low + quarters.high
    pairs(0) + pairs(1)
  }

  /** Keeps vectors in registers of 256 bits, also when the garbage collector
   *  stops the loop.
   */
  @targetFeatures(X86Feature.avx2)
  def mixWithAvx2(values: Array[Int], rounds: Int): Unit = {
    var a = Int32x8.load(values, 0)
    var b = Int32x8.load(values, 8)
    val positive = a > Int32x8.zero
    var i = 0
    while (i < rounds) {
      a = (a ^ b) + ((a << 5) | (a >>> 27))
      b = positive.select((b + a) ^ (b >>> 3), b - a)
      i += 1
    }
    a.store(values, 0)
    b.store(values, 8)
  }

  /** The same with registers of 512 bits and one of masks. */
  @targetFeatures(X86Feature.avx512f)
  def mixWithAvx512(values: Array[Int], rounds: Int): Unit = {
    var a = Int32x16.load(values, 0)
    var b = Int32x16.load(values, 16)
    val positive = a > Int32x16.zero
    var i = 0
    while (i < rounds) {
      a = (a ^ b) + ((a << 5) | (a >>> 27))
      b = positive.select((b + a) ^ (b >>> 3), b - a)
      i += 1
    }
    a.store(values, 0)
    b.store(values, 16)
  }

  def mix(values: Array[Int], rounds: Int): Unit = {
    val lanes = values.length / 2
    for (lane <- 0 until lanes) {
      var a = values(lane)
      var b = values(lane + lanes)
      val positive = a > 0
      var i = 0
      while (i < rounds) {
        a = (a ^ b) + ((a << 5) | (a >>> 27))
        b = if (positive) (b + a) ^ (b >>> 3) else b - a
        i += 1
      }
      values(lane) = a
      values(lane + lanes) = b
    }
  }

  // format: off
  private val K = Array[Int](
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5,
    0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
    0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc,
    0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
    0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
    0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3,
    0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
    0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
    0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
  )
  // format: on

  /** Updates the state with blocks of 64 bytes, as FIPS 180-4 defines. */
  @targetFeatures(AArch64.sha2)
  def sha256Blocks(state: Array[Int], data: Array[Byte]): Unit = {
    var abcd = Int32x4.load(state, 0)
    var efgh = Int32x4.load(state, 4)
    var offset = 0
    while (offset < data.length) {
      val previousAbcd = abcd
      val previousEfgh = efgh
      var w0 = bigEndian(Int8x16.load(data, offset))
      var w4 = bigEndian(Int8x16.load(data, offset + 16))
      var w8 = bigEndian(Int8x16.load(data, offset + 32))
      var w12 = bigEndian(Int8x16.load(data, offset + 48))
      var round = 0
      while (round < 64) {
        val wk = w0 + Int32x4.load(K, round)
        val next = Arm.sha256h(abcd, efgh, wk)
        efgh = Arm.sha256h2(efgh, abcd, wk)
        abcd = next
        val w16 = Arm.sha256su1(Arm.sha256su0(w0, w4), w8, w12)
        w0 = w4
        w4 = w8
        w8 = w12
        w12 = w16
        round += 4
      }
      abcd = abcd + previousAbcd
      efgh = efgh + previousEfgh
      offset += 64
    }
    abcd.store(state, 0)
    efgh.store(state, 4)
  }

  private def bigEndian(v: Int8x16): Int32x4 =
    v.shuffle(v, 3, 2, 1, 0, 7, 6, 5, 4, 11, 10, 9, 8, 15, 14, 13, 12).asInt32x4

  def sha256(message: String): String = {
    val bytes = message.getBytes(StandardCharsets.UTF_8)
    val padded = new Array[Byte]((bytes.length + 8) / 64 * 64 + 64)
    System.arraycopy(bytes, 0, padded, 0, bytes.length)
    padded(bytes.length) = 0x80.toByte
    val bits = bytes.length * 8
    for (i <- 0 until 4)
      padded(padded.length - 1 - i) = (bits >>> (8 * i)).toByte
    val state = Array[Int](
      0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c,
      0x1f83d9ab, 0x5be0cd19
    )
    sha256Blocks(state, padded)
    state.map(word => "%08x".format(word)).mkString
  }
}

class LLVMIntrinsicsTest {
  import LLVMIntrinsicsTest._

  @Test def portable(): Unit = {
    val v = SimdTest.ints(0, 1, 0xff, -1)
    assertEquals(Int32x4(0, 1, 8, 32), Portable.countBits(v))
    assertEquals(255, Portable.sum(v))
    assertEquals(
      Float64x2(11.0, 28.0),
      Portable.fma(
        SimdTest.doubles(2, 5),
        Float64x2(3, 4),
        Float64x2(5, 8)
      )
    )
    val u = UInt8x8.splat(200.toUByte)
    assertEquals(
      UInt8x8.splat(255.toUByte).updated(0, 201.toUByte),
      Portable.addSaturated(u, u.updated(0, 1.toUByte))
    )
  }

  @Test def x86(): Unit =
    if (LinktimeInfo.target.arch == "x86_64")
      assertEquals(
        Int32x4(1 * 1 + 2 * 10, 3 + 4 * 10, 5 + 6 * 10, 7 + 8 * 10),
        X86.multiplyAndAddPairs(
          Int16x8(1, 2, 3, 4, 5, 6, 7, 8),
          Int16x8(1, 10, 1, 10, 1, 10, 1, 10)
        )
      )
    else assumeTrue("x86-64 only", false)

  @Test def neon(): Unit =
    if (LinktimeInfo.target.arch == "aarch64")
      assertEquals(
        UInt16x8.splat(40000.toUShort),
        Arm.multiplyWidening(
          UInt8x8.splat(200.toUByte),
          UInt8x8.splat(200.toUByte)
        )
      )
    else assumeTrue("AArch64 only", false)

  @Test def sha256OnAArch64(): Unit =
    if (CpuFeatures.has(AArch64.sha2)) {
      assertEquals(
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        sha256("")
      )
      assertEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        sha256("abc")
      )
      assertEquals( // two blocks
        "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
        sha256("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq")
      )
    } else assumeTrue("needs an AArch64 CPU with SHA-256", false)

  private val bytes = Array.tabulate(256)(i => (i * 7).toByte)
  private val sumOfBytes = bytes.map(_ & 0xff).sum.toLong

  @Test def avx2(): Unit =
    if (CpuFeatures.has(X86Feature.avx2))
      assertEquals(sumOfBytes, sumWithAvx2(bytes))
    else assumeTrue("needs an x86 CPU with AVX2", false)

  @Test def avx512(): Unit =
    if (CpuFeatures.has(X86Feature.avx512bw))
      assertEquals(sumOfBytes, sumWithAvx512(bytes))
    else assumeTrue("needs an x86 CPU with AVX-512", false)

  private def checkUnderGarbageCollection(
      lanes: Int
  )(mixVectors: (Array[Int], Int) => Unit): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val rounds = 100000
    def input() = Array.tabulate(2 * lanes)(i => (i - 3) * 0x1234567)
    val expected = input()
    mix(expected, rounds)
    @volatile var finished = false
    // Null until the first run ends, stays so if it throws
    @volatile var result: Array[Int] = null
    def isExpected = java.util.Arrays.equals(expected, result)
    val thread = new Thread(() =>
      while (result == null || (!finished && isExpected)) {
        val values = input()
        mixVectors(values, rounds)
        result = values
      }
    )
    thread.start()
    try {
      var collections = 0
      while (thread.isAlive() && (collections < 200 || result == null)) {
        System.gc()
        collections += 1
      }
    } finally {
      finished = true
      thread.join()
    }
    assertArrayEquals(expected, result)
  }

  @Test def garbageCollectionKeepsRegistersOfAvx2(): Unit =
    if (CpuFeatures.has(X86Feature.avx2))
      checkUnderGarbageCollection(8)(mixWithAvx2(_, _))
    else assumeTrue("needs an x86 CPU with AVX2", false)

  @Test def garbageCollectionKeepsRegistersOfAvx512(): Unit =
    if (CpuFeatures.has(X86Feature.avx512f))
      checkUnderGarbageCollection(16)(mixWithAvx512(_, _))
    else assumeTrue("needs an x86 CPU with AVX-512", false)
}
