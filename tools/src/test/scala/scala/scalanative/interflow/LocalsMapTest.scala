package scala.scalanative
package interflow

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Test

class LocalsMapTest {
  private def value(id: Long): nir.Val = nir.Val.Long(id)

  private def entries(map: LocalsMap): Seq[(Long, nir.Val)] = {
    val result = Seq.newBuilder[(Long, nir.Val)]
    map.foreach((local, value) => result += ((local.id, value)))
    result.result()
  }

  // Ids of locals and of the variables, which are negative
  private def ids(count: Int, seed: Int): Seq[Long] = {
    val random = new scala.util.Random(seed)
    Seq.fill(count)(random.nextInt(4 * count + 1).toLong - count).distinct
  }

  @Test def holdsTheLastValueOfEachLocal(): Unit = {
    val random = new scala.util.Random(1)
    val map = LocalsMap.empty
    val expected = mutable.Map.empty[Long, nir.Val]
    (0 until 5000).foreach { _ =>
      val id = random.nextInt(700).toLong - 100
      val v = value(random.nextInt())
      map(nir.Local(id)) = v
      expected(id) = v
      if (random.nextInt(1500) == 0) {
        map.clear()
        expected.clear()
      }
      assertEquals(expected.size, map.size)
    }
    assertEquals(expected.toMap, entries(map).toMap)
    assertEquals(expected.size, entries(map).size)
    (-150L until 650L).foreach { id =>
      assertEquals(expected.getOrElse(id, null), map.getOrNull(nir.Local(id)))
      assertEquals(expected.contains(id), map.contains(nir.Local(id)))
    }
    assertThrows(
      classOf[NoSuchElementException],
      () => map(nir.Local(Long.MaxValue))
    )
  }

  /* The order of iteration decides the order of the phis of a merged block.
   * A copy must have the order that adding the entries of the map one by one
   * gives, whatever tables it would grow through.
   */
  @Test def copyHasTheOrderOfAddingItsEntries(): Unit =
    (0 to 700).foreach { count =>
      val map = LocalsMap.empty
      ids(count, seed = count).foreach(id => map(nir.Local(id)) = value(id))
      if (count % 7 == 0) {
        // Leaves deleted entries behind
        map.clear()
        ids(count / 2, seed = -count).foreach { id =>
          map(nir.Local(id)) = value(id)
        }
      }

      val added = LocalsMap.empty
      map.foreach((local, value) => added(local) = value)
      val copy = map.clone()
      assertEquals(s"$count locals", entries(added), entries(copy))
      assertEquals(map, copy)
      assertEquals(map.hashCode(), copy.hashCode())

      // The copy is a map of its own, with room for more entries
      (10000L until 10100L).foreach(id => copy(nir.Local(id)) = value(id))
      assertEquals(map.size + 100, copy.size)
      assertNotEquals(map, copy)
      map.foreach { (local, value) =>
        assertSame(value, copy.getOrNull(local))
      }
    }

  @Test def comparesEntries(): Unit = {
    val left = LocalsMap.empty
    val right = LocalsMap.empty
    (1L to 40L).foreach(id => left(nir.Local(id)) = value(id))
    (40L to 1L by -1L).foreach(id => right(nir.Local(id)) = value(id))
    assertEquals(left, right)
    right(nir.Local(7)) = value(8)
    assertNotEquals(left, right)

    val (keys, values) = left.entries()
    assertEquals(entries(left), keys.toSeq.zip(values.toSeq))
  }
}
