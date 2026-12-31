package scala

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion

class HashCodeTest {
  case class MyData(string: String, num: Int)

  def scala212: Boolean = scalaVersion.startsWith("2.12.")

  @Test def hashCodeOfStringMatchesScalaJVM(): Unit = {
    assertTrue("hello".hashCode == 99162322)
  }

  @Test def hashOfPrimitivesMatchesHashOfBoxedValues(): Unit = {
    val values =
      Seq(0, 1, -1, 127, -128, 32767, -32768, 65535, Int.MaxValue, Int.MinValue)
    for (i <- values) {
      assertEquals(i.##, (i: Any).##)
      assertEquals(i.toShort.##, (i.toShort: Any).##)
      assertEquals(i.toByte.##, (i.toByte: Any).##)
      assertEquals(i.toChar.##, (i.toChar: Any).##)
      assertEquals(i.toShort.toInt, i.toShort.##)
      assertEquals(i.toByte.toInt, i.toByte.##)
      assertEquals(i.toChar.toInt, i.toChar.##)
    }
    for (l <- Seq(0L, -1L, Int.MaxValue + 1L, Long.MinValue)) {
      assertEquals(l.##, (l: Any).##)
      assertEquals(l.toDouble.##, (l.toDouble: Any).##)
    }
    assertEquals(1.##, (1.0: Any).##)
    assertEquals(0, (null: Any).##)
    assertEquals(true.hashCode, true.##)
    assertEquals(false.hashCode, false.##)
  }

  @Test def hashCodeOfCaseClassMatchesScalaJVM(): Unit = {
    val expectedHashCode =
      if (scala212) -1824015247
      else -715875225
    assertTrue(MyData("hello", 12345).hashCode == expectedHashCode)
  }

}
