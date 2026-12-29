/* Ported from Scala.js, revision ec95c6f, dated 2026-04-10
 * Originally ported from Scala.js, revision c473689, dated 06.05.2021
 */

// scalastyle:off line.size.limit
/*
 * Ported by Alistair Johnson from
 * https://github.com/gwtproject/gwt/blob/master/user/test/com/google/gwt/emultest/java/math/BigIntegerXorTest.java
 */
// scalastyle:on line.size.limit

package org.scalanative.testsuite.javalib.math

import java.math.BigInteger

import org.junit.Assert._
import org.junit.Test

class BigIntegerXorTest {

  @Test def testNegNegFirstLonger(): Unit = {
    val numA = "-2837462783428374767845648748973847593874837948575684767"
    val numB = "-293478573489347658763745839457637"
    val res = "2837462783428374767845615168483972194300564226167553530"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegNegFirstShorter(): Unit = {
    val numA = "-293478573489347658763745839457637"
    val numB = "-2837462783428374767845648748973847593874837948575684767"
    val res = "2837462783428374767845615168483972194300564226167553530"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegNegFirstSmall(): Unit = {
    val numB = "-2837462783428374767845648748973847593874837948575684767"
    val res = "2837462783428374767845648748973847593874837948575705660"
    val aNumber = BigInteger.valueOf(-29347L)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(new BigInteger(res), result)
  }

  @Test def testNegNegSameLength(): Unit = {
    val numA = "-283746278342837476784564875684767"
    val numB = "-293478573489347658763745839457637"
    val res = "71412358434940908477702819237626"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegPos(): Unit = {
    val numA = "-27384627835298756289327365"
    val numB = "0"
    val res = "-27384627835298756289327365"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegPosFirstLonger(): Unit = {
    val numA = "-2837462783428374767845648748973847593874837948575684767"
    val numB = "293478573489347658763745839457637"
    val res = "-2837462783428374767845615168483972194300564226167553532"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegPosFirstShorter(): Unit = {
    val numA = "-293478573489347658763745839457637"
    val numB = "2837462783428374767845648748973847593874837948575684767"
    val res = "-2837462783428374767845615168483972194300564226167553532"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testNegPosSameLength(): Unit = {
    val numA = "-283746278342837476784564875684767"
    val numB = "293478573489347658763745839457637"
    val res = "-71412358434940908477702819237628"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  // SN: Issue5345 is Scala.js issue number, from sjs original
  @Test def testNegPosNegFirstNonZeroIsPosLength_Issue5345(): Unit = {
    val aNumber = BigInteger.valueOf(Long.MinValue)
    val bNumber = BigInteger.ONE
    val result = aNumber.xor(bNumber)
    assertEquals(new BigInteger("-9223372036854775807"), result)
  }

  @Test def testNegPosPosFirstNonZeroIsNegLength_Issue5345(): Unit = {
    val aNumber = BigInteger.valueOf(Long.MinValue).negate()
    val bNumber = BigInteger.valueOf(-5L)
    val result = aNumber.xor(bNumber)
    assertEquals(new BigInteger("-9223372036854775813"), result)
  }

  @Test def testOneOne(): Unit = {
    val numA = "1"
    val numB = "1"
    val res = "0"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosNegFirstLonger(): Unit = {
    val numA = "2837462783428374767845648748973847593874837948575684767"
    val numB = "-293478573489347658763745839457637"
    val res = "-2837462783428374767845615168483972194300564226167553532"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosNegFirstShorter(): Unit = {
    val numA = "293478573489347658763745839457637"
    val numB = "-2837462783428374767845648748973847593874837948575684767"
    val res = "-2837462783428374767845615168483972194300564226167553532"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosNegSameLength(): Unit = {
    val numA = "283746278342837476784564875684767"
    val numB = "-293478573489347658763745839457637"
    val res = "-71412358434940908477702819237628"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosPosFirstLonger(): Unit = {
    val numA = "2837462783428374767845648748973847593874837948575684767"
    val numB = "293478573489347658763745839457637"
    val res = "2837462783428374767845615168483972194300564226167553530"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosPosFirstShorter(): Unit = {
    val numA = "293478573489347658763745839457637"
    val numB = "2837462783428374767845648748973847593874837948575684767"
    val res = "2837462783428374767845615168483972194300564226167553530"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosPosFirstSmall(): Unit = {
    val numB = "2837462783428374767845648748973847593874837948575684767"
    val res = "2837462783428374767845648748973847593874837948575441657"
    val aNumber = BigInteger.valueOf(293478L)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(new BigInteger(res), result)
  }

  @Test def testPosPosSameLength(): Unit = {
    val numA = "283746278342837476784564875684767"
    val numB = "293478573489347658763745839457637"
    val res = "71412358434940908477702819237626"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testPosZero(): Unit = {
    val numA = "27384627835298756289327365"
    val numB = "0"
    val res = "27384627835298756289327365"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testZeroNeg(): Unit = {
    val numA = "0"
    val numB = "-27384627835298756289327365"
    val res = "-27384627835298756289327365"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testZeroOne(): Unit = {
    val numA = "0"
    val numB = "1"
    val res = "1"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testZeroPos(): Unit = {
    val numA = "0"
    val numB = "27384627835298756289327365"
    val res = "27384627835298756289327365"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  @Test def testZeroZero(): Unit = {
    val numA = "0"
    val numB = "0"
    val res = "0"
    val aNumber = new BigInteger(numA)
    val bNumber = new BigInteger(numB)
    val result = aNumber.xor(bNumber)
    assertEquals(result.toString, res)
  }

  // The low digits of the result are zeros, so the carry of the two's complement
  // goes on past the end of the shorter number.
  @Test def testPosNegLowDigitsZero(): Unit = {
    checkPosNeg("4294967294", "-2", "-4294967296")
    checkPosNeg("18446744073709551614", "-2", "-18446744073709551616")
    checkPosNeg("36893488147419103230", "-2", "-36893488147419103232")
    checkPosNeg("1", "-18446744073709551615", "-18446744073709551616")
  }

  @Test def testPosEndsBeforeFirstNonzeroDigitOfNeg(): Unit = {
    checkPosNeg("2147483648", "-18446744073709551616", "-18446744071562067968")
    checkPosNeg(
      "2",
      "-340282366802096219673531356967742734336",
      "-340282366802096219673531356967742734334"
    )
  }

  private def checkPosNeg(pos: String, neg: String, expected: String): Unit = {
    val x = new BigInteger(pos)
    val y = new BigInteger(neg)
    val res = new BigInteger(expected)
    assertEquals(s"$pos ^ $neg", res, x.xor(y))
    assertEquals(s"$neg ^ $pos", res, y.xor(x))
  }
}
