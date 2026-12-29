package java.security

// Written from the specifications: MD5 from RFC 1321, SHA-1 and SHA-2 from
// FIPS PUB 180-4. Argument errors follow JDK 25.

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
      littleEndianLength: Boolean
  ) extends MessageDigest(name)
      with Cloneable {

    private var buffer = new Array[Byte](blockLength)
    private var bufferLength = 0
    private var byteCount = 0L

    /** Processes `count` blocks of `blockLength` bytes starting at `offset`. */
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
      val lengthBytes = if (blockLength == 128) 16 else 8
      val bits = byteCount << 3
      buffer(bufferLength) = 0x80.toByte
      bufferLength += 1
      if (bufferLength > blockLength - lengthBytes) {
        java.util.Arrays.fill(buffer, bufferLength, blockLength, 0.toByte)
        compress(buffer, 0, 1)
        bufferLength = 0
      }
      java.util.Arrays.fill(buffer, bufferLength, blockLength, 0.toByte)
      var i = 0
      while (i < 8) {
        val b = (bits >>> (8 * i)).toByte
        if (littleEndianLength) buffer(blockLength - 8 + i) = b
        else buffer(blockLength - 1 - i) = b
        i += 1
      }
      compress(buffer, 0, 1)
      output(out, offset)
      engineReset()
    }

    override def clone(): Object = {
      val copy = super.clone().asInstanceOf[BlockDigest]
      copy.buffer = buffer.clone()
      copy.cloneArrays()
      copy
    }
  }

  @inline private def intBE(b: Array[Byte], off: Int): Int =
    (b(off) << 24) | ((b(off + 1) & 0xff) << 16) |
      ((b(off + 2) & 0xff) << 8) | (b(off + 3) & 0xff)

  @inline private def intLE(b: Array[Byte], off: Int): Int =
    (b(off) & 0xff) | ((b(off + 1) & 0xff) << 8) |
      ((b(off + 2) & 0xff) << 16) | (b(off + 3) << 24)

  @inline private def longBE(b: Array[Byte], off: Int): Long =
    (intBE(b, off).toLong << 32) | (intBE(b, off + 4) & 0xffffffffL)

  private def putIntBE(v: Int, out: Array[Byte], off: Int): Unit = {
    out(off) = (v >>> 24).toByte
    out(off + 1) = (v >>> 16).toByte
    out(off + 2) = (v >>> 8).toByte
    out(off + 3) = v.toByte
  }

  private def putIntLE(v: Int, out: Array[Byte], off: Int): Unit = {
    out(off) = v.toByte
    out(off + 1) = (v >>> 8).toByte
    out(off + 2) = (v >>> 16).toByte
    out(off + 3) = (v >>> 24).toByte
  }

  /** MD5 (RFC 1321). */
  final class MD5 extends BlockDigest("MD5", 16, 64, true) {
    private var h0, h1, h2, h3 = 0
    private var x = new Array[Int](16)

    resetState()

    override protected def resetState(): Unit = {
      h0 = 0x67452301
      h1 = 0xefcdab89
      h2 = 0x98badcfe
      h3 = 0x10325476
    }

    override protected def cloneArrays(): Unit = x = new Array[Int](16)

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

    private def compressBlock(block: Array[Byte], offset: Int): Unit = {
      val x = this.x
      val k = MD5.K
      val s = MD5.S
      var i = 0
      while (i < 16) {
        x(i) = intLE(block, offset + 4 * i)
        i += 1
      }
      var a = h0
      var b = h1
      var c = h2
      var d = h3
      i = 0
      while (i < 16) {
        val f = (b & c) | (~b & d)
        val t = d
        d = c
        c = b
        b += Integer.rotateLeft(a + f + k(i) + x(i), s(i))
        a = t
        i += 1
      }
      while (i < 32) {
        val f = (d & b) | (~d & c)
        val t = d
        d = c
        c = b
        b += Integer.rotateLeft(a + f + k(i) + x((5 * i + 1) & 15), s(i))
        a = t
        i += 1
      }
      while (i < 48) {
        val f = b ^ c ^ d
        val t = d
        d = c
        c = b
        b += Integer.rotateLeft(a + f + k(i) + x((3 * i + 5) & 15), s(i))
        a = t
        i += 1
      }
      while (i < 64) {
        val f = c ^ (b | ~d)
        val t = d
        d = c
        c = b
        b += Integer.rotateLeft(a + f + k(i) + x((7 * i) & 15), s(i))
        a = t
        i += 1
      }
      h0 += a
      h1 += b
      h2 += c
      h3 += d
    }

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      putIntLE(h0, out, offset)
      putIntLE(h1, out, offset + 4)
      putIntLE(h2, out, offset + 8)
      putIntLE(h3, out, offset + 12)
    }
  }

  object MD5 {

    /** The shift amounts of each step (RFC 1321, section 3.4). */
    private val S: Array[Int] = {
      val shifts =
        Array(7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21)
      val s = new Array[Int](64)
      var i = 0
      while (i < 64) {
        s(i) = shifts((i / 16) * 4 + i % 4)
        i += 1
      }
      s
    }

    /** floor(abs(sin(i + 1)) * 2^32) (RFC 1321, section 3.4). */
    private val K: Array[Int] = Array(
      0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a,
      0xa8304613, 0xfd469501, 0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be,
      0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821, 0xf61e2562, 0xc040b340,
      0x265e5a51, 0xe9b6c7aa, 0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
      0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed, 0xa9e3e905, 0xfcefa3f8,
      0x676f02d9, 0x8d2a4c8a, 0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c,
      0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70, 0x289b7ec6, 0xeaa127fa,
      0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
      0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92,
      0xffeff47d, 0x85845dd1, 0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1,
      0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391
    )
  }

  /** SHA-1 (FIPS 180-4, section 6.1). */
  final class SHA1 extends BlockDigest("SHA-1", 20, 64, false) {
    private var state = new Array[Int](5)
    // The message schedule, null until it is needed
    private var w: Array[Int] = null

    resetState()

    override protected def resetState(): Unit = {
      state(0) = 0x67452301
      state(1) = 0xefcdab89
      state(2) = 0x98badcfe
      state(3) = 0x10325476
      state(4) = 0xc3d2e1f0
    }

    override protected def cloneArrays(): Unit = {
      state = state.clone()
      w = null
    }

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

    private def compressBlock(block: Array[Byte], offset: Int): Unit = {
      val w = this.w
      var t = 0
      while (t < 16) {
        w(t) = intBE(block, offset + 4 * t)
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

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      putIntBE(state(0), out, offset)
      putIntBE(state(1), out, offset + 4)
      putIntBE(state(2), out, offset + 8)
      putIntBE(state(3), out, offset + 12)
      putIntBE(state(4), out, offset + 16)
    }
  }

  /** SHA-224 and SHA-256 (FIPS 180-4, sections 6.2 and 6.3). */
  final class SHA256(name: String, digestLength: Int, initial: Array[Int])
      extends BlockDigest(name, digestLength, 64, false) {
    private var state = new Array[Int](8)
    // The message schedule, null until it is needed
    private var w: Array[Int] = null

    resetState()

    override protected def resetState(): Unit =
      System.arraycopy(initial, 0, state, 0, 8)

    override protected def cloneArrays(): Unit = {
      state = state.clone()
      w = null
    }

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

    private def compressBlock(block: Array[Byte], offset: Int): Unit = {
      val w = this.w
      val k = SHA256.K
      var t = 0
      while (t < 16) {
        w(t) = intBE(block, offset + 4 * t)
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

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      putIntBE(state(0), out, offset)
      putIntBE(state(1), out, offset + 4)
      putIntBE(state(2), out, offset + 8)
      putIntBE(state(3), out, offset + 12)
      putIntBE(state(4), out, offset + 16)
      putIntBE(state(5), out, offset + 20)
      putIntBE(state(6), out, offset + 24)
      if (digestLength == 32) putIntBE(state(7), out, offset + 28)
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
    private var state = new Array[Long](8)
    // The message schedule, null until it is needed
    private var w: Array[Long] = null

    resetState()

    override protected def resetState(): Unit =
      System.arraycopy(initial, 0, state, 0, 8)

    override protected def cloneArrays(): Unit = {
      state = state.clone()
      w = null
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

    private def compressBlock(block: Array[Byte], offset: Int): Unit = {
      import java.lang.Long.rotateRight
      val w = this.w
      val k = SHA512.K
      var t = 0
      while (t < 16) {
        w(t) = longBE(block, offset + 8 * t)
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

    override protected def output(out: Array[Byte], offset: Int): Unit = {
      var i = 0
      while (8 * i < digestLength) {
        putWord(state(i), out, offset, 8 * i)
        i += 1
      }
    }

    /** Writes the bytes of the word at `at` of the digest which it keeps,
     *  big-endian.
     */
    private def putWord(v: Long, out: Array[Byte], offset: Int, at: Int) = {
      var i = at
      val end = Math.min(at + 8, digestLength)
      while (i < end) {
        out(offset + i) = (v >>> (56 - 8 * (i - at))).toByte
        i += 1
      }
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
