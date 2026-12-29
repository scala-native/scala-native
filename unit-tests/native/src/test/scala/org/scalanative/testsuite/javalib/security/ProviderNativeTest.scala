package org.scalanative.testsuite.javalib.security

import java.security._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** A provider which `ServiceLoader` finds, enabled in the `serviceProviders` of
 *  the test build.
 */
class ServiceLoadedProvider
    extends ProviderTest.TestProvider("SN-ServiceLoaded", "SN-LOADED-XOR")

/** A provider which `ServiceLoader` finds, but which cannot be created. */
class ThrowingProvider extends Provider("SN-Throwing", "1.0", "") {
  ThrowingProvider.attempts += 1
  throw new IllegalStateException("cannot be created")
}

object ThrowingProvider {
  var attempts = 0
}

/** The built-in digests are no provider and come before every provider. */
class ProviderNativeTest {

  @Test def builtinDigestsHaveNoProvider(): Unit =
    MessageDigestTest.algorithms.foreach { alg =>
      val md = MessageDigest.getInstance(alg)
      assertNull(alg, md.getProvider())
      assertEquals(alg, alg + " Message Digest", md.toString())
    }

  @Test def noProviderIsBuiltIn(): Unit = {
    assertNull(Security.getProvider("SUN"))
    assertThrows(
      classOf[NoSuchProviderException],
      MessageDigest.getInstance("SHA-256", "SUN")
    )
  }

  @Test def serviceLoadedProvider(): Unit = {
    val names = Security.getProviders().map(_.getName()).toSeq
    assertTrue(names.toString, names.contains("SN-ServiceLoaded"))
    // It comes after ThrowingProvider, which is skipped
    assertEquals(1, ThrowingProvider.attempts)
    assertFalse(names.toString, names.contains("SN-Throwing"))
    val md = MessageDigest.getInstance("SN-LOADED-XOR")
    assertEquals("SN-ServiceLoaded", md.getProvider().getName())
    assertEquals(
      "SN-LOADED-XOR Message Digest from SN-ServiceLoaded",
      md.toString()
    )
  }

  @Test def builtinDigestsComeFirst(): Unit = {
    val p = new ProviderTest.TestProvider("SN-First")
    assertEquals(1, Security.insertProviderAt(p, 1))
    try {
      assertNull(MessageDigest.getInstance("SHA-256").getProvider())
      // The provider's own SHA-256 is still there by its name
      assertSame(
        p,
        MessageDigest.getInstance("SHA-256", "SN-First").getProvider()
      )
      assertTrue(
        MessageDigest
          .getInstance("SHA-256", p)
          .isInstanceOf[ProviderTest.ConstantDigest]
      )
    } finally Security.removeProvider("SN-First")
  }
}
