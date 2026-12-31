package org.scalanative.testsuite.javalib.security

import java.io._
import java.nio.ByteBuffer
import java.security._
import java.util.Arrays

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Digests against examples of the specifications and the output of OpenSSL. */
class MessageDigestTest {
  import MessageDigestTest._

  @Test def examplesOfSpecifications(): Unit =
    algorithms.foreach { alg =>
      def digest(s: String) =
        hex(MessageDigest.getInstance(alg).digest(s.getBytes("US-ASCII")))
      assertEquals(alg, abc(alg), digest("abc"))
      assertEquals(
        alg,
        abc(alg).length / 2,
        MessageDigest.getInstance(alg).getDigestLength()
      )
      assertEquals(alg, ofBits448(alg), digest(bits448))
      assertEquals(alg, ofBits896(alg), digest(bits896))
      assertEquals(alg, millionOfA(alg), digest("a" * 1000000))
    }

  /** Every way of padding, from unaligned arrays and in two parts. */
  @Test def everyLength(): Unit =
    algorithms.foreach { alg =>
      val input = msg(700)
      val all = MessageDigest.getInstance(alg)
      val md = MessageDigest.getInstance(alg)
      for (n <- 0 to 600) {
        val offset = n % 17
        val first = n / 3
        md.update(input, offset, first)
        md.update(input, offset + first, n - first)
        all.update(md.digest())
      }
      assertEquals(alg, ofEveryLength(alg), hex(all.digest()))
    }

  @Test def incrementalCloneAndReuse(): Unit =
    algorithms.foreach { alg =>
      val input = msg(1000)
      val whole = MessageDigest.getInstance(alg).digest(input)
      val md = MessageDigest.getInstance(alg)
      md.update(input, 0, 300)
      val copy = md.clone().asInstanceOf[MessageDigest]
      var i = 300
      while (i < 1000) {
        md.update(input(i))
        i += 1
      }
      copy.update(input, 300, 700)
      assertArrayEquals(alg, whole, md.digest())
      assertArrayEquals(s"$alg clone", whole, copy.digest())
      // digest() resets the digest
      assertArrayEquals(s"$alg reuse", whole, md.digest(input))
    }

  @Test def buffersWithArray(): Unit = {
    val input = msg(300)
    val md = MessageDigest.getInstance("SHA-256")
    val expected = md.digest(input)
    val buffer = ByteBuffer.wrap(input, 10, 290)
    md.update(input, 0, 10)
    md.update(buffer)
    assertEquals(300, buffer.position())
    assertArrayEquals(expected, md.digest())
  }

  @Test def largeBuffersWithoutArray(): Unit = {
    val input = msg(20001)
    val md = MessageDigest.getInstance("SHA-256")
    val expected = md.digest(input)
    val readOnly = ByteBuffer.wrap(input).asReadOnlyBuffer()
    md.update(readOnly)
    assertEquals(0, readOnly.remaining())
    assertArrayEquals(expected, md.digest())
  }

  @Test def aliasesAndOids(): Unit = {
    val aliases = Seq(
      "md5" -> "MD5",
      "1.2.840.113549.2.5" -> "MD5",
      "SHA" -> "SHA-1",
      "SHA1" -> "SHA-1",
      "sha-1" -> "SHA-1",
      "OID.1.3.14.3.2.26" -> "SHA-1",
      "SHA224" -> "SHA-224",
      "2.16.840.1.101.3.4.2.4" -> "SHA-224",
      "SHA256" -> "SHA-256",
      "OID.2.16.840.1.101.3.4.2.1" -> "SHA-256",
      "SHA384" -> "SHA-384",
      "2.16.840.1.101.3.4.2.2" -> "SHA-384",
      "SHA512" -> "SHA-512",
      "2.16.840.1.101.3.4.2.3" -> "SHA-512",
      "SHA512/224" -> "SHA-512/224",
      "2.16.840.1.101.3.4.2.5" -> "SHA-512/224",
      "SHA512/256" -> "SHA-512/256",
      "2.16.840.1.101.3.4.2.6" -> "SHA-512/256"
    )
    aliases.foreach {
      case (alias, alg) =>
        val md = MessageDigest.getInstance(alias)
        assertEquals(alias, alias, md.getAlgorithm())
        assertArrayEquals(
          alias,
          MessageDigest.getInstance(alg).digest(msg(100)),
          md.digest(msg(100))
        )
    }
  }

