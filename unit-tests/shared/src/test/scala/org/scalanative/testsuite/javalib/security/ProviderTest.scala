package org.scalanative.testsuite.javalib.security

import java.security._
import java.{util => ju}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ProviderTest {
  import ProviderTest._

  @Test def providerErrors(): Unit = {
    val noSuch = assertThrows(
      classOf[NoSuchProviderException],
      MessageDigest.getInstance("SHA-1", "NoSuchProvider")
    )
    assertEquals("no such provider: NoSuchProvider", noSuch.getMessage())
    assertThrows(
      classOf[IllegalArgumentException],
      MessageDigest.getInstance("SHA-1", null: String)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      MessageDigest.getInstance("SHA-1", "")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      MessageDigest.getInstance("SHA-1", null: Provider)
    )
    val p = new TestProvider("SN-Errors")
    assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("NoSuch", p)
    )
    assertThrows(
      classOf[NullPointerException],
      MessageDigest.getInstance(null, p)
    )
    // The algorithm is checked before the provider
    assertThrows(
      classOf[NullPointerException],
      MessageDigest.getInstance(null, "NoSuchProvider")
    )
    assertThrows(
      classOf[NullPointerException],
      MessageDigest.getInstance(null, "")
    )
  }

  @Test def builtinAlgorithms(): Unit = {
    val names = Security.getAlgorithms("messagedigest")
    MessageDigestTest.algorithms.foreach(alg =>
      assertTrue(alg, names.contains(alg))
    )
  }

  @Test def providerWhichIsNotInstalled(): Unit = {
    val p = new TestProvider("SN-NotInstalled")
    val md = MessageDigest.getInstance("sn-xor", p)
    assertSame(p, md.getProvider())
    assertEquals("sn-xor", md.getAlgorithm())
    assertEquals(1, md.getDigestLength())
    assertEquals(1 ^ 2 ^ 4, md.digest(Array[Byte](1, 2, 4))(0))
    // Only a MessageDigestSpi gets the requested name
    val named = MessageDigest.getInstance("sha-256", p)
    assertSame(p, named.getProvider())
    assertEquals("SHA-256", named.getAlgorithm())
    assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("SN-XOR")
    )
  }

  @Test def installedProvider(): Unit = {
    val p = new TestProvider("SN-Installed")
    assertTrue(Security.addProvider(p) > 1)
    try {
      assertEquals(-1, Security.addProvider(new TestProvider("SN-Installed")))
      assertSame(p, Security.getProvider("SN-Installed"))
      val md = MessageDigest.getInstance("SN-XOR")
      assertSame(p, md.getProvider())
      // The service only gives a MessageDigestSpi, which is wrapped
      md.update(Array[Byte](3, 5), 0, 2)
      val copy = md.clone().asInstanceOf[MessageDigest]
      md.update(9.toByte)
      assertEquals(3 ^ 5 ^ 9, md.digest()(0))
      assertEquals(3 ^ 5, copy.digest()(0))
      assertSame(p, copy.getProvider())
      assertEquals("SN-XOR", copy.getAlgorithm())
      assertTrue(
        Security.getAlgorithms("MessageDigest").contains("SN-XOR")
      )
    } finally Security.removeProvider("SN-Installed")
    assertNull(Security.getProvider("SN-Installed"))
    assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("SN-XOR")
    )
  }

  @Test def services(): Unit = {
    val p = new TestProvider("SN-Services")
    assertEquals("SN-Services", p.getName())
    assertEquals("1.0", p.getVersionStr())
    assertEquals("test provider", p.getInfo())
    val s = p.getService("MessageDigest", "SN-XOR")
    assertSame(s, p.getService("MessageDigest", "xor"))
    assertEquals("org.example.Xor", s.getClassName())
    assertEquals("Software", s.getAttribute("implementedin"))
    assertTrue(p.getServices().contains(s))
    assertNotEquals(p, new TestProvider("SN-Services2"))
    val withParameter = assertThrows(
      classOf[NoSuchAlgorithmException],
      p.getService("MessageDigest", "SN-MISSING").newInstance("parameter")
    )
    assertEquals(
      classOf[InvalidParameterException],
      withParameter.getCause().getClass()
    )
    // The class name of this one cannot be instantiated
    assertThrows(
      classOf[NoSuchAlgorithmException],
      MessageDigest.getInstance("SN-MISSING", p)
    )
    p.removeXor()
    assertNull(p.getService("MessageDigest", "XOR"))
    assertNull(p.getService("MessageDigest", "SN-XOR"))
    assertNotNull(p.getService("MessageDigest", "SHA-256"))
  }

  @Test def replacedService(): Unit = {
    val p = new TestProvider("SN-Replaced")
    p.replaceXor()
    assertEquals(
      "org.example.Other",
      p.getService("MessageDigest", "SN-XOR").getClassName()
    )
    // An alias of the previous service
    assertNull(p.getService("MessageDigest", "XOR"))
    assertEquals(3, p.getServices().size())
  }

  /** Providers may find services in their own way. */
  @Test def overriddenGetService(): Unit = {
    val p = new TestProvider("SN-Dynamic") {
      override def getService(tpe: String, algorithm: String) =
        if (algorithm == "SN-DYNAMIC") super.getService(tpe, "SN-XOR")
        else null
    }
    Security.addProvider(p)
    try assertSame(p, MessageDigest.getInstance("SN-DYNAMIC").getProvider())
    finally Security.removeProvider("SN-Dynamic")
  }

  @Test def clearedProvider(): Unit = {
    val p = new TestProvider("SN-Cleared")
    p.put("key", "value")
    p.clear()
    assertNull(p.getService("MessageDigest", "SN-XOR"))
    assertNull(p.getService("MessageDigest", "XOR"))
    assertTrue(p.getServices().isEmpty())
    assertNull(p.get("key"))
    assertEquals("SN-Cleared", p.getName())
    assertEquals("SN-Cleared", p.get("Provider.id name"))
    assertEquals(4, p.size())
  }

  @Test def versions(): Unit =
    Seq(
      "1.2" -> 1.2,
      "1.2.3" -> 1.2,
      "1.2-SNAPSHOT" -> 1.2,
      "1+7" -> 1.0,
      "1-2.3" -> 1.0,
      "-1" -> -1.0,
      "1..2" -> 1.0,
      "1.x" -> 0.0,
      "" -> 0.0,
      (null, 0.0)
    ).foreach {
      case (str, expected) =>
        val p = new Provider("SN-Version", str, "") {}
        assertEquals(str, expected, p.getVersion(), 0.0)
        assertEquals(str, p.getVersionStr())
    }

  /** A provider which cannot create its implementation is skipped, unless it is
   *  asked for.
   */
  @Test def failingProvider(): Unit = {
    val failing = new TestProvider("SN-Failing", "SN-FAILS")
    failing.replaceXor()
    val working = new TestProvider("SN-Working", "SN-FAILS")
    try {
      Security.addProvider(failing)
      assertThrows(
        classOf[NoSuchAlgorithmException],
        MessageDigest.getInstance("SN-FAILS")
      )
      Security.addProvider(working)
      assertSame(
        working,
        MessageDigest.getInstance("SN-FAILS").getProvider()
      )
      assertThrows(
        classOf[NoSuchAlgorithmException],
        MessageDigest.getInstance("SN-FAILS", "SN-Failing")
      )
    } finally {
      Security.removeProvider("SN-Failing")
      Security.removeProvider("SN-Working")
    }
  }

  @Test def positions(): Unit = {
    val first = new TestProvider("SN-Position1")
    val second = new TestProvider("SN-Position2")
    try {
      assertEquals(1, Security.insertProviderAt(second, 1))
      assertEquals(1, Security.insertProviderAt(first, 1))
      assertEquals(-1, Security.insertProviderAt(first, 2))
      val providers = Security.getProviders()
      assertSame(first, providers(0))
      assertSame(second, providers(1))
      assertSame(first, MessageDigest.getInstance("SN-XOR").getProvider())
    } finally {
      Security.removeProvider("SN-Position1")
      Security.removeProvider("SN-Position2")
    }
  }
}

