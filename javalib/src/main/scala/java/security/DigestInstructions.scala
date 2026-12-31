package java.security

import scala.scalanative.annotation.TargetFeature.{AArch64, X86}
import scala.scalanative.annotation.{alwaysinline, targetFeatures}
import scala.scalanative.meta.{CpuFeatures, LinktimeInfo}
import scala.scalanative.simd._
import scala.scalanative.unsafe._

/** SHA-1 and SHA-2 computed by instructions which some CPUs have for them.
 *
 *  Methods process `count` blocks of `data` starting at `offset`, which the
 *  caller has checked, and update the hash value in `state`. They return false,
 *  and do nothing, if the CPU does not have the instructions.
 *
 *  Written from the descriptions of the instructions in Arm Architecture
 *  Reference Manual and Intel SHA Extensions, and from FIPS PUB 180-4.
 */
private[security] object DigestInstructions {

  @alwaysinline def sha1(
      state: Array[Int],
      data: Array[Byte],
      offset: Int,
      count: Int
  ): Boolean =
    if (CpuFeatures.has(AArch64.sha2)) {
      OnArm.sha1(state, data, offset, count)
      true
    } else if (!LinktimeInfo.is32BitPlatform &&
        CpuFeatures.has(X86.sha) && CpuFeatures.has(X86.sse41)) {
      OnX86.sha1(state, data, offset, count)
      true
    } else false

  @alwaysinline def sha256(
      state: Array[Int],
      data: Array[Byte],
      offset: Int,
      count: Int
  ): Boolean =
    if (CpuFeatures.has(AArch64.sha2)) {
      OnArm.sha256(state, data, offset, count)
      true
    } else if (!LinktimeInfo.is32BitPlatform &&
        CpuFeatures.has(X86.sha) && CpuFeatures.has(X86.sse41)) {
      OnX86.sha256(state, data, offset, count)
      true
    } else false

  @alwaysinline def sha512(
      state: Array[Long],
      data: Array[Byte],
      offset: Int,
      count: Int
  ): Boolean =
    if (CpuFeatures.has(AArch64.sha3)) {
      OnArm.sha512(state, data, offset, count)
      true
    } else false

  // Methods take arrays, and do not keep pointers in variables, because the
  // pointers would be boxed

  @alwaysinline private def ints(p: Ptr[Byte]): Int32x4 = {
    val v = Int8x16.load(p)
    v.shuffle(v, 3, 2, 1, 0, 7, 6, 5, 4, 11, 10, 9, 8, 15, 14, 13, 12).asInt32x4
  }

  /** The Cryptographic Extension of AArch64. */
  private object OnArm {
    @extern private object Intrinsics {
      // Four rounds, the hash value is in lanes a, b, c, d and in e
      @name("llvm.aarch64.crypto.sha1c")
      def sha1c(abcd: Int32x4, e: Int, wk: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha1p")
      def sha1p(abcd: Int32x4, e: Int, wk: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha1m")
      def sha1m(abcd: Int32x4, e: Int, wk: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha1h")
      def sha1h(a: Int): Int = extern
      @name("llvm.aarch64.crypto.sha1su0")
      def sha1su0(w0: Int32x4, w4: Int32x4, w8: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha1su1")
      def sha1su1(partial: Int32x4, w12: Int32x4): Int32x4 = extern

      // Four rounds, lanes are a, b, c, d and e, f, g, h
      @name("llvm.aarch64.crypto.sha256h")
      def sha256h(abcd: Int32x4, efgh: Int32x4, wk: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha256h2")
      def sha256h2(efgh: Int32x4, abcd: Int32x4, wk: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha256su0")
      def sha256su0(w0: Int32x4, w4: Int32x4): Int32x4 = extern
      @name("llvm.aarch64.crypto.sha256su1")
      def sha256su1(partial: Int32x4, w8: Int32x4, w12: Int32x4): Int32x4 =
        extern

      // Two rounds, `sum` has h + k + w of the first one in its last lane
      @name("llvm.aarch64.crypto.sha512h")
      def sha512h(sum: Int64x2, fg: Int64x2, de: Int64x2): Int64x2 = extern
      @name("llvm.aarch64.crypto.sha512h2")
      def sha512h2(t1: Int64x2, cd: Int64x2, ab: Int64x2): Int64x2 = extern
      @name("llvm.aarch64.crypto.sha512su0")
      def sha512su0(w0: Int64x2, w2: Int64x2): Int64x2 = extern
      @name("llvm.aarch64.crypto.sha512su1")
      def sha512su1(partial: Int64x2, w14: Int64x2, w9: Int64x2): Int64x2 =
        extern
    }
    import Intrinsics._

    @alwaysinline private def longs(p: Ptr[Byte]): Int64x2 = {
      val v = Int8x16.load(p)
      v.shuffle(v, 7, 6, 5, 4, 3, 2, 1, 0, 15, 14, 13, 12, 11, 10, 9, 8)
        .asInt64x2
    }

    @targetFeatures(AArch64.sha2)
    def sha1(
        state: Array[Int],
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      var abcd = Int32x4.load(state, 0)
      var e = state(4)
      val k0 = Int32x4.splat(0x5a827999)
      val k1 = Int32x4.splat(0x6ed9eba1)
      val k2 = Int32x4.splat(0x8f1bbcdc)
      val k3 = Int32x4.splat(0xca62c1d6)
      val first = data.at(offset)
      var n = 0
      while (n < count) {
        val block = first + 64 * n
        val previousAbcd = abcd
        val previousE = e
        var w0 = ints(block)
        var w4 = ints(block + 16)
        var w8 = ints(block + 32)
        var w12 = ints(block + 48)
        // LLVM unrolls these loops, which also removes copies of w
        var i = 0
        while (i < 5) {
          val wk = w0 + k0
          val nextE = sha1h(abcd(0))
          abcd = sha1c(abcd, e, wk)
          e = nextE
          val w16 = sha1su1(sha1su0(w0, w4, w8), w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 1
        }
        while (i < 10) {
          val wk = w0 + k1
          val nextE = sha1h(abcd(0))
          abcd = sha1p(abcd, e, wk)
          e = nextE
          val w16 = sha1su1(sha1su0(w0, w4, w8), w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 1
        }
        while (i < 15) {
          val wk = w0 + k2
          val nextE = sha1h(abcd(0))
          abcd = sha1m(abcd, e, wk)
          e = nextE
          val w16 = sha1su1(sha1su0(w0, w4, w8), w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 1
        }
        while (i < 20) {
          val wk = w0 + k3
          val nextE = sha1h(abcd(0))
          abcd = sha1p(abcd, e, wk)
          e = nextE
          val w16 = sha1su1(sha1su0(w0, w4, w8), w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 1
        }
        abcd = abcd + previousAbcd
        e += previousE
        n += 1
      }
      abcd.store(state, 0)
      state(4) = e
    }

    // `rounds` is always 64, but not a constant to keep LLVM from unrolling the
    // loop: it would then copy `abcd` before each sha256h, which is 15% slower
    @targetFeatures(AArch64.sha2)
    def sha256(
        state: Array[Int],
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      val k = Digests.SHA256.K.at(0)
      val rounds = Digests.SHA256.K.length
      var abcd = Int32x4.load(state, 0)
      var efgh = Int32x4.load(state, 4)
      val first = data.at(offset)
      var n = 0
      while (n < count) {
        val block = first + 64 * n
        val previousAbcd = abcd
        val previousEfgh = efgh
        var w0 = ints(block)
        var w4 = ints(block + 16)
        var w8 = ints(block + 32)
        var w12 = ints(block + 48)
        var i = 0
        while (i < rounds) {
          val wk = w0 + Int32x4.load(k + i)
          val nextAbcd = sha256h(abcd, efgh, wk)
          efgh = sha256h2(efgh, abcd, wk)
          abcd = nextAbcd
          val w16 = sha256su1(sha256su0(w0, w4), w8, w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 4
        }
        abcd = abcd + previousAbcd
        efgh = efgh + previousEfgh
        n += 1
      }
      abcd.store(state, 0)
      efgh.store(state, 4)
    }

    @targetFeatures(AArch64.sha3)
    def sha512(
        state: Array[Long],
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      val k = Digests.SHA512.K.at(0)
      var ab = Int64x2.load(state, 0)
      var cd = Int64x2.load(state, 2)
      var ef = Int64x2.load(state, 4)
      var gh = Int64x2.load(state, 6)
      val first = data.at(offset)
      var n = 0
      while (n < count) {
        val block = first + 128 * n
        val previousAb = ab
        val previousCd = cd
        val previousEf = ef
        val previousGh = gh
        var w0 = longs(block)
        var w2 = longs(block + 16)
        var w4 = longs(block + 32)
        var w6 = longs(block + 48)
        var w8 = longs(block + 64)
        var w10 = longs(block + 80)
        var w12 = longs(block + 96)
        var w14 = longs(block + 112)
        var i = 0
        while (i < 80) {
          // Eight steps, after which w0 is again in the same variable. LLVM
          // unrolls them and removes copies
          var step = 0
          while (step < 8) {
            val wk = w0 + Int64x2.load(k + (i + 2 * step))
            val t1 = sha512h(
              wk.shuffle(wk, 1, 0) + gh,
              ef.shuffle(gh, 1, 2),
              cd.shuffle(ef, 1, 2)
            )
            gh = ef
            ef = cd + t1
            val nextAb = sha512h2(t1, cd, ab)
            cd = ab
            ab = nextAb
            val w16 = sha512su1(sha512su0(w0, w2), w14, w8.shuffle(w10, 1, 2))
            w0 = w2
            w2 = w4
            w4 = w6
            w6 = w8
            w8 = w10
            w10 = w12
            w12 = w14
            w14 = w16
            step += 1
          }
          i += 16
        }
        ab = ab + previousAb
        cd = cd + previousCd
        ef = ef + previousEf
        gh = gh + previousGh
        n += 1
      }
      ab.store(state, 0)
      cd.store(state, 2)
      ef.store(state, 4)
      gh.store(state, 6)
    }
  }

  /** The SHA extensions of x86-64, they keep words from the last lane to the
   *  first.
   *
   *  Not used on 32-bit x86, where methods with target features can't call
   *  operations on vectors: builds with the optimizer disabled do not inline
   *  these.
   */
  private object OnX86 {
    @extern private object Intrinsics {
      // Four rounds. `kind` chooses the function and constant of FIPS 180-4
      @name("llvm.x86.sha1rnds4")
      def sha1rnds4(dcba: Int32x4, ew: Int32x4, kind: Byte): Int32x4 = extern
      @name("llvm.x86.sha1nexte")
      def sha1nexte(dcba: Int32x4, w: Int32x4): Int32x4 = extern
      @name("llvm.x86.sha1msg1")
      def sha1msg1(w0: Int32x4, w4: Int32x4): Int32x4 = extern
      @name("llvm.x86.sha1msg2")
      def sha1msg2(partial: Int32x4, w12: Int32x4): Int32x4 = extern

      // Two rounds, which use the first two lanes of `wk`
      @name("llvm.x86.sha256rnds2")
      def sha256rnds2(hgdc: Int32x4, feba: Int32x4, wk: Int32x4): Int32x4 =
        extern
      @name("llvm.x86.sha256msg1")
      def sha256msg1(w0: Int32x4, w4: Int32x4): Int32x4 = extern
      @name("llvm.x86.sha256msg2")
      def sha256msg2(partial: Int32x4, w12: Int32x4): Int32x4 = extern
    }
    import Intrinsics._

    /** Four words, the first one in the last lane. */
    @alwaysinline private def reversedInts(p: Ptr[Byte]): Int32x4 = {
      val v = Int8x16.load(p)
      v.shuffle(v, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0)
        .asInt32x4
    }

    @targetFeatures(X86.sha, X86.sse41)
    def sha1(
        state: Array[Int],
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      val abcd = Int32x4.load(state, 0)
      var dcba = abcd.shuffle(abcd, 3, 2, 1, 0)
      var e = Int32x4(0, 0, 0, state(4))
      val first = data.at(offset)
      var n = 0
      while (n < count) {
        val block = first + 64 * n
        val previousDcba = dcba
        val previousE = e
        var w0 = reversedInts(block)
        var w4 = reversedInts(block + 16)
        var w8 = reversedInts(block + 32)
        var w12 = reversedInts(block + 48)
        var ew = e + w0
        var i = 0
        while (i < 5) {
          val nextDcba = sha1rnds4(dcba, ew, 0)
          val w16 = sha1msg2(sha1msg1(w0, w4) ^ w8, w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          ew = sha1nexte(dcba, w0)
          dcba = nextDcba
          i += 1
        }
        while (i < 10) {
          val nextDcba = sha1rnds4(dcba, ew, 1)
          val w16 = sha1msg2(sha1msg1(w0, w4) ^ w8, w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          ew = sha1nexte(dcba, w0)
          dcba = nextDcba
          i += 1
        }
        while (i < 15) {
          val nextDcba = sha1rnds4(dcba, ew, 2)
          val w16 = sha1msg2(sha1msg1(w0, w4) ^ w8, w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          ew = sha1nexte(dcba, w0)
          dcba = nextDcba
          i += 1
        }
        while (i < 19) {
          val nextDcba = sha1rnds4(dcba, ew, 3)
          val w16 = sha1msg2(sha1msg1(w0, w4) ^ w8, w12)
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          ew = sha1nexte(dcba, w0)
          dcba = nextDcba
          i += 1
        }
        // The last one adds e of the previous block instead of a word
        e = sha1nexte(dcba, previousE)
        dcba = sha1rnds4(dcba, ew, 3) + previousDcba
        n += 1
      }
      dcba.shuffle(dcba, 3, 2, 1, 0).store(state, 0)
      state(4) = e(3)
    }

    @targetFeatures(X86.sha, X86.sse41)
    def sha256(
        state: Array[Int],
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      val k = Digests.SHA256.K.at(0)
      val abcd = Int32x4.load(state, 0)
      val efgh = Int32x4.load(state, 4)
      var feba = abcd.shuffle(efgh, 5, 4, 1, 0)
      var hgdc = abcd.shuffle(efgh, 7, 6, 3, 2)
      val first = data.at(offset)
      var n = 0
      while (n < count) {
        val block = first + 64 * n
        val previousFeba = feba
        val previousHgdc = hgdc
        var w0 = ints(block)
        var w4 = ints(block + 16)
        var w8 = ints(block + 32)
        var w12 = ints(block + 48)
        var i = 0
        while (i < 64) {
          val wk = w0 + Int32x4.load(k + i)
          // Two rounds turn a, b, e, f to c, d, g, h
          hgdc = sha256rnds2(hgdc, feba, wk)
          feba = sha256rnds2(feba, hgdc, wk.shuffle(wk, 2, 3, 2, 3))
          val w16 = sha256msg2(
            sha256msg1(w0, w4) + w8.shuffle(w12, 1, 2, 3, 4),
            w12
          )
          w0 = w4
          w4 = w8
          w8 = w12
          w12 = w16
          i += 4
        }
        feba = feba + previousFeba
        hgdc = hgdc + previousHgdc
        n += 1
      }
      feba.shuffle(hgdc, 3, 2, 7, 6).store(state, 0)
      feba.shuffle(hgdc, 1, 0, 5, 4).store(state, 4)
    }
  }
}
