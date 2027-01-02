// Ported from Scala.js, revision c473689, dated 06.05.2021

// scalastyle:off line.size.limit
/*
 * Ported by Alistair Johnson from
 * https://github.com/gwtproject/gwt/blob/master/user/test/com/google/gwt/emultest/java/math/BigIntegerNotTest.java
 */
// scalastyle:on line.size.limit

package org.scalanative.testsuite.javalib.math

import java.math.BigInteger

import org.junit.Assert._
import org.junit.Test

class BigIntegerNotTest {

  @Test def testAndNotNegNegFirstLonger(): Unit = {
    val aBytes = Array[Byte](-128, 9, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35,
      26, -117, 23, 87, -25, -75)
    val bBytes =
      Array[Byte](-2, -3, -4, -4, 5, 14, 23, 39, 48, 57, 66, 5, 14, 23)
    val aSign = -1
    val bSign = -1
    val rBytes = Array[Byte](73, -92, -48, 4, 12, 6, 4, 32, 48, 64, 0, 8, 2)
    val aNumber = new BigInteger(aSign, aBytes)
    val bNumber = new BigInteger(bSign, bBytes)
    val result = aNumber.andNot(bNumber)
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(1, result.signum())
  }

  @Test def testAndNotPosPosFirstLonger(): Unit = {
    val aBytes = Array[Byte](-128, 9, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35,
      26, -117, 23, 87, -25, -75)
    val bBytes =
      Array[Byte](-2, -3, -4, -4, 5, 14, 23, 39, 48, 57, 66, 5, 14, 23)
    val aSign = 1
    val bSign = 1
    val rBytes = Array[Byte](0, -128, 9, 56, 100, 0, 0, 1, 1, 90, 1, -32, 0, 10,
      -126, 21, 82, -31, -96)
    val aNumber = new BigInteger(aSign, aBytes)
    val bNumber = new BigInteger(bSign, bBytes)
    val result = aNumber.andNot(bNumber)
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(1, result.signum())
  }

  @Test def testAndNotPosPosFirstShorter(): Unit = {
    val aBytes =
      Array[Byte](-2, -3, -4, -4, 5, 14, 23, 39, 48, 57, 66, 5, 14, 23)
    val bBytes = Array[Byte](-128, 9, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35,
      26, -117, 23, 87, -25, -75)
    val aSign = 1
    val bSign = 1
    val rBytes = Array[Byte](73, -92, -48, 4, 12, 6, 4, 32, 48, 64, 0, 8, 2)
    val aNumber = new BigInteger(aSign, aBytes)
    val bNumber = new BigInteger(bSign, bBytes)
    val result = aNumber.andNot(bNumber)
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(1, result.signum())
  }

  @Test def testNegPosFirstLonger(): Unit = {
    val aBytes = Array[Byte](-128, 9, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35,
      26, -117, 23, 87, -25, -75)
    val bBytes =
      Array[Byte](-2, -3, -4, -4, 5, 14, 23, 39, 48, 57, 66, 5, 14, 23)
    val aSign = -1
    val bSign = 1
    val rBytes = Array[Byte](-1, 127, -10, -57, -101, 1, 2, 2, 2, -96, -16, 8,
      -40, -59, 68, -88, -88, 16, 72)
    val aNumber = new BigInteger(aSign, aBytes)
    val bNumber = new BigInteger(bSign, bBytes)
    val result = aNumber.andNot(bNumber)
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(-1, result.signum())
  }

  @Test def testNotNeg(): Unit = {
    val aBytes =
      Array[Byte](-128, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35, 26, -117)
    val aSign = -1
    val rBytes =
      Array[Byte](0, -128, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35, 26, -118)
    val aNumber = new BigInteger(aSign, aBytes)
    val result = aNumber.not()
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(1, result.signum())
  }

  @Test def testNotOne(): Unit = {
    val rBytes = Array[Byte](-2)
    val aNumber = BigInteger.ONE
    val result = aNumber.not()
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(-1, result.signum())
  }

  @Test def testNotPos(): Unit = {
    val aBytes =
      Array[Byte](-128, 56, 100, -2, -76, 89, 45, 91, 3, -15, 35, 26, -117)
    val aSign = 1
    val rBytes = Array[Byte](-1, 127, -57, -101, 1, 75, -90, -46, -92, -4, 14,
      -36, -27, 116)
    val aNumber = new BigInteger(aSign, aBytes)
    val result = aNumber.not()
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(-1, result.signum())
  }

  @Test def testNotSpecialCase(): Unit = {
    val aBytes = Array[Byte](-1, -1, -1, -1)
    val aSign = 1
    val rBytes = Array[Byte](-1, 0, 0, 0, 0)
    val aNumber = new BigInteger(aSign, aBytes)
    val result = aNumber.not()
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(-1, result.signum())
  }

  @Test def testNotZero(): Unit = {
    val rBytes = Array[Byte](-1)
    val aNumber = BigInteger.ZERO
    val result = aNumber.not()
    var resBytes = Array.ofDim[Byte](rBytes.length)
    resBytes = result.toByteArray()
    for (i <- 0 until resBytes.length) {
      assertEquals(rBytes(i), resBytes(i))
    }
    assertEquals(-1, result.signum())
  }

  // The low digits of the result are zeros, so the carry of the two's complement
  // goes on past the end of the shorter number.
  @Test def testAndNotNegPosLowDigitsZero(): Unit = {
    def check(a: String, b: String, expected: String): Unit =
      assertEquals(
        s"$a &~ $b",
        new BigInteger(expected),
        new BigInteger(a).andNot(new BigInteger(b))
      )
    // the positive number is longer
    check("-4294967296", "18446744073709551615", "-18446744073709551616")
    check("-4294967295", "36893488147419103231", "-36893488147419103232")
    // the negative number is longer
    check("-18446744073709551615", "1", "-18446744073709551616")
    check("-18446744073709551617", "4294967295", "-18446744078004518912")
    // same length
    check("-4294967295", "1", "-4294967296")
  }

  @Test def testNotNegPowerOfTwo(): Unit = {
    // the result has fewer digits than the operand
    assertEquals(
      new BigInteger("4294967295"),
      new BigInteger("-4294967296").not()
    )
    assertEquals(
      new BigInteger("18446744073709551615"),
      new BigInteger("-18446744073709551616").not()
    )
  }
}
