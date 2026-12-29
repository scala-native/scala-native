package org.scalanative.testsuite.javalib.security

import java.io._
import java.nio.ByteBuffer
import java.security._
import java.util.Arrays

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Digests against examples of the specifications, and the outputs of JDK 25
 *  and OpenSSL.
 */
class MessageDigestTest {
  import MessageDigestTest._

  @Test def digestVectors(): Unit =
    vectors.foreach {
      case (alg, n, expected) =>
        assertEquals(
          s"$alg of $n bytes",
          expected,
          hex(MessageDigest.getInstance(alg).digest(msg(n)))
        )
    }

  @Test def examplesOfSpecifications(): Unit =
    algorithms.foreach { alg =>
      def digest(s: String) =
        hex(MessageDigest.getInstance(alg).digest(s.getBytes("US-ASCII")))
      assertEquals(alg, abc(alg), digest("abc"))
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

  @Test def clonesDoNotShareState(): Unit =
    algorithms.foreach { alg =>
      val md = MessageDigest.getInstance(alg)
      md.update(msg(200), 0, 100)
      val copy = md.clone().asInstanceOf[MessageDigest]
      copy.update(msg(500))
      md.update(msg(200), 100, 100)
      assertArrayEquals(
        alg,
        MessageDigest.getInstance(alg).digest(msg(200)),
        md.digest()
      )
    }

  @Test def byteBuffers(): Unit =
    algorithms.foreach { alg =>
      val input = msg(300)
      val expected = MessageDigest.getInstance(alg).digest(input)
      val heap = MessageDigest.getInstance(alg)
      val heapBuffer = ByteBuffer.wrap(input, 10, 290)
      heap.update(input, 0, 10)
      heap.update(heapBuffer)
      assertEquals(300, heapBuffer.position())
      assertArrayEquals(s"$alg heap", expected, heap.digest())
      val direct = MessageDigest.getInstance(alg)
      val directBuffer = ByteBuffer.allocateDirect(300)
      directBuffer.put(input).flip()
      direct.update(directBuffer)
      assertEquals(0, directBuffer.remaining())
      assertArrayEquals(s"$alg direct", expected, direct.digest())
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

  @Test def digestLengths(): Unit = {
    val lengths = Seq(
      "MD5" -> 16,
      "SHA-1" -> 20,
      "SHA-224" -> 28,
      "SHA-256" -> 32,
      "SHA-384" -> 48,
      "SHA-512" -> 64,
      "SHA-512/224" -> 28,
      "SHA-512/256" -> 32
    )
    lengths.foreach {
      case (alg, n) =>
        val md = MessageDigest.getInstance(alg)
        assertEquals(alg, n, md.getDigestLength())
        assertEquals(alg, n, md.digest().length)
    }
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
    assertEquals(
      MessageDigest.getInstance("SHA-256").digest().toSeq,
      md.digest().toSeq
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

  /** The message of the vectors: `msg(n)(i) = i * 7 + 3`. */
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

  /** (algorithm, message length, digest) as computed by JDK 25. */
  val vectors: Seq[(String, Int, String)] = Seq(
    ("MD5", 0, "d41d8cd98f00b204e9800998ecf8427e"),
    ("MD5", 3, "c9aee4810523ef8658121b8d492c6b41"),
    ("MD5", 55, "52c0e574e1198de5fe3f8f11440dcb1b"),
    ("MD5", 56, "46c9907fc908ee68b1e7b8e71286a518"),
    ("MD5", 64, "7160b8fb5e9e4023d549c3971fbaeead"),
    ("MD5", 111, "13f00cb15f0c3fe588d1c17cde14b38f"),
    ("MD5", 112, "5fe6a9f76b541ec645559589da9a088a"),
    ("MD5", 128, "10b2da1a82f16d99a81a7203fe9f02cb"),
    ("MD5", 1000, "10046f077f2082ac19676b8079f1cb1a"),
    ("SHA-1", 0, "da39a3ee5e6b4b0d3255bfef95601890afd80709"),
    ("SHA-1", 3, "4201de9f98cb0a9b8cf52398be7802b55d45266a"),
    ("SHA-1", 55, "ddf57317ef34bfee3b6df83d359098930eb278bc"),
    ("SHA-1", 56, "a0d492bb0fc889d0eca3bc137066ab6f4f74f369"),
    ("SHA-1", 64, "bede92be29c3874e1b54ddc77988d606fc857a8e"),
    ("SHA-1", 111, "4a01b1272627e5be00f57bc3c3029c23a452e629"),
    ("SHA-1", 112, "54c08c2a0ed21de25e3d8606c3929454eb1d3f8b"),
    ("SHA-1", 128, "a09133e6730ffe899efb70204cb5646cd5dc24ee"),
    ("SHA-1", 1000, "4231a8a50a10fa9758db8ec71fdef855b751048a"),
    ("SHA-224", 0, "d14a028c2a3a2bc9476102bb288234c415a2b01f828ea62ac5b3e42f"),
    ("SHA-224", 3, "956a7e9eeefc4f6175e8cd337cd28a80f6a0a988b3fe0ed647b4a953"),
    ("SHA-224", 55, "703a7d6e61c83903b5db54ddf6dda2268211b47c90bbdac2ed306d8a"),
    ("SHA-224", 56, "850fef35478d7a94a417713dbded4a39c18be2b40e6f20f47066d306"),
    ("SHA-224", 64, "e480c1c21ffd3f109fc0cde0daf967c748932b64f8e259d98db17420"),
    (
      "SHA-224",
      111,
      "5d5ba2469a7db3e3d5b622bdefbb8fef5582222b0f3dd41db4b62075"
    ),
    (
      "SHA-224",
      112,
      "df564afcb13bf4a0b08d0d3132418ad63f523107e6003f3506167a5b"
    ),
    (
      "SHA-224",
      128,
      "6df983e89c8c13cecdfb5f16fc67792ae3c4d062df69124d889a396f"
    ),
    (
      "SHA-224",
      1000,
      "23729dacbd480285c5c68439e2fe22ca5611a63cd6c14d2ec5ae2c85"
    ),
    (
      "SHA-256",
      0,
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    ),
    (
      "SHA-256",
      3,
      "6ab0dba1f4f1dfbb37b4f9eeb092c09fca4900ad32bdcd147d8dde35d6c87c35"
    ),
    (
      "SHA-256",
      55,
      "e7313d333c272e639f790978283f9eb392e843d0f29b7016828bb1daa4aac70b"
    ),
    (
      "SHA-256",
      56,
      "4324d65f3c103567f5589c710bc08f8523f929a9272e3af36fc968e52abc6c27"
    ),
    (
      "SHA-256",
      64,
      "39e3d7b6b5d075d37d053ad89b24b41bef4f3c29760c84447cab3f3be1882241"
    ),
    (
      "SHA-256",
      111,
      "67d9492e628fd376e0b2efec8ca2b99b123e202cf620deb270728df979b2f73e"
    ),
    (
      "SHA-256",
      112,
      "96b928cff8528dbb99602c709a65b846cb6467acb8b722f0d758e4dc27bfc508"
    ),
    (
      "SHA-256",
      128,
      "d2742f1f4ac6bb7ca2b239ee18402ba8b3f9f8e652d2a72973c2b9ba11c08cf6"
    ),
    (
      "SHA-256",
      1000,
      "1e9bc38cbf860b9ec31918b065f9b52476c549a782e0e7990bed8ce3868d2371"
    ),
    (
      "SHA-384",
      0,
      "38b060a751ac96384cd9327eb1b1e36a21fdb71114be07434c0cc7bf63f6e1da274edebfe76f65fbd51ad2f14898b95b"
    ),
    (
      "SHA-384",
      3,
      "de5060203c58b419f136c17666d339a05705575827e3600f0475f6fb3089870aede26c5a0903dea5938bcded4ee9e619"
    ),
    (
      "SHA-384",
      55,
      "fc2728f452750d08b5dbad1aea53202e7fc19c06894d13e36c433b0444a899277c49f16e0577c03db0f0605578836ef6"
    ),
    (
      "SHA-384",
      56,
      "6c969a865f38d2eaac60b7963a84c97ba27bcb76e589cbe1e2e89ead6aee4ad0337a4268f054be49c604ddd99692036d"
    ),
    (
      "SHA-384",
      64,
      "99d26430f561864c2f7d90b68650b960c86c85d6bf7f54ceeee404bdd59663a7f05588b5c750b862a2a24f6a9ad4c050"
    ),
    (
      "SHA-384",
      111,
      "341388a9dc2275074e90cf394323761919761c805fd9e370977c9966a0e8c81a52135f02577670b0071638a4a26dbc31"
    ),
    (
      "SHA-384",
      112,
      "619cc5d06138526d70659eccf602d197e63e1050e22039a7feb40a30a5b2b08fb03729e291df12f8c576e6f1cd8af22a"
    ),
    (
      "SHA-384",
      128,
      "e8480e9c4dd90f88104a79cbaccec48edbd798a142b4f241d726dc252f1502350e824c7d18dadd59d7d716919fb8f9bf"
    ),
    (
      "SHA-384",
      1000,
      "94c38db521ca733b8904c2d14b6e82d33dcfcc26e1318c579dbee1fc2f472019034e792263b9d46e90e700de2f6e7e91"
    ),
    (
      "SHA-512",
      0,
      "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e"
    ),
    (
      "SHA-512",
      3,
      "8853167ab14c043919981a6409307ef68b5b726f4b80dcab259daa24b7cabcb8b4bbfd3e2e36ed98465059661f672e6529cdcc673e7eabfa78dd3186745b112a"
    ),
    (
      "SHA-512",
      55,
      "14fd424b1fcadee624da946ab03f7e1def7c0d6e00f689594319881a26ff30b875ba4c622ac13100c8cc784c9c2eb23159aecbb4a02e3999062f551193e2b256"
    ),
    (
      "SHA-512",
      56,
      "480fa85be41ef55a41208ca28ffc8743c91cf7d24758defe6f95bfb16de614fc86b701034896b047dd571de4318853d80e0809df162f1752cb26da6ddb94a0dd"
    ),
    (
      "SHA-512",
      64,
      "8f3cc30b3fb5bf963688a46488249248ac2c67f0f85a145233c6c1e3c16dcd1df634c07d1d31da02576f65b9cf64e1c3fdb318b689b8a14e2e9552bcf30fb133"
    ),
    (
      "SHA-512",
      111,
      "68cffa6d0d76f309c9ce0d35280939f8e25990c43b7b086ccdf709be35b07d4ddba599541ff2b1c19d34ea49aeafb9659adb7ac3c0b078bb30a22d57fc6687ef"
    ),
    (
      "SHA-512",
      112,
      "d0865c524d1dddf7c23b799c413f5adcd7caefd3f66a9b49750ec81066012c25a8bcf94ddea6dc525691673097ca40e0101e897fc97218cfdb0704084e2bef4b"
    ),
    (
      "SHA-512",
      128,
      "99b16f17aa0b969a5b8f08f367719d516e330ccd2660b6f0688ec031dbc783de50a1cd185a2568dba75070a2403d17d4741d163578515dfd2ff756ddfe4d47b1"
    ),
    (
      "SHA-512",
      1000,
      "00e36fccf193e59697a92b5ab24666ce6326d7fa16bf10832d0991ddc591112e9dfa6a636950ed9c4d67344a760654c2ff7785e1d60094d651038735b5dccabd"
    ),
    (
      "SHA-512/224",
      0,
      "6ed0dd02806fa89e25de060c19d3ac86cabb87d6a0ddd05c333b84f4"
    ),
    (
      "SHA-512/224",
      3,
      "eabf68aa4a516c09ea8d23ec0940dd7af21b95f92be93ea31c5ee849"
    ),
    (
      "SHA-512/224",
      55,
      "026515633b500846426580586fb1e595bd60ef2cc4cd5ff5a4b0f2b6"
    ),
    (
      "SHA-512/224",
      56,
      "1e762d098927df353509c467c81fb1b324b08a603ee382a70dedbd90"
    ),
    (
      "SHA-512/224",
      64,
      "470158d605a2f0cbfc616c51720b5a10893bd158ec950f077ef6745b"
    ),
    (
      "SHA-512/224",
      111,
      "3d129253d4ab49fc6068dd89a1d20ac62c1b9813e8c751599e55b2e9"
    ),
    (
      "SHA-512/224",
      112,
      "04bb9fe23acddc19212885e31154a8b013ffd1772e27a7254cb843e0"
    ),
    (
      "SHA-512/224",
      128,
      "f635f046846689502b92ab1c55f8511150b9bf221be32b3454d68dc4"
    ),
    (
      "SHA-512/224",
      1000,
      "b6c1c1e13c07e992f0df6a5c8e4c6c153f91516cfa051b9fbfa88514"
    ),
    (
      "SHA-512/256",
      0,
      "c672b8d1ef56ed28ab87c3622c5114069bdd3ad7b8f9737498d0c01ecef0967a"
    ),
    (
      "SHA-512/256",
      3,
      "3ebca6ae309ae6ee4154c7500c1773319fad8db1beeabcfb0f33b9544db51069"
    ),
    (
      "SHA-512/256",
      55,
      "8c12c6a555202a2f24eae9d29d5901bf14d8355b08fdd880b962813c30e2e50e"
    ),
    (
      "SHA-512/256",
      56,
      "d8d15e81e95d2c68bde6c76da58ff17930bcc53926ab3fae45d28c420e4f06cd"
    ),
    (
      "SHA-512/256",
      64,
      "f6fd50d9eff545c7d1810c1a6d31428de85a3584d974a3830775fd65fe2cb929"
    ),
    (
      "SHA-512/256",
      111,
      "32889a63b00e93a91df09b4292875c8e9ea2d30e482b2f5ab713396275e9378b"
    ),
    (
      "SHA-512/256",
      112,
      "468a00c6f938065156bfddf56b22592f569052587264673bc893e92cd1953953"
    ),
    (
      "SHA-512/256",
      128,
      "5e14bd0208397b56f5f1b3afb8e48bfcce3c7312684a46bbe9b210503680e547"
    ),
    (
      "SHA-512/256",
      1000,
      "14271b3d36ca983ae2da2693d995fe68412c0bd5394ec2f05b763586db6e24fd"
    )
  )
}