object ProviderTest {

  /** XOR of all bytes, only a `MessageDigestSpi`. */
  final class XorSpi extends MessageDigestSpi with java.lang.Cloneable {
    private var x = 0
    override protected def engineGetDigestLength(): Int = 1
    override protected def engineUpdate(input: Byte): Unit = x ^= input
    override protected def engineUpdate(
        input: Array[Byte],
        offset: Int,
        len: Int
    ): Unit = {
      var i = offset
      while (i < offset + len) {
        x ^= input(i)
        i += 1
      }
    }
    override protected def engineDigest(): Array[Byte] = {
      val result = Array(x.toByte)
      x = 0
      result
    }
    override protected def engineReset(): Unit = x = 0
  }

  /** A digest of 0 for every input. */
  final class ConstantDigest extends MessageDigest("SHA-256") {
    override protected def engineUpdate(input: Byte): Unit = ()
    override protected def engineUpdate(
        input: Array[Byte],
        offset: Int,
        len: Int
    ): Unit = ()
    override protected def engineDigest(): Array[Byte] = new Array[Byte](32)
    override protected def engineReset(): Unit = ()
  }

  class TestProvider(name: String, xorAlgorithm: String = "SN-XOR")
      extends Provider(name, "1.0", "test provider") {
    private val xor = new Provider.Service(
      this,
      "MessageDigest",
      xorAlgorithm,
      "org.example.Xor",
      ju.Arrays.asList("XOR"),
      ju.Collections.singletonMap("ImplementedIn", "Software")
    ) {
      override def newInstance(constructorParameter: Object): Object =
        new XorSpi()
    }
    putService(xor)
    putService(
      new Provider.Service(
        this,
        "MessageDigest",
        "SHA-256",
        "org.example.Constant",
        null,
        null
      ) {
        override def newInstance(constructorParameter: Object): Object =
          new ConstantDigest()
      }
    )

    putService(service("SN-MISSING", "org.example.Missing"))

    private def service(algorithm: String, className: String) =
      new Provider.Service(
        this,
        "MessageDigest",
        algorithm,
        className,
        null,
        null
      )

    def removeXor(): Unit = removeService(xor)

    def replaceXor(): Unit =
      putService(service(xorAlgorithm, "org.example.Other"))
  }
}