  @Test def unknownAlgorithms(): Unit = {
    val e = assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("NoSuch")
    )
    assertEquals("NoSuch MessageDigest not available", e.getMessage())
    assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("SHA-1/224")
    )
    assertThrows(
      classOf[NullPointerException],
      MessageDigest.getInstance(null: String)
    )
  }

  @Test def digestIntoBuffer(): Unit = {
    val md = MessageDigest.getInstance("SHA-1")
    val tooShort = assertThrows(
      classOf[DigestException],
      md.digest(new Array[Byte](30), 0, 5)
    )
    assertEquals(
      "Length must be at least 20 for SHA-1digests",
      tooShort.getMessage()
    )
    assertThrows(
      classOf[DigestException],
      md.digest(new Array[Byte](30), -1, 20)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      md.digest(null, 0, 20)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      md.digest(new Array[Byte](30), 25, 20)
    )
    val out = new Array[Byte](30)
    assertEquals(20, md.digest(out, 5, 20))
    assertEquals(
      "da39a3ee5e6b4b0d3255bfef95601890afd80709",
      hex(Arrays.copyOfRange(out, 5, 25))
    )
  }

  @Test def updateArguments(): Unit = {
    val md = MessageDigest.getInstance("SHA-256")
    assertThrows(
      classOf[IllegalArgumentException],
      md.update(null, 0, 1)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      md.update(new Array[Byte](4), 2, 3)
    )
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      md.update(new Array[Byte](4), -1, 2)
    )
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      md.update(new Array[Byte](4), 0, -1)
    )
    md.update(new Array[Byte](4), 4, 0)
    assertArrayEquals(
      MessageDigest.getInstance("SHA-256").digest(),
      md.digest()
    )
  }

  @Test def isEqual(): Unit = {
    val a = Array[Byte](1, 2, 3)
    assertTrue(MessageDigest.isEqual(a, a))
    assertTrue(MessageDigest.isEqual(a, Array[Byte](1, 2, 3)))
    assertFalse(MessageDigest.isEqual(a, Array[Byte](1, 2, 4)))
    assertFalse(MessageDigest.isEqual(a, Array[Byte](1, 2)))
    assertFalse(MessageDigest.isEqual(a, null))
    assertFalse(MessageDigest.isEqual(null, a))
    assertTrue(MessageDigest.isEqual(null, null))
    assertTrue(MessageDigest.isEqual(new Array[Byte](0), new Array[Byte](0)))
  }

  @Test def digestStreams(): Unit = {
    val input = msg(1000)
    val expected = MessageDigest.getInstance("SHA-256").digest(input)

    val in = new DigestInputStream(
      new ByteArrayInputStream(input),
      MessageDigest.getInstance("SHA-256")
    )
    assertEquals(input(0) & 0xff, in.read())
    val buf = new Array[Byte](1000)
    var n = 1
    while (n < 1000) {
      val read = in.read(buf, n, 1000 - n)
      assertTrue(read > 0)
      n += read
    }
    assertEquals(-1, in.read())
    assertEquals(1000, n)
    assertArrayEquals(expected, in.getMessageDigest().digest())

    val sink = new ByteArrayOutputStream()
    val out = new DigestOutputStream(sink, MessageDigest.getInstance("SHA-256"))
    out.write(input(0) & 0xff)
    out.write(input, 1, 999)
    out.on(false)
    out.write(input, 0, 10)
    assertEquals(1010, sink.size())
    assertArrayEquals(expected, out.getMessageDigest().digest())
  }

  /** Bytes which were not written do not count. */
  @Test def digestOfFailedWrites(): Unit = {
    var fails = true
    val sink = new OutputStream {
      override def write(b: Int): Unit = if (fails) throw new IOException()
      override def write(b: Array[Byte], off: Int, len: Int): Unit =
        if (fails) throw new IOException()
    }
    val input = msg(100)
    val out = new DigestOutputStream(sink, MessageDigest.getInstance("SHA-256"))
    assertThrows(classOf[IOException], out.write(input(0) & 0xff))
    assertThrows(classOf[IOException], out.write(input, 1, 99))
    fails = false
    out.write(input(0) & 0xff)
    out.write(input, 1, 99)
    assertArrayEquals(
      MessageDigest.getInstance("SHA-256").digest(input),
      out.getMessageDigest().digest()
    )
  }
}

