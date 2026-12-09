package org.scalanative.testsuite.javalib.util

import java.util._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.CollectionConverters._

import ArrayListApiTest.RangeList

/* Native only: Scala Native accepts removeRange(-1, -1) as a no-op. The
 * javadoc requires IndexOutOfBoundsException for fromIndex < 0, and the JDK
 * throws it.
 */
class ArrayListRemoveRangeTest {
  @Test def removeRangeFromToIndenticalInvalidIndices(): Unit = {
    val aList = new RangeList[Int](Seq(-175, 24, 7, 44).toJavaList)
    val expected = new ArrayList[Int](Seq(-175, 24, 7, 44).toJavaList) // ibid.

    aList.removeRange(-1, -1)

    assertTrue(s"result: $aList != expected: $expected", aList == expected)
  }
}
