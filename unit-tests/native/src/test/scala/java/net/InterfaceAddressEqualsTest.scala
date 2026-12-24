package java.net

import org.junit.Assert._
import org.junit.Test

// In java.net, because the InterfaceAddress constructor is private[net]
class InterfaceAddressEqualsTest {

  private def ifAddress(
      lastByte: Int,
      broadcast: Option[Int],
      prefixLength: Int
  ): InterfaceAddress =
    new InterfaceAddress(
      InetAddress.getByAddress(Array[Byte](10, 0, 0, lastByte.toByte)),
      broadcast.map(b => Array[Byte](10, 0, 0, b.toByte)),
      prefixLength.toShort
    )

  @Test def equalValues(): Unit = {
    for (broadcast <- Seq(None, Some(255))) {
      val a = ifAddress(1, broadcast, 24)
      val b = ifAddress(1, broadcast, 24)
      assertEquals(a, b)
      assertEquals(a.hashCode(), b.hashCode())
    }
  }

  @Test def differentValues(): Unit = {
    val a = ifAddress(1, Some(255), 24)
    assertNotEquals(a, ifAddress(2, Some(255), 24))
    assertNotEquals(a, ifAddress(1, Some(127), 24))
    assertNotEquals(a, ifAddress(1, None, 24))
    assertNotEquals(ifAddress(1, None, 24), a)
    assertNotEquals(a, ifAddress(1, Some(255), 25))
    assertFalse(a.equals(null))
  }

  @Test def differentValuesWithSameHashCode(): Unit = {
    val a = ifAddress(1, None, 24 + 31 * 31)
    val b = ifAddress(2, None, 24)
    assertEquals(a.hashCode(), b.hashCode())
    assertNotEquals(a, b)
  }
}