object MessageDigestTest {
  val algorithms = Seq(
    "MD5",
    "SHA-1",
    "SHA-224",
    "SHA-256",
    "SHA-384",
    "SHA-512",
    "SHA-512/224",
    "SHA-512/256"
  )

  /** A message whose bytes are `i * 7 + 3`. */
  def msg(n: Int): Array[Byte] = Array.tabulate(n)(i => (i * 7 + 3).toByte)

  def hex(bytes: Array[Byte]): String = {
    val sb = new StringBuilder
    bytes.foreach { b =>
      sb.append(Character.forDigit((b >> 4) & 0xf, 16))
      sb.append(Character.forDigit(b & 0xf, 16))
    }
    sb.toString
  }

  private val bits448 =
    "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"
  private val bits896 =
    "abcdefghbcdefghicdefghijdefghijkefghijklfghijklmghijklmn" +
      "hijklmnoijklmnopjklmnopqklmnopqrlmnopqrsmnopqrstnopqrstu"

  /** Digests of "abc", an example in RFC 1321 and FIPS 180. */
  val abc: Map[String, String] = Map(
    "MD5" -> "900150983cd24fb0d6963f7d28e17f72",
    "SHA-1" -> "a9993e364706816aba3e25717850c26c9cd0d89d",
    "SHA-224" -> "23097d223405d8228642a477bda255b32aadbce4bda0b3f7e36c9da7",
    "SHA-256" -> (
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    ),
    "SHA-384" -> (
      "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed" +
        "8086072ba1e7cc2358baeca134c825a7"
    ),
    "SHA-512" -> (
      "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
        "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"
    ),
    "SHA-512/224" -> "4634270f707b6a54daae7530460842e20e37ed265ceee9a43e8924aa",
    "SHA-512/256" -> (
      "53048e2681941ef99b2e29b76b4c7dabe4c2d0c634fc6d46e0e2f13107e7af23"
    )
  )

  /** Digests of `bits448`, an example in FIPS 180. */
  val ofBits448: Map[String, String] = Map(
    "MD5" -> "8215ef0796a20bcaaae116d3876c664a",
    "SHA-1" -> "84983e441c3bd26ebaae4aa1f95129e5e54670f1",
    "SHA-224" -> "75388b16512776cc5dba5da1fd890150b0c6455cb4f58b1952522525",
    "SHA-256" -> (
      "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
    ),
    "SHA-384" -> (
      "3391fdddfc8dc7393707a65b1b4709397cf8b1d162af05abfe8f450de5f36bc6" +
        "b0455a8520bc4e6f5fe95b1fe3c8452b"
    ),
    "SHA-512" -> (
      "204a8fc6dda82f0a0ced7beb8e08a41657c16ef468b228a8279be331a703c335" +
        "96fd15c13b1b07f9aa1d3bea57789ca031ad85c7a71dd70354ec631238ca3445"
    ),
    "SHA-512/224" -> "e5302d6d54bb242275d1e7622d68df6eb02dedd13f564c13dbda2174",
    "SHA-512/256" -> (
      "bde8e1f9f19bb9fd3406c90ec6bc47bd36d8ada9f11880dbc8a22a7078b6a461"
    )
  )

