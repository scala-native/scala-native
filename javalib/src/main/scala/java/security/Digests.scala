package java.security

// Written from the specifications: MD5 from RFC 1321, SHA-1 and SHA-2 from
// FIPS PUB 180-4. Argument errors follow JDK 25.

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics.castIntToRawSizeUnsigned
import scala.scalanative.runtime.{ffi, toRawPtr}
import scala.scalanative.unsafe._

/** The message digests built into Scala Native, always available. */
private[security] object Digests {

  def names: Array[String] = Array(
    "MD5",
    "SHA-1",
    "SHA-224",
    "SHA-256",
    "SHA-384",
    "SHA-512",
    "SHA-512/224",
    "SHA-512/256"
  )

  /** A new digest of the algorithm, by its name, an alias or an object
   *  identifier, in any case, or null if it is not built in.
   */
  def create(algorithm: String): MessageDigest = {
    val name = algorithm.toUpperCase()
    val isPrefixed = name.startsWith("OID.1.") || name.startsWith("OID.2.")
    (if (isPrefixed) name.substring(4) else name) match {
      case "MD5" | "1.2.840.113549.2.5" =>
        new MD5()
      case "SHA-1" | "SHA1" | "SHA" | "1.3.14.3.2.26" =>
        new SHA1()
      case "SHA-224" | "SHA224" | "2.16.840.1.101.3.4.2.4" =>
        new SHA256("SHA-224", 28, SHA256.initial224)
      case "SHA-256" | "SHA256" | "2.16.840.1.101.3.4.2.1" =>
        new SHA256("SHA-256", 32, SHA256.initial256)
      case "SHA-384" | "SHA384" | "2.16.840.1.101.3.4.2.2" =>
        new SHA512("SHA-384", 48, SHA512.initial384)
      case "SHA-512" | "SHA512" | "2.16.840.1.101.3.4.2.3" =>
        new SHA512("SHA-512", 64, SHA512.initial512)
      case "SHA-512/224" | "SHA512/224" | "2.16.840.1.101.3.4.2.5" =>
        new SHA512("SHA-512/224", 28, SHA512.initial512_224)
      case "SHA-512/256" | "SHA512/256" | "2.16.840.1.101.3.4.2.6" =>
        new SHA512("SHA-512/256", 32, SHA512.initial512_256)
      case _ => null
    }
  }

  /** A Merkle-Damgard digest of 64 or 128 byte blocks, which ends the input
   *  with a 1 bit, zeros and the bit length of the input.
   */
  abstract class BlockDigest(
      name: String,
      digestLength: Int,
      blockLength: Int,
      littleEndian: Boolean
  ) extends MessageDigest(name)
      with Cloneable {

    private var buffer = new Array[Byte](blockLength)
    private var bufferLength = 0
    private var byteCount = 0L

    /** Processes `count` blocks of `blockLength` bytes starting at `offset`.
     *
     *  The loop over blocks is not shared by the digests: a call of a common
     *  method would link the portable code of SHA where the CPU always has
     *  instructions for it.
     */
    protected def compress(data: Array[Byte], offset: Int, count: Int): Unit

    /** Writes the hash value to `out` at `offset`. */
    protected def output(out: Array[Byte], offset: Int): Unit

    /** Sets the hash value to its initial value. */
    protected def resetState(): Unit

    /** Gives a clone its own working arrays. */
    protected def cloneArrays(): Unit

    override protected[security] def engineGetDigestLength(): Int =
      digestLength

    override protected[security] def engineUpdate(input: Byte): Unit = {
      buffer(bufferLength) = input
      bufferLength += 1
      byteCount += 1
      if (bufferLength == blockLength) {
        compress(buffer, 0, 1)
        bufferLength = 0
      }
    }

    override protected[security] def engineUpdate(
        input: Array[Byte],
        offset: Int,
        len: Int
    ): Unit = {
      var off = offset
      var n = len
      byteCount += n
      if (bufferLength > 0) {
        val k = Math.min(n, blockLength - bufferLength)
        System.arraycopy(input, off, buffer, bufferLength, k)
        bufferLength += k
        off += k
        n -= k
        if (bufferLength == blockLength) {
          compress(buffer, 0, 1)
          bufferLength = 0
        }
      }
      if (n >= blockLength) {
        val count = n / blockLength
        compress(input, off, count)
        off += count * blockLength
        n -= count * blockLength
      }
      if (n > 0) {
        System.arraycopy(input, off, buffer, 0, n)
        bufferLength = n
      }
    }

    override protected[security] def engineDigest(): Array[Byte] = {
      val out = new Array[Byte](digestLength)
      finish(out, 0)
      out
    }

    override protected[security] def engineDigest(
        buf: Array[Byte],
        offset: Int,
        len: Int
    ): Int = {
      if (len < digestLength)
        throw new DigestException(
          "Length must be at least " + digestLength + " for " + name +
            "digests"
        )
      if (offset < 0 || offset > buf.length - digestLength)
        throw new DigestException("Buffer too short to store digest")
      finish(buf, offset)
      digestLength
    }

    // The buffer keeps old bytes, which are never read before being written
    override protected[security] def engineReset(): Unit = {
      bufferLength = 0
      byteCount = 0L
      resetState()
    }

    /** Pads the input, writes the hash value and resets. */
    private def finish(out: Array[Byte], offset: Int): Unit = {
      buffer(bufferLength) = 0x80.toByte
      zeroBuffer(bufferLength + 1)
      // The length takes 8 bytes, or 16 in the blocks of 128 bytes
      if (bufferLength >= blockLength - blockLength / 8) {
        compress(buffer, 0, 1)
        zeroBuffer(0)
      }
      val bits = byteCount << 3
      val high = (bits >>> 32).toInt
      if (littleEndian) {
        putIntLE(bits.toInt, buffer, blockLength - 8)
        putIntLE(high, buffer, blockLength - 4)
      } else {
        putIntBE(high, buffer, blockLength - 8)
        putIntBE(bits.toInt, buffer, blockLength - 4)
      }
      compress(buffer, 0, 1)
      output(out, offset)
      engineReset()
    }

    private def zeroBuffer(from: Int): Unit =
      if (from < blockLength)
        ffi.memset(
          toRawPtr(buffer.at(from)),
          0,
          castIntToRawSizeUnsigned(blockLength - from)
        )

    override def clone(): Object = {
      val copy = super.clone().asInstanceOf[BlockDigest]
      copy.buffer = buffer.clone()
      copy.cloneArrays()
      copy
    }
  }

  // The first check of bounds covers all bytes, without checks between them LLVM
  // merges the accesses to one of a word

  @alwaysinline private def intBE(b: Array[Byte], off: Int): Int = {
    b(off + 3)
    val p = b.at(off)
    (p(0) << 24) | ((p(1) & 0xff) << 16) | ((p(2) & 0xff) << 8) | (p(3) & 0xff)
  }

  @alwaysinline private def intLE(b: Array[Byte], off: Int): Int =
    Integer.reverseBytes(intBE(b, off))

  @alwaysinline private def longBE(b: Array[Byte], off: Int): Long =
    (intBE(b, off).toLong << 32) | (intBE(b, off + 4) & 0xffffffffL)

  @alwaysinline private def putIntBE(
      v: Int,
      out: Array[Byte],
      off: Int
  ): Unit = {
    out(off + 3) = v.toByte
    val p = out.at(off)
    p(0) = (v >>> 24).toByte
    p(1) = (v >>> 16).toByte
    p(2) = (v >>> 8).toByte
  }

  @alwaysinline private def putIntLE(
      v: Int,
      out: Array[Byte],
      off: Int
  ): Unit = putIntBE(Integer.reverseBytes(v), out, off)

  /** A digest of 32-bit words. */
  abstract class IntDigest(
      name: String,
      digestLength: Int,
      initial: Array[Int],
      littleEndian: Boolean
  ) extends BlockDigest(name, digestLength, 64, littleEndian) {
    protected var state: Array[Int] = initial.clone()
    // The message schedule, null until it is needed
    protected var w: Array[Int] = null

    override protected def resetState(): Unit =
      ffi.memcpy(
        toRawPtr(state.at(0)),
        toRawPtr(initial.at(0)),
        castIntToRawSizeUnsigned(4 * initial.length)
      )

    override protected def cloneArrays(): Unit = {
      state = state.clone()
      w = null
    }

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      var i = 0
      while (4 * i < digestLength) {
        if (littleEndian) putIntLE(state(i), out, offset + 4 * i)
        else putIntBE(state(i), out, offset + 4 * i)
        i += 1
      }
    }
  }

  /** MD5 (RFC 1321). */
  final class MD5 extends IntDigest("MD5", 16, MD5.initial, true) {
    import MD5._

    override protected def compress(
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit = {
      var i = 0
      while (i < count) {
        compressBlock(data, offset + 64 * i)
        i += 1
      }
    }

    private def compressBlock(data: Array[Byte], offset: Int): Unit = {
      val x0 = intLE(data, offset)
      val x1 = intLE(data, offset + 4)
      val x2 = intLE(data, offset + 8)
      val x3 = intLE(data, offset + 12)
      val x4 = intLE(data, offset + 16)
      val x5 = intLE(data, offset + 20)
      val x6 = intLE(data, offset + 24)
      val x7 = intLE(data, offset + 28)
      val x8 = intLE(data, offset + 32)
      val x9 = intLE(data, offset + 36)
      val x10 = intLE(data, offset + 40)
      val x11 = intLE(data, offset + 44)
      val x12 = intLE(data, offset + 48)
      val x13 = intLE(data, offset + 52)
      val x14 = intLE(data, offset + 56)
      val x15 = intLE(data, offset + 60)
      var a = state(0)
      var b = state(1)
      var c = state(2)
      var d = state(3)

      a = step1(a, b, c, d, x0, 7, 0xd76aa478)
      d = step1(d, a, b, c, x1, 12, 0xe8c7b756)
      c = step1(c, d, a, b, x2, 17, 0x242070db)
      b = step1(b, c, d, a, x3, 22, 0xc1bdceee)
      a = step1(a, b, c, d, x4, 7, 0xf57c0faf)
      d = step1(d, a, b, c, x5, 12, 0x4787c62a)
      c = step1(c, d, a, b, x6, 17, 0xa8304613)
      b = step1(b, c, d, a, x7, 22, 0xfd469501)
      a = step1(a, b, c, d, x8, 7, 0x698098d8)
      d = step1(d, a, b, c, x9, 12, 0x8b44f7af)
      c = step1(c, d, a, b, x10, 17, 0xffff5bb1)
      b = step1(b, c, d, a, x11, 22, 0x895cd7be)
      a = step1(a, b, c, d, x12, 7, 0x6b901122)
      d = step1(d, a, b, c, x13, 12, 0xfd987193)
      c = step1(c, d, a, b, x14, 17, 0xa679438e)
      b = step1(b, c, d, a, x15, 22, 0x49b40821)

      a = step2(a, b, c, d, x1, 5, 0xf61e2562)
      d = step2(d, a, b, c, x6, 9, 0xc040b340)
      c = step2(c, d, a, b, x11, 14, 0x265e5a51)
      b = step2(b, c, d, a, x0, 20, 0xe9b6c7aa)
      a = step2(a, b, c, d, x5, 5, 0xd62f105d)
      d = step2(d, a, b, c, x10, 9, 0x02441453)
      c = step2(c, d, a, b, x15, 14, 0xd8a1e681)
      b = step2(b, c, d, a, x4, 20, 0xe7d3fbc8)
      a = step2(a, b, c, d, x9, 5, 0x21e1cde6)
      d = step2(d, a, b, c, x14, 9, 0xc33707d6)
      c = step2(c, d, a, b, x3, 14, 0xf4d50d87)
      b = step2(b, c, d, a, x8, 20, 0x455a14ed)
      a = step2(a, b, c, d, x13, 5, 0xa9e3e905)
      d = step2(d, a, b, c, x2, 9, 0xfcefa3f8)
      c = step2(c, d, a, b, x7, 14, 0x676f02d9)
      b = step2(b, c, d, a, x12, 20, 0x8d2a4c8a)

      a = step3(a, b, c, d, x5, 4, 0xfffa3942)
      d = step3(d, a, b, c, x8, 11, 0x8771f681)
      c = step3(c, d, a, b, x11, 16, 0x6d9d6122)
      b = step3(b, c, d, a, x14, 23, 0xfde5380c)
      a = step3(a, b, c, d, x1, 4, 0xa4beea44)
      d = step3(d, a, b, c, x4, 11, 0x4bdecfa9)
      c = step3(c, d, a, b, x7, 16, 0xf6bb4b60)
      b = step3(b, c, d, a, x10, 23, 0xbebfbc70)
      a = step3(a, b, c, d, x13, 4, 0x289b7ec6)
      d = step3(d, a, b, c, x0, 11, 0xeaa127fa)
      c = step3(c, d, a, b, x3, 16, 0xd4ef3085)
      b = step3(b, c, d, a, x6, 23, 0x04881d05)
      a = step3(a, b, c, d, x9, 4, 0xd9d4d039)
      d = step3(d, a, b, c, x12, 11, 0xe6db99e5)
      c = step3(c, d, a, b, x15, 16, 0x1fa27cf8)
      b = step3(b, c, d, a, x2, 23, 0xc4ac5665)

      a = step4(a, b, c, d, x0, 6, 0xf4292244)
      d = step4(d, a, b, c, x7, 10, 0x432aff97)
      c = step4(c, d, a, b, x14, 15, 0xab9423a7)
      b = step4(b, c, d, a, x5, 21, 0xfc93a039)
      a = step4(a, b, c, d, x12, 6, 0x655b59c3)
      d = step4(d, a, b, c, x3, 10, 0x8f0ccc92)
      c = step4(c, d, a, b, x10, 15, 0xffeff47d)
      b = step4(b, c, d, a, x1, 21, 0x85845dd1)
      a = step4(a, b, c, d, x8, 6, 0x6fa87e4f)
      d = step4(d, a, b, c, x15, 10, 0xfe2ce6e0)
      c = step4(c, d, a, b, x6, 15, 0xa3014314)
      b = step4(b, c, d, a, x13, 21, 0x4e0811a1)
      a = step4(a, b, c, d, x4, 6, 0xf7537e82)
      d = step4(d, a, b, c, x11, 10, 0xbd3af235)
      c = step4(c, d, a, b, x2, 15, 0x2ad7d2bb)
      b = step4(b, c, d, a, x9, 21, 0xeb86d391)

      state(0) += a
      state(1) += b
      state(2) += c
      state(3) += d
    }
  }

  object MD5 {
    private val initial: Array[Int] =
      Array(0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476)

    // A step of each round. The next step needs the result as its `b`, so what
    // depends on `b` is added last

    @alwaysinline private def step1(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        x: Int,
        s: Int,
        k: Int
    ): Int = b + Integer.rotateLeft((a + k + x) + (d ^ (b & (c ^ d))), s)

    @alwaysinline private def step2(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        x: Int,
        s: Int,
        k: Int
    ): Int = b + Integer.rotateLeft((a + k + x + (c & ~d)) + (b & d), s)

    @alwaysinline private def step3(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        x: Int,
        s: Int,
        k: Int
    ): Int = b + Integer.rotateLeft((a + k + x) + (b ^ (c ^ d)), s)

    @alwaysinline private def step4(
        a: Int,
        b: Int,
        c: Int,
        d: Int,
        x: Int,
        s: Int,
        k: Int
    ): Int = b + Integer.rotateLeft((a + k + x) + (c ^ (b | ~d)), s)
  }

  /** SHA-1 (FIPS 180-4, section 6.1). */
  final class SHA1 extends IntDigest("SHA-1", 20, SHA1.initial, false) {
    override protected def compress(
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit =
      if (!DigestInstructions.sha1(state, data, offset, count)) {
        if (w == null) w = new Array[Int](80)
        var i = 0
        while (i < count) {
          compressBlock(data, offset + 64 * i)
          i += 1
        }
      }

    private def compressBlock(data: Array[Byte], offset: Int): Unit = {
      val w = this.w
      var t = 0
      while (t < 16) {
        w(t) = intBE(data, offset + 4 * t)
        t += 1
      }
      while (t < 80) {
        w(t) =
          Integer.rotateLeft(w(t - 3) ^ w(t - 8) ^ w(t - 14) ^ w(t - 16), 1)
        t += 1
      }
      val state = this.state
      var a = state(0)
      var b = state(1)
      var c = state(2)
      var d = state(3)
      var e = state(4)
      t = 0
      while (t < 20) {
        val temp = Integer.rotateLeft(a, 5) + ((b & c) | (~b & d)) + e +
          0x5a827999 + w(t)
        e = d
        d = c
        c = Integer.rotateLeft(b, 30)
        b = a
        a = temp
        t += 1
      }
      while (t < 40) {
        val temp = Integer.rotateLeft(a, 5) + (b ^ c ^ d) + e +
          0x6ed9eba1 + w(t)
        e = d
        d = c
        c = Integer.rotateLeft(b, 30)
        b = a
        a = temp
        t += 1
      }
      while (t < 60) {
        val temp = Integer.rotateLeft(a, 5) + ((b & c) | (b & d) | (c & d)) +
          e + 0x8f1bbcdc + w(t)
        e = d
        d = c
        c = Integer.rotateLeft(b, 30)
        b = a
        a = temp
        t += 1
      }
      while (t < 80) {
        val temp = Integer.rotateLeft(a, 5) + (b ^ c ^ d) + e +
          0xca62c1d6 + w(t)
        e = d
        d = c
        c = Integer.rotateLeft(b, 30)
        b = a
        a = temp
        t += 1
      }
      state(0) += a
      state(1) += b
      state(2) += c
      state(3) += d
      state(4) += e
    }
  }

  object SHA1 {
    private val initial: Array[Int] =
      Array(0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0)
  }

  /** SHA-224 and SHA-256 (FIPS 180-4, sections 6.2 and 6.3). */
  final class SHA256(name: String, digestLength: Int, initial: Array[Int])
      extends IntDigest(name, digestLength, initial, false) {
    override protected def compress(
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit =
      if (!DigestInstructions.sha256(state, data, offset, count)) {
        if (w == null) w = new Array[Int](64)
        var i = 0
        while (i < count) {
          compressBlock(data, offset + 64 * i)
          i += 1
        }
      }

    private def compressBlock(data: Array[Byte], offset: Int): Unit = {
      val w = this.w
      val k = SHA256.K
      var t = 0
      while (t < 16) {
        w(t) = intBE(data, offset + 4 * t)
        t += 1
      }
      while (t < 64) {
        val w15 = w(t - 15)
        val w2 = w(t - 2)
        val s0 = Integer.rotateRight(w15, 7) ^ Integer.rotateRight(w15, 18) ^
          (w15 >>> 3)
        val s1 = Integer.rotateRight(w2, 17) ^ Integer.rotateRight(w2, 19) ^
          (w2 >>> 10)
        w(t) = w(t - 16) + s0 + w(t - 7) + s1
        t += 1
      }
      val state = this.state
      var a = state(0)
      var b = state(1)
      var c = state(2)
      var d = state(3)
      var e = state(4)
      var f = state(5)
      var g = state(6)
      var h = state(7)
      t = 0
      while (t < 64) {
        val s1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^
          Integer.rotateRight(e, 25)
        val ch = (e & f) ^ (~e & g)
        val t1 = h + s1 + ch + k(t) + w(t)
        val s0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^
          Integer.rotateRight(a, 22)
        val maj = (a & b) ^ (a & c) ^ (b & c)
        h = g
        g = f
        f = e
        e = d + t1
        d = c
        c = b
        b = a
        a = t1 + s0 + maj
        t += 1
      }
      state(0) += a
      state(1) += b
      state(2) += c
      state(3) += d
      state(4) += e
      state(5) += f
      state(6) += g
      state(7) += h
    }
  }

  object SHA256 {
    val K = Array(
      0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1,
      0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
      0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786,
      0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
      0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147,
      0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
      0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
      0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
      0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a,
      0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
      0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    )

    val initial224: Array[Int] = Array(
      0xc1059ed8, 0x367cd507, 0x3070dd17, 0xf70e5939, 0xffc00b31, 0x68581511,
      0x64f98fa7, 0xbefa4fa4
    )

    val initial256: Array[Int] = Array(
      0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c,
      0x1f83d9ab, 0x5be0cd19
    )
  }

  /** SHA-384, SHA-512, SHA-512/224 and SHA-512/256 (FIPS 180-4, sections 6.4 to
   *  6.7).
   */
  final class SHA512(name: String, digestLength: Int, initial: Array[Long])
      extends BlockDigest(name, digestLength, 128, false) {
    private var state: Array[Long] = initial.clone()
    // The message schedule, null until it is needed
    private var w: Array[Long] = null

    override protected def resetState(): Unit =
      ffi.memcpy(
        toRawPtr(state.at(0)),
        toRawPtr(initial.at(0)),
        castIntToRawSizeUnsigned(8 * initial.length)
      )

    override protected def cloneArrays(): Unit = {
      state = state.clone()
      w = null
    }

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      // SHA-512/224 has only half of its last word
      var i = 0
      while (4 * i < digestLength) {
        val word = state(i >> 1)
        val half = if ((i & 1) == 0) word >>> 32 else word
        putIntBE(half.toInt, out, offset + 4 * i)
        i += 1
      }
    }

    override protected def compress(
        data: Array[Byte],
        offset: Int,
        count: Int
    ): Unit =
      if (!DigestInstructions.sha512(state, data, offset, count)) {
        if (w == null) w = new Array[Long](80)
        var i = 0
        while (i < count) {
          compressBlock(data, offset + 128 * i)
          i += 1
        }
      }

    private def compressBlock(data: Array[Byte], offset: Int): Unit = {
      import java.lang.Long.rotateRight
      val w = this.w
      val k = SHA512.K
      var t = 0
      while (t < 16) {
        w(t) = longBE(data, offset + 8 * t)
        t += 1
      }
      while (t < 80) {
        val w15 = w(t - 15)
        val w2 = w(t - 2)
        val s0 = rotateRight(w15, 1) ^ rotateRight(w15, 8) ^ (w15 >>> 7)
        val s1 = rotateRight(w2, 19) ^ rotateRight(w2, 61) ^ (w2 >>> 6)
        w(t) = w(t - 16) + s0 + w(t - 7) + s1
        t += 1
      }
      val state = this.state
      var a = state(0)
      var b = state(1)
      var c = state(2)
      var d = state(3)
      var e = state(4)
      var f = state(5)
      var g = state(6)
      var h = state(7)
      t = 0
      while (t < 80) {
        val s1 = rotateRight(e, 14) ^ rotateRight(e, 18) ^ rotateRight(e, 41)
        val ch = (e & f) ^ (~e & g)
        val t1 = h + s1 + ch + k(t) + w(t)
        val s0 = rotateRight(a, 28) ^ rotateRight(a, 34) ^ rotateRight(a, 39)
        val maj = (a & b) ^ (a & c) ^ (b & c)
        h = g
        g = f
        f = e
        e = d + t1
        d = c
        c = b
        b = a
        a = t1 + s0 + maj
        t += 1
      }
      state(0) += a
      state(1) += b
      state(2) += c
      state(3) += d
      state(4) += e
      state(5) += f
      state(6) += g
      state(7) += h
    }
  }

  object SHA512 {
    val K = Array(
      0x428a2f98d728ae22L, 0x7137449123ef65cdL, 0xb5c0fbcfec4d3b2fL,
      0xe9b5dba58189dbbcL, 0x3956c25bf348b538L, 0x59f111f1b605d019L,
      0x923f82a4af194f9bL, 0xab1c5ed5da6d8118L, 0xd807aa98a3030242L,
      0x12835b0145706fbeL, 0x243185be4ee4b28cL, 0x550c7dc3d5ffb4e2L,
      0x72be5d74f27b896fL, 0x80deb1fe3b1696b1L, 0x9bdc06a725c71235L,
      0xc19bf174cf692694L, 0xe49b69c19ef14ad2L, 0xefbe4786384f25e3L,
      0x0fc19dc68b8cd5b5L, 0x240ca1cc77ac9c65L, 0x2de92c6f592b0275L,
      0x4a7484aa6ea6e483L, 0x5cb0a9dcbd41fbd4L, 0x76f988da831153b5L,
      0x983e5152ee66dfabL, 0xa831c66d2db43210L, 0xb00327c898fb213fL,
      0xbf597fc7beef0ee4L, 0xc6e00bf33da88fc2L, 0xd5a79147930aa725L,
      0x06ca6351e003826fL, 0x142929670a0e6e70L, 0x27b70a8546d22ffcL,
      0x2e1b21385c26c926L, 0x4d2c6dfc5ac42aedL, 0x53380d139d95b3dfL,
      0x650a73548baf63deL, 0x766a0abb3c77b2a8L, 0x81c2c92e47edaee6L,
      0x92722c851482353bL, 0xa2bfe8a14cf10364L, 0xa81a664bbc423001L,
      0xc24b8b70d0f89791L, 0xc76c51a30654be30L, 0xd192e819d6ef5218L,
      0xd69906245565a910L, 0xf40e35855771202aL, 0x106aa07032bbd1b8L,
      0x19a4c116b8d2d0c8L, 0x1e376c085141ab53L, 0x2748774cdf8eeb99L,
      0x34b0bcb5e19b48a8L, 0x391c0cb3c5c95a63L, 0x4ed8aa4ae3418acbL,
      0x5b9cca4f7763e373L, 0x682e6ff3d6b2b8a3L, 0x748f82ee5defb2fcL,
      0x78a5636f43172f60L, 0x84c87814a1f0ab72L, 0x8cc702081a6439ecL,
      0x90befffa23631e28L, 0xa4506cebde82bde9L, 0xbef9a3f7b2c67915L,
      0xc67178f2e372532bL, 0xca273eceea26619cL, 0xd186b8c721c0c207L,
      0xeada7dd6cde0eb1eL, 0xf57d4f7fee6ed178L, 0x06f067aa72176fbaL,
      0x0a637dc5a2c898a6L, 0x113f9804bef90daeL, 0x1b710b35131c471bL,
      0x28db77f523047d84L, 0x32caab7b40c72493L, 0x3c9ebe0a15c9bebcL,
      0x431d67c49c100d4cL, 0x4cc5d4becb3e42b6L, 0x597f299cfc657e2aL,
      0x5fcb6fab3ad6faecL, 0x6c44198c4a475817L
    )

    val initial384: Array[Long] = Array(
      0xcbbb9d5dc1059ed8L, 0x629a292a367cd507L, 0x9159015a3070dd17L,
      0x152fecd8f70e5939L, 0x67332667ffc00b31L, 0x8eb44a8768581511L,
      0xdb0c2e0d64f98fa7L, 0x47b5481dbefa4fa4L
    )

    val initial512: Array[Long] = Array(
      0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL,
      0xa54ff53a5f1d36f1L, 0x510e527fade682d1L, 0x9b05688c2b3e6c1fL,
      0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L
    )

    val initial512_224: Array[Long] = Array(
      0x8c3d37c819544da2L, 0x73e1996689dcd4d6L, 0x1dfab7ae32ff9c82L,
      0x679dd514582f9fcfL, 0x0f6d2b697bd44da8L, 0x77e36f7304c48942L,
      0x3f9d85a86a1d36c8L, 0x1112e6ad91d692a1L
    )

    val initial512_256: Array[Long] = Array(
      0x22312194fc2bf72cL, 0x9f555fa3c84c64c2L, 0x2393b86b6f53b151L,
      0x963877195940eabdL, 0x96283ee2a88effe3L, 0xbe5e1e2553863992L,
      0x2b0199fc2c85b8aaL, 0x0eb72ddc81c52ca2L
    )
  }
}