  /** Digests of `bits896`, an example in FIPS 180. */
  val ofBits896: Map[String, String] = Map(
    "MD5" -> "03dd8807a93175fb062dfb55dc7d359c",
    "SHA-1" -> "a49b2446a02c645bf419f995b67091253a04a259",
    "SHA-224" -> "c97ca9a559850ce97a04a96def6d99a9e0e0e2ab14e6b8df265fc0b3",
    "SHA-256" -> (
      "cf5b16a778af8380036ce59e7b0492370b249b11e8f07a51afac45037afee9d1"
    ),
    "SHA-384" -> (
      "09330c33f71147e83d192fc782cd1b4753111b173b3b05d22fa08086e3b0f712" +
        "fcc7c71a557e2db966c3e9fa91746039"
    ),
    "SHA-512" -> (
      "8e959b75dae313da8cf4f72814fc143f8f7779c6eb9f7fa17299aeadb6889018" +
        "501d289e4900f7e4331b99dec4b5433ac7d329eeb6dd26545e96e55b874be909"
    ),
    "SHA-512/224" -> "23fec5bb94d60b23308192640b0c453335d664734fe40e7268674af9",
    "SHA-512/256" -> (
      "3928e184fb8690f840da3988121d31be65cb9d3ef83ee6146feac861e19b563a"
    )
  )

  /** Digests of a million of "a", an example in FIPS 180. */
  val millionOfA: Map[String, String] = Map(
    "MD5" -> "7707d6ae4e027c70eea2a935c2296f21",
    "SHA-1" -> "34aa973cd4c4daa4f61eeb2bdbad27316534016f",
    "SHA-224" -> "20794655980c91d8bbb4c1ea97618a4bf03f42581948b2ee4ee7ad67",
    "SHA-256" -> (
      "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"
    ),
    "SHA-384" -> (
      "9d0e1809716474cb086e834e310a4a1ced149e9c00f248527972cec5704c2a5b" +
        "07b8b3dc38ecc4ebae97ddd87f3d8985"
    ),
    "SHA-512" -> (
      "e718483d0ce769644e2e42c7bc15b4638e1f98b13b2044285632a803afa973eb" +
        "de0ff244877ea60a4cb0432ce577c31beb009c5c2c49aa2e4eadb217ad8cc09b"
    ),
    "SHA-512/224" -> "37ab331d76f0d36de422bd0edeb22a28accd487b7a8453ae965dd287",
    "SHA-512/256" -> (
      "9a59a052930187a97038cae692f30708aa6491923ef5194394dc68d56c74fb21"
    )
  )

  /** What `everyLength` computes, from OpenSSL. */
  val ofEveryLength: Map[String, String] = Map(
    "MD5" -> "4ce7b25e3986d481ae491611262b486d",
    "SHA-1" -> "366040f03ec1686867db762c58b64a768208a5f4",
    "SHA-224" -> "00eaad03268ef5e3e73dbd80c1294354434195e5798a0291e6b1cb9d",
    "SHA-256" -> (
      "c1c66164b40df42f09b38d8df8df3eedf12afc395d835c015006e34a1785d350"
    ),
    "SHA-384" -> (
      "d5aafc50225dfb137ea7356701a5f34de37c86cbfd7f620ac1cffbe8eaa13506" +
        "6c4cf8b81a9c2c6618c465689b7959a6"
    ),
    "SHA-512" -> (
      "938d03763f7cc7759c3e8dd17c88e71d564e39b2551078d28c3d102218144cd3" +
        "8c7cbbc6bd202883c7a792b16462f6b3172d7c9bbad3460505511342030b12b5"
    ),
    "SHA-512/224" -> "e6542d7f71d419c6f44b4739152e75566eb539a1e9c893a4cc94b0cb",
    "SHA-512/256" -> (
      "ffc5acb7a40a41e30418c1416beaed1d0a72c3e23dc6a1851d4459ef20c40efe"
    )
  )
}
