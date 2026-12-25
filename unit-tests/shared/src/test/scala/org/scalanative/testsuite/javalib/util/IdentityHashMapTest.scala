// Ported from Scala.js commit: a6c1451 dated: 2021-10-16

package org.scalanative.testsuite.javalib.util

import java.lang.management.ManagementFactory
import java.lang.ref.{ReferenceQueue, WeakReference}
import java.util._
import java.{util => ju}

import scala.reflect.ClassTag

import org.junit.Assert.{assertThrows => _, _}
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.lang.ClassValueReachabilityTest
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import Utils._

class IdentityHashMapTest extends MapTest {
  import MapTest._

  override def factory: IdentityHashMapFactory = new IdentityHashMapFactory

  private val testObjCache = new ju.HashMap[Int, TestObj]()

  override def testObj(i: Int): TestObj = {
    val existing = testObjCache.get(i)
    if (existing ne null) {
      existing
    } else {
      val newTestObj = TestObj(i)
      testObjCache.put(i, newTestObj)
      newTestObj
    }
  }

  // Tests that check by value rather than identity (false negative tests)
  // Similar to tests already in MapTest (copied and modified)

  @Test def testIdentityMapWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    val key100 = TestObj(100)
    val val12345 = TestObj(12345)
    mp.put(key100, val12345)
    mp.put(testObj(100), testObj(12345))

    assertEquals(2, mp.size())
    assertTrue(testObj(12345) eq mp.get(testObj(100)))
    assertTrue(val12345 eq mp.get(key100))
    assertFalse(testObj(12345) eq mp.get(key100))
    assertFalse(val12345 eq mp.get(testObj(100)))
    assertTrue(mp.containsKey(testObj(100)))
    assertTrue(mp.containsKey(key100))
    assertTrue(mp.containsValue(testObj(12345)))
    assertTrue(mp.containsValue(val12345))

    val rem1 = mp.remove(testObj(100))
    assertTrue(rem1 eq testObj(12345))
    assertFalse(rem1 eq val12345)
    assertTrue(mp.containsKey(key100))
    assertFalse(mp.containsKey(testObj(100)))
    assertTrue(mp.containsValue(val12345))
    assertFalse(mp.containsValue(testObj(12345)))

    val rem2 = mp.remove(key100)
    assertFalse(rem2 eq testObj(12345))
    assertTrue(rem2 eq val12345)
    assertFalse(mp.containsKey(key100))
    assertFalse(mp.containsKey(testObj(100)))
    assertFalse(mp.containsValue(val12345))
    assertFalse(mp.containsValue(testObj(12345)))
    assertTrue(mp.isEmpty())
  }

  @Test def testIdentityEntrySetIsViewForQueriesWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    mp.put(testObj(5), null)
    mp.put(null, testObj(55))
    val entrySet = mp.entrySet()

    assertTrue(entrySet.contains(SIE(testObj(1), testObj(11))))
    assertFalse(entrySet.contains(SIE(testObj(1), TestObj(11))))
    assertFalse(entrySet.contains(SIE(TestObj(1), testObj(11))))

    assertTrue(entrySet.contains(SIE(testObj(5), null)))
    assertFalse(entrySet.contains(SIE(TestObj(5), null)))
    assertFalse(entrySet.contains(SIE(testObj(6), null)))

    assertTrue(entrySet.contains(SIE(null, testObj(55))))
    assertFalse(entrySet.contains(SIE(null, TestObj(55))))

    mp.put(testObj(3), testObj(33))

    // containsAll calls contains tested above

    val coll1 = TrivialImmutableCollection(
      SIE(testObj(1), testObj(11)),
      SIE(testObj(2), testObj(22)),
      SIE(testObj(3), testObj(33))
    )
    val coll1a = TrivialImmutableCollection(
      SIE(testObj(1), TestObj(11)),
      SIE(testObj(2), testObj(22)),
      SIE(testObj(3), testObj(33))
    )
    assertTrue(entrySet.containsAll(coll1))
    assertFalse(entrySet.containsAll(coll1a))
  }

  @Test def testIdentityEntrySetIsViewForRemoveWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    val entrySet = mp.entrySet()

    assertFalse(entrySet.isEmpty)
    assertFalse(mp.isEmpty)

    entrySet.clear()
    assertTrue(entrySet.isEmpty)
    assertTrue(mp.isEmpty)

    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    mp.put(null, testObj(55))
    mp.put(testObj(5), null)

    assertTrue(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(TestObj(1)))
    assertTrue(entrySet.remove(SIE(testObj(1), testObj(11))))
    assertFalse(entrySet.remove(SIE(testObj(2), TestObj(22))))
    assertFalse(entrySet.remove(SIE(testObj(2), testObj(44))))
    assertFalse(entrySet.remove(SIE(TestObj(5), null)))
    assertTrue(entrySet.remove(SIE(testObj(5), null)))

    mp.put(testObj(1), testObj(11))
    mp.put(testObj(3), testObj(33))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    // removeAll and retainAll include non Entry values

    entrySet.removeAll(
      TrivialImmutableCollection(
        SIE(testObj(1), TestObj(11)),
        SIE(testObj(2), testObj(22)),
        SIE(testObj(3), testObj(44)),
        TestObj(3),
        33
      )
    )

    assertTrue(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    mp.put(testObj(2), testObj(22))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    entrySet.retainAll(
      TrivialImmutableCollection(
        SIE(testObj(1), testObj(11)),
        SIE(testObj(2), testObj(22)),
        SIE(testObj(3), TestObj(33)),
        testObj(3),
        42
      )
    )

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertFalse(mp.containsKey(testObj(3)))

    val key1 = TestObj(1)
    val val11 = TestObj(11)
    mp.put(key1, val11)

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    entrySet.remove(SIE(testObj(1), testObj(11)))
    assertFalse(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    entrySet.remove(SIE(key1, TestObj(11)))
    assertFalse(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    entrySet.remove(SIE(key1, val11))
    assertFalse(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(key1))
  }

  @Test def testIdentityKeySetIsViewForQueriesWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), TestObj(11))
    mp.put(testObj(2), TestObj(22))
    val keySet = mp.keySet()

    assertTrue(keySet.contains(testObj(1)))
    assertFalse(keySet.contains(TestObj(1)))
    assertTrue(keySet.contains(testObj(2)))
    assertFalse(keySet.contains(TestObj(2)))
    assertFalse(keySet.contains(testObj(3)))

    mp.put(testObj(3), TestObj(33))

    assertTrue(keySet.contains(testObj(3)))
    assertFalse(keySet.contains(TestObj(3)))

    val coll1 = TrivialImmutableCollection(testObj(1), testObj(2), testObj(3))
    val coll1a = TrivialImmutableCollection(testObj(1), testObj(2), TestObj(3))
    assertTrue(keySet.containsAll(coll1))
    assertFalse(keySet.containsAll(coll1a))
  }

  @Test def testIdentityKeySetIsViewForRemoveWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), TestObj(11))
    mp.put(testObj(2), TestObj(22))
    val keySet = mp.keySet()

    assertFalse(keySet.isEmpty)
    assertFalse(mp.isEmpty)

    keySet.clear()

    assertTrue(keySet.isEmpty)

    assertTrue(mp.isEmpty)

    mp.put(testObj(1), TestObj(11))
    mp.put(testObj(2), TestObj(22))

    assertTrue(mp.containsKey(testObj(1)))
    keySet.remove(testObj(1))
    assertFalse(mp.containsKey(testObj(1)))

    mp.put(testObj(1), TestObj(11))
    mp.put(testObj(3), TestObj(33))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))
    assertFalse(mp.containsKey(TestObj(3)))

    val coll1 =
      TrivialImmutableCollection(testObj(1), TestObj(2), testObj(3), testObj(5))
    keySet.removeAll(coll1)

    assertFalse(mp.containsKey(testObj(1)))
    // Bulk removal matches with the argument's equality, as on the JDK
    assertFalse(mp.containsKey(testObj(2)))
    assertFalse(mp.containsKey(testObj(3)))

    mp.put(testObj(1), TestObj(11))
    mp.put(testObj(2), TestObj(22))
    mp.put(testObj(3), TestObj(33))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    val coll2 = TrivialImmutableCollection(testObj(1), testObj(2), TestObj(3))
    keySet.retainAll(coll2)

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))
    assertFalse(mp.containsKey(TestObj(3)))

    mp.put(null, TestObj(111))
    assertTrue(mp.containsKey(null))
    assertTrue(keySet.contains(null))
    assertTrue(keySet.remove(null))
    assertFalse(mp.containsKey(null))

    mp.put(testObj(4), null)
    assertTrue(mp.containsKey(testObj(4)))
    assertFalse(mp.containsKey(TestObj(4)))
    assertTrue(keySet.contains(testObj(4)))
    assertFalse(keySet.contains(TestObj(4)))
    assertFalse(keySet.remove(TestObj(4)))
    assertFalse(mp.containsKey(TestObj(4)))
    assertTrue(mp.containsKey(testObj(4)))
    assertTrue(keySet.contains(testObj(4)))
    assertTrue(keySet.remove(testObj(4)))
    assertFalse(mp.containsKey(testObj(4)))
    assertFalse(keySet.contains(testObj(4)))

    val key1 = TestObj(1)
    val val11 = TestObj(11)
    mp.put(key1, val11)
    mp.put(testObj(1), TestObj(11))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    keySet.remove(testObj(1))
    assertFalse(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    keySet.remove(key1)
    assertFalse(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(key1))
  }

  @Test def testIdentityValuesIsViewForQueriesWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    val values = mp.values()

    assertTrue(values.contains(testObj(11)))
    assertFalse(values.contains(TestObj(11)))
    assertTrue(values.contains(testObj(22)))
    assertFalse(values.contains(testObj(33)))

    mp.put(testObj(3), testObj(33))

    assertTrue(values.contains(testObj(33)))

    val coll1 =
      TrivialImmutableCollection(testObj(11), TestObj(22), testObj(33))
    assertFalse(values.containsAll(coll1))

    val coll2 = TrivialImmutableCollection(
      testObj(11),
      testObj(22),
      testObj(33),
      testObj(44)
    )
    assertFalse(values.containsAll(coll2))
  }

  @Test def testIdentityValuesIsViewForRemoveWithCustomObjects(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    mp.put(testObj(3), testObj(33))
    val values = mp.values()

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    assertTrue(values.remove(testObj(11)))
    assertTrue(values.remove(testObj(22)))
    assertFalse(values.remove(TestObj(33)))

    assertFalse(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    mp.put(testObj(3), testObj(33))

    val coll1 =
      TrivialImmutableCollection(testObj(11), testObj(22), TestObj(33))
    values.removeAll(coll1)

    assertFalse(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(testObj(2)))
    // Bulk removal matches with the argument's equality, as on the JDK
    assertFalse(mp.containsKey(testObj(3)))

    mp.put(testObj(1), testObj(11))
    mp.put(testObj(2), testObj(22))
    mp.put(testObj(3), testObj(33))

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    values.retainAll(
      TrivialImmutableCollection(testObj(11), testObj(22), TestObj(33))
    )

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(testObj(2)))
    assertTrue(mp.containsKey(testObj(3)))

    val key1 = TestObj(1)
    val val11 = TestObj(11)
    mp.put(key1, val11)

    assertTrue(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    values.remove(testObj(11))
    assertFalse(mp.containsKey(testObj(1)))
    assertTrue(mp.containsKey(key1))
    values.remove(val11)
    assertFalse(mp.containsKey(testObj(1)))
    assertFalse(mp.containsKey(key1))
  }

  @Test def viewBulkRemovalRejectsNullOnEmptyMap(): Unit = {
    val mp = factory.empty[TestObj, TestObj]
    val views: Seq[ju.Collection[_]] =
      Seq(mp.keySet(), mp.values(), mp.entrySet())
    for (view <- views) {
      assertThrows(classOf[NullPointerException], view.removeAll(null))
      assertThrows(classOf[NullPointerException], view.retainAll(null))
    }
  }

  // Distinct objects that are equal to each other
  private val (equalA, equalB) = (new String("equal"), new String("equal"))

  private def fill[M <: ju.Map[AnyRef, AnyRef]](m: M)(
      mappings: (AnyRef, AnyRef)*
  ): M = {
    for ((k, v) <- mappings) m.put(k, v)
    m
  }

  private def identityMap(mappings: (AnyRef, AnyRef)*) =
    fill(new IdentityHashMap[AnyRef, AnyRef]())(mappings: _*)

  private def hashMap(mappings: (AnyRef, AnyRef)*) =
    fill(new HashMap[AnyRef, AnyRef]())(mappings: _*)

  // `n` new keys, each mapped to its own value
  private def distinctMappings(n: Int): Seq[(AnyRef, AnyRef)] =
    Seq.tabulate(n)(i => (new Object, s"value $i"))

  private def toList[A](it: Iterator[A]): ju.List[A] = {
    val list = new ArrayList[A]()
    while (it.hasNext()) list.add(it.next())
    list
  }

  // Looks up every mapping, and checks that the views show the same ones
  private def assertMappings(
      map: ju.Map[AnyRef, AnyRef],
      expected: Seq[(AnyRef, AnyRef)]
  ): Unit = {
    assertEquals(expected.size, map.size())
    for ((k, v) <- expected) {
      assertTrue(map.containsKey(k))
      assertSame(v, map.get(k))
    }
    val entries = toList(map.entrySet().iterator())
    assertEquals(expected.size, entries.size())
    entries.forEach(e => assertSame(map.get(e.getKey()), e.getValue()))
    assertEquals(expected.size, toList(map.keySet().iterator()).size())
    assertEquals(expected.size, toList(map.values().iterator()).size())
  }

  @Test def equalsComparesValuesByReference(): Unit = {
    val k = new Object
    assertFalse(identityMap(k -> equalA).equals(hashMap(k -> equalB)))
    assertTrue(identityMap(k -> equalA).equals(hashMap(k -> equalA)))
    assertFalse(identityMap(k -> equalA).equals(identityMap(k -> equalB)))
    assertTrue(identityMap(k -> equalA).equals(identityMap(k -> equalA)))
    // The other map decides in the other direction
    assertTrue(hashMap(k -> equalB).equals(identityMap(k -> equalA)))

    assertFalse(
      identityMap(k -> equalA)
        .entrySet()
        .equals(hashMap(k -> equalB).entrySet())
    )
    assertTrue(
      hashMap(k -> equalB)
        .entrySet()
        .equals(identityMap(k -> equalA).entrySet())
    )
  }

  @Test def equalsComparesKeysByReference(): Unit = {
    val v = new Object
    assertFalse(identityMap(equalA -> v).equals(hashMap(equalB -> v)))
    assertTrue(identityMap(equalA -> v).equals(hashMap(equalA -> v)))
    assertFalse(identityMap(equalA -> v).equals(identityMap(equalB -> v)))

    assertFalse(
      identityMap(equalA -> v).keySet().equals(hashMap(equalB -> v).keySet())
    )
    assertTrue(
      hashMap(equalB -> v).keySet().equals(identityMap(equalA -> v).keySet())
    )
  }

  @Test def equalsDistinguishesNullFromMissing(): Unit = {
    val (k1, k2) = (new Object, new Object)
    assertFalse(identityMap(k1 -> null).equals(identityMap(k2 -> null)))
    assertFalse(identityMap((null, null)).equals(identityMap(k1 -> null)))
    assertTrue(identityMap((null, null)).equals(identityMap((null, null))))
    assertFalse(identityMap(k1 -> null).equals(identityMap()))
    assertTrue(identityMap().equals(hashMap()))
    assertFalse(identityMap().equals(null))
    assertFalse(identityMap().equals("not a map"))
  }

  @Test def equalMapsHaveEqualHashCodes(): Unit = {
    val mappings = distinctMappings(50) ++
      Seq[(AnyRef, AnyRef)]((null, equalA), equalA -> null)
    val m1 = identityMap(mappings: _*)
    val m2 = identityMap(mappings.reverse: _*)
    assertEquals(m1, m2)
    assertEquals(m1.hashCode(), m2.hashCode())
    assertEquals(m1.keySet().hashCode(), m2.keySet().hashCode())
    assertEquals(m1.entrySet().hashCode(), m2.entrySet().hashCode())

    val keyHashes = mappings.map { case (k, _) => System.identityHashCode(k) }
    val entryHashes = mappings.map {
      case (k, v) => System.identityHashCode(k) ^ System.identityHashCode(v)
    }
    assertEquals(keyHashes.sum, m1.keySet().hashCode())
    assertEquals(entryHashes.sum, m1.entrySet().hashCode())
    assertEquals(entryHashes.sum, m1.hashCode())
  }

  // The keys of the identity map are neither comparable nor non-null
  @Test def equalsWithMapThatRejectsKeys(): Unit = {
    val v = new Object
    val sorted = new TreeMap[AnyRef, AnyRef]()
    sorted.put("key", v)
    assertFalse(identityMap((null, v)).equals(sorted))
    assertFalse(identityMap(new Object -> v).equals(sorted))
  }

  private def assumeConditionalOperationsCompareByReference(): Unit =
    assumeFalse(
      "earlier JDKs compare the values with equals, see JDK-8178355",
      executingInJVMOnLowerThanJDK(20)
    )

  @Test def conditionalRemoveComparesByReference(): Unit = {
    assumeConditionalOperationsCompareByReference()

    val k = new Object
    val m = identityMap(k -> equalA, equalA -> null)
    assertFalse(m.remove(k, equalB))
    assertFalse(m.remove(equalB, null))
    assertFalse(m.remove(new Object, null))
    assertMappings(m, Seq(k -> equalA, equalA -> null))
    assertTrue(m.remove(k, equalA))
    assertTrue(m.remove(equalA, null))
    assertTrue(m.isEmpty())
  }

  @Test def conditionalReplaceComparesByReference(): Unit = {
    assumeConditionalOperationsCompareByReference()

    val (k, v) = (new Object, new Object)
    val m = identityMap(k -> equalA, equalA -> null)
    assertFalse(m.replace(k, equalB, v))
    assertFalse(m.replace(equalB, null, v))
    assertFalse(m.replace(new Object, null, v))
    assertMappings(m, Seq(k -> equalA, equalA -> null))
    assertTrue(m.replace(k, equalA, v))
    assertTrue(m.replace(equalA, null, equalB))
    assertMappings(m, Seq(k -> v, equalA -> equalB))
  }

  @Test def entriesFollowTheirMapping(): Unit = {
    assumeFalse("changes of the map invalidate entries", executingInJVM)

    def check(
        change: String,
        entriesOf: IdentityHashMap[AnyRef, AnyRef] => ju.List[
          Map.Entry[AnyRef, AnyRef]
        ]
    )(
        changeMap: (IdentityHashMap[AnyRef, AnyRef], Seq[AnyRef]) => Unit
    ): Unit = {
      val mappings = distinctMappings(40)
      val (kept, removed) = mappings.splitAt(20)
      val m = identityMap(mappings: _*)
      val entries = entriesOf(m)
      changeMap(m, removed.map(_._1))
      assertEquals(40, entries.size())
      entries.forEach { e =>
        for ((k, v) <- kept if k eq e.getKey()) {
          assertSame(change, v, e.getValue())
          m.put(k, equalA)
          assertSame(change, equalA, e.getValue())
          assertSame(change, equalA, e.setValue(equalB))
          assertSame(change, equalB, m.get(k))
          assertSame(change, equalB, e.getValue())
        }
      }
      for ((k, _) <- kept) assertSame(change, equalB, m.get(k))
    }

    val sources =
      Seq[
        IdentityHashMap[AnyRef, AnyRef] => ju.List[Map.Entry[AnyRef, AnyRef]]
      ](
        m => toList(m.entrySet().iterator()),
        m => {
          val list = new ArrayList[Map.Entry[AnyRef, AnyRef]]()
          m.entrySet().forEach(e => list.add(e))
          list
        }
      )
    for (entriesOf <- sources) {
      check("map.remove", entriesOf)((m, ks) => ks.foreach(m.remove(_)))
      check("keySet.removeAll", entriesOf) { (m, ks) =>
        m.keySet().removeAll(identityMap(ks.map(_ -> null): _*).keySet())
      }
      check("growth", entriesOf) { (m, _) =>
        fill(m)(distinctMappings(1000): _*)
      }
    }
  }

  @Test def entriesFollowTheirMappingAcrossIteratorRemoval(): Unit = {
    assumeFalse("changes of the map invalidate entries", executingInJVM)

    val m = identityMap(distinctMappings(40): _*)
    val kept = new ArrayList[Map.Entry[AnyRef, AnyRef]]()
    val it = m.entrySet().iterator()
    while (it.hasNext()) {
      kept.add(it.next())
      val removed = it.next()
      it.remove()
      assertFalse(m.containsKey(removed.getKey()))
    }
    assertEquals(20, m.size())
    kept.forEach { e =>
      assertSame(m.get(e.getKey()), e.getValue())
      e.setValue(equalA)
      assertSame(equalA, m.get(e.getKey()))
    }
  }

  @Test def entryOfRemovedMappingIsDetached(): Unit = {
    assumeFalse("the JVM leaves this undefined", executingInJVM)

    val (k, other) = (new Object, new Object)
    val removals = Seq[IdentityHashMap[AnyRef, AnyRef] => Any](
      _.remove(k),
      _.remove(k, equalA),
      _.keySet().remove(k),
      _.values().remove(equalA),
      _.clear()
    )
    for (remove <- removals) {
      val m = identityMap(k -> new Object)
      val e = m.entrySet().iterator().next()
      m.put(k, equalA)
      remove(m)
      m.put(other, other)
      assertSame(k, e.getKey())
      assertSame(equalA, e.getValue())
      assertSame(equalA, e.setValue(equalB))
      assertMappings(m, Seq(other -> other))

      // A new mapping of the same key is not the entry's mapping
      m.put(k, k)
      e.setValue(equalA)
      assertMappings(m, Seq(other -> other, k -> k))
    }
  }

  @Test def entryRemovedThroughItsIteratorCanBePrinted(): Unit = {
    val m = identityMap("key" -> "value")
    val it = m.entrySet().iterator()
    val e = it.next()
    assertEquals("key=value", e.toString())
    val hash = e.hashCode()
    it.remove()
    e.toString()
    e.hashCode()
    e.equals(e)
    assertTrue(m.isEmpty())
    if (executingInScalaNative) {
      assertEquals("key=value", e.toString())
      assertEquals(hash, e.hashCode())
      assertEquals(e, e)
      assertSame("value", e.getValue())
    }
  }

  @Test def forEachDetectsRemovalByTheOnlyCallback(): Unit = {
    type JMap = IdentityHashMap[AnyRef, AnyRef]
    val traversals = Seq[(String, (JMap, () => Unit) => Unit)](
      "map" -> ((m, change) => m.forEach((_, _) => change())),
      "keySet" -> ((m, change) => m.keySet().forEach(_ => change())),
      "values" -> ((m, change) => m.values().forEach(_ => change())),
      "entrySet" -> ((m, change) => m.entrySet().forEach(_ => change()))
    )
    // The views of the JVM don't look at the map after the last callback
    for ((name, traverse) <- traversals if !executingInJVM || name == "map") {
      val m = identityMap(equalA -> equalA)
      assertThrows(
        name,
        classOf[ConcurrentModificationException],
        traverse(m, () => m.remove(equalA))
      )
      assertTrue(name, m.isEmpty())
    }
  }

  @Test def forEachAllowsReplacingValues(): Unit = {
    val mappings = distinctMappings(40)
    val m = identityMap(mappings: _*)
    val replaced = mappings.map { case (k, _) => (k, k) }

    m.forEach((k, _) => m.put(k, k))
    assertMappings(m, replaced)
    m.keySet().forEach(k => m.replace(k, null))
    assertMappings(m, mappings.map { case (k, _) => (k, null) })
    m.entrySet().forEach(e => e.setValue(e.getKey()))
    assertMappings(m, replaced)
    m.values().forEach(k => m.put(k, equalA))
    assertMappings(m, mappings.map { case (k, _) => (k, equalA) })
  }

  @Test def replaceAllDetectsChangedMappings(): Unit = {
    type JMap = IdentityHashMap[AnyRef, AnyRef]
    val changes = Seq[(String, (JMap, AnyRef) => Unit)](
      "remove current" -> ((m, k) => m.remove(k)),
      "add" -> ((m, _) => m.put(new Object, equalA)),
      "clear" -> ((m, _) => m.clear()),
      "remove and add again" -> ((m, k) => m.put(k, m.remove(k)))
    )
    for ((name, change) <- changes; n <- Seq(1, 2, 5)) {
      val m = identityMap(distinctMappings(n).map { case (k, _) => k -> k }: _*)
      assertThrows(
        s"$name, $n mappings",
        classOf[ConcurrentModificationException],
        m.replaceAll { (k, _) =>
          change(m, k)
          Array[AnyRef](k)
        }
      )
      // Nothing was stored for another key. The JVM sometimes does that before
      // it throws, when the callback removed the current key.
      if (!executingInJVM) {
        m.forEach { (k, v) =>
          v match {
            case v: Array[AnyRef] => assertSame(name, k, v(0))
            case _                => assertTrue(name, (v eq k) || (v eq equalA))
          }
        }
      }
    }
  }

  @Test def replaceAllPassesExceptionsOn(): Unit = {
    val mappings = distinctMappings(10)
    val m = identityMap(mappings: _*)
    var calls = 0
    assertThrows(
      classOf[IllegalStateException],
      m.replaceAll { (_, v) =>
        calls += 1
        if (calls == 5) throw new IllegalStateException()
        v
      }
    )
    assertEquals(5, calls)
    assertMappings(m, mappings)
    m.replaceAll((k, _) => k)
    assertMappings(m, mappings.map { case (k, _) => (k, k) })
  }

  /* Starts the background reference handler (if not already running) and drains
   * pending weak-reference processing so a collection during `op` does not bill
   * earlier tests' queued reference cleanup to the current thread.
   */
  @noinline private def drainPendingReferenceCleanup(
      queue: ReferenceQueue[AnyRef]
  ): Unit = {
    var i = 0
    while (i < 16) {
      new WeakReference(new Object, queue)
      i += 1
    }
    System.gc()
  }

  private lazy val prepareAllocationMeasurement: Unit = {
    val queue = new ReferenceQueue[AnyRef]()
    drainPendingReferenceCleanup(queue)
    new WeakReference(new Object, queue)
    System.gc()
  }

  // The number of bytes that this thread allocates during `op`
  private def allocatedBytes(op: => Unit): Long = {
    val bean = ManagementFactory.getThreadMXBean() match {
      case bean: com.sun.management.ThreadMXBean => bean
      case _                                     => null
    }
    assumeTrue(
      "allocations are not counted",
      (bean ne null) && bean.isThreadAllocatedMemoryEnabled()
    )
    prepareAllocationMeasurement
    val thread = Thread.currentThread().getId()
    val before = bean.getThreadAllocatedBytes(thread)
    op
    bean.getThreadAllocatedBytes(thread) - before
  }

  @Test def onlyInsertionsAllocate(): Unit = {
    val count = 10000
    val keys = Array.fill[AnyRef](count)(new Object)
    val missing = Array.fill[AnyRef](count)(new Object)
    val m = new IdentityHashMap[AnyRef, AnyRef]()
    keys.foreach(k => m.put(k, k))

    def assertAllocatesNothing(name: String)(op: AnyRef => Unit): Unit = {
      // Load the closure class and warm the call site without removing live keys
      op(missing(0))
      val allocated = allocatedBytes {
        var i = 0
        while (i < count) {
          op(keys(i))
          op(missing(i))
          i += 1
        }
      }
      // Less than a byte per call: leaves room for the measurement itself
      assertTrue(s"$name allocated $allocated bytes", allocated < count)
    }
    assertAllocatesNothing("get")(m.get(_))
    assertAllocatesNothing("containsKey")(m.containsKey(_))
    assertAllocatesNothing("put") { k =>
      if (m.containsKey(k)) m.put(k, null)
    }
    assertAllocatesNothing("replace(key, oldValue, newValue)") { k =>
      m.replace(k, null, equalB)
    }
    m.forEach((_, _) => ())
    val forEachAllocated = allocatedBytes { m.forEach((_, _) => ()) }
    assertTrue(
      s"forEach allocated $forEachAllocated bytes",
      forEachAllocated < count
    )
    m.replaceAll((_, v) => v)
    val replaceAllAllocated = allocatedBytes { m.replaceAll((_, v) => v) }
    assertTrue(
      s"replaceAll allocated $replaceAllAllocated bytes",
      replaceAllAllocated < count
    )
    assertAllocatesNothing("remove(key, value)")(m.remove(_, equalA))
    assertAllocatesNothing("remove")(m.remove(_))
    assertTrue(m.isEmpty())
  }

  @Test def insertionsAllocateLittle(): Unit = {
    val count = 10000
    val keys = Array.fill[AnyRef](count)(new Object)
    val allocated = allocatedBytes {
      val m = new IdentityHashMap[AnyRef, AnyRef]()
      keys.foreach(k => m.put(k, k))
    }
    // Leaves room for bigger object headers, but not for a second object for
    // each mapping or a table with twice as many slots
    assertTrue(s"allocated $allocated bytes", allocated < 80 * count)
  }

  /* Growing replaces the table by bigger ones, until it is as big as that of a
   * map made for all the mappings. So it allocates more than such a map does.
   */
  @Test def tableGrowsWithTheMap(): Unit = {
    val count = 10000
    val keys = Array.fill[AnyRef](count)(new Object)
    def allocatedByFilling(newMap: => IdentityHashMap[AnyRef, AnyRef]): Long =
      allocatedBytes {
        val m = newMap
        keys.foreach(k => m.put(k, k))
      }
    val grown = allocatedByFilling(new IdentityHashMap())
    val preSized = allocatedByFilling(new IdentityHashMap(count))
    assertTrue(
      s"allocated $grown bytes, but $preSized bytes when pre-sized",
      grown > preSized
    )
  }

  @Test def removedMappingsAreCollectable(): Unit = {
    ClassValueReachabilityTest.assumeCollectable()
    type JMap = IdentityHashMap[AnyRef, AnyRef]
    val removals = Seq[(JMap, AnyRef) => Any](
      (m, k) => m.remove(k),
      (m, k) => m.keySet().remove(k),
      (m, _) => m.entrySet().removeIf(_.getKey() ne equalA),
      (m, _) => m.clear()
    )
    for (remove <- removals; ofKey <- Seq(true, false)) {
      val m = identityMap(equalA -> equalA)
      val ref = ClassValueReachabilityTest.onOtherThread {
        val (k, v) = (new Object, new Object)
        m.put(k, v)
        remove(m, k)
        new WeakReference[AnyRef](if (ofKey) k else v)
      }
      ClassValueReachabilityTest.assertCollected(ref)
      assertTrue(m.size() <= 1)
    }
  }

  /* An entry must not keep the rest of its former bucket alive. The two
   * mappings of a small map often share a bucket.
   */
  @Test def entryOfRemovedMappingKeepsNoOtherAlive(): Unit = {
    ClassValueReachabilityTest.assumeCollectable()
    val count = 1000
    val (removed, otherKeys) = ClassValueReachabilityTest.onOtherThread {
      Seq
        .fill(count) {
          val m = new IdentityHashMap[AnyRef, AnyRef](2)
          fill[IdentityHashMap[AnyRef, AnyRef]](m)(distinctMappings(2): _*)
          val it = m.entrySet().iterator()
          val entry = it.next()
          it.remove()
          val otherKey = new WeakReference[AnyRef](it.next().getKey())
          it.remove()
          (entry, otherKey)
        }
        .unzip
    }
    ClassValueReachabilityTest.assertAnyCollected(otherKeys)
    val alive = otherKeys.count(_.get() ne null)
    // Conservative stack scanning may keep a few of them alive
    assertTrue(s"$alive of $count keys are alive", alive < count / 10)
    // The entries were reachable until now
    assertEquals(count, removed.size)
  }

  @Test def bulkRemovalAcceptsAnyViewOfTheMap(): Unit = {
    // k1 is a value too, k2 is not
    val (k1, k2) = (new Object, new Object)
    def map() = identityMap(k1 -> k1, k2 -> equalA, (null, null))

    val m1 = map()
    assertTrue(m1.keySet().removeAll(m1.values()))
    assertMappings(m1, Seq(k2 -> equalA))
    val m2 = map()
    assertTrue(m2.values().retainAll(m2.keySet()))
    assertMappings(m2, Seq(k1 -> k1, (null, null)))

    val views = Seq[ju.Map[AnyRef, AnyRef] => ju.Collection[_]](
      _.keySet(),
      _.values(),
      _.entrySet()
    )
    for (view <- views) {
      val m = map()
      assertTrue(view(m).containsAll(view(m)))
      assertFalse(view(m).retainAll(view(m)))
      assertEquals(3, m.size())
      assertTrue(view(m).removeAll(view(m)))
      assertTrue(m.isEmpty())
      assertFalse(view(m).removeAll(view(m)))
    }
  }

  @Test def bulkRemovalUsesTheEqualityOfASmallerArgument(): Unit = {
    val (k1, k2) = (new Object, new Object)
    val m = identityMap(equalA -> k1, k1 -> k1, k2 -> k2)
    assertTrue(m.keySet().removeAll(Collections.singletonList(equalB)))
    assertMappings(m, Seq(k1 -> k1, k2 -> k2))
  }

  @Test def viewsRemoveThroughTheRemoveMethodOfTheMap(): Unit = {
    val (k1, k2, k3) = (new Object, new Object, new Object)
    var calls = 0
    val m = new IdentityHashMap[AnyRef, AnyRef]() {
      override def remove(key: Any): AnyRef = {
        calls += 1
        super.remove(key)
      }
    }
    fill[IdentityHashMap[AnyRef, AnyRef]](m)(k1 -> k1, k2 -> k2, k3 -> k3)

    assertTrue(m.keySet().remove(k1))
    assertEquals(1, calls)
    assertMappings(m, Seq(k2 -> k2, k3 -> k3))

    assertTrue(m.entrySet().remove(SIE(k2, k2)))
    // The entry set of the JVM doesn't call it
    if (!executingInJVM) assertEquals(2, calls)
    assertMappings(m, Seq(k3 -> k3))
  }

  @Test def clearRemovesEveryMapping(): Unit = {
    val mappings = distinctMappings(1000)
    val m = identityMap(mappings: _*)
    m.clear()
    assertMappings(m, Nil)
    for ((k, _) <- mappings) {
      assertFalse(m.containsKey(k))
      assertNull(m.get(k))
    }
    assertMappings(fill(m)(mappings: _*), mappings)
  }

  @Test def cloneIsIndependent(): Unit = {
    val mappings = distinctMappings(20) :+ ((null, equalA))
    val m = identityMap(mappings: _*)
    val c = m.clone().asInstanceOf[IdentityHashMap[AnyRef, AnyRef]]
    assertEquals(m, c)
    assertMappings(c, mappings)

    m.entrySet().forEach(e => e.setValue(equalB))
    assertMappings(c, mappings)
    m.clear()
    assertMappings(c, mappings)
    c.remove(null)
    c.put(equalA, equalA)
    assertTrue(m.isEmpty())
    assertEquals(21, c.size())
  }

  @Test def clonePreservesSubclassType(): Unit = {
    class SubMap extends IdentityHashMap[AnyRef, AnyRef] {
      var tag: Int = 7
      var puts: Int = 0
      override def put(key: AnyRef, value: AnyRef): AnyRef = {
        puts += 1
        super.put(key, value)
      }
    }

    val mappings = distinctMappings(20) :+ ((null, equalA))
    val sub = new SubMap
    fill[SubMap](sub)(mappings: _*)
    sub.tag = 99
    sub.puts = 0

    val cloned = sub.clone()
    assertSame(classOf[SubMap], cloned.getClass())
    val subClone = cloned.asInstanceOf[SubMap]
    assertEquals(99, subClone.tag)
    assertEquals(0, subClone.puts)
    assertMappings(subClone, mappings)

    sub.clear()
    assertMappings(subClone, mappings)
  }

  @Test def cloneOfClearedMapAllocatesLittle(): Unit = {
    val count = 10000
    val m = identityMap(distinctMappings(count): _*)
    m.clear()
    val mappings = distinctMappings(10)
    fill[IdentityHashMap[AnyRef, AnyRef]](m)(mappings: _*)

    var c: AnyRef = null
    val allocated = allocatedBytes { c = m.clone() }
    // Less than a byte per mapping that the map once had. The clones of the
    // JVM have as much capacity as the original.
    if (!executingInJVM)
      assertTrue(s"allocated $allocated bytes", allocated < count)
    assertMappings(c.asInstanceOf[IdentityHashMap[AnyRef, AnyRef]], mappings)
  }

  // Neither adds a mapping, so iterators stay valid
  @Test def putAllOfExistingKeysKeepsIteratorsValid(): Unit = {
    val mappings = distinctMappings(40)
    val replaced = mappings.map { case (k, _) => (k, equalB) }
    val m = identityMap(mappings: _*)
    val seen = identityMap()
    val it = m.keySet().iterator()
    while (it.hasNext()) {
      seen.put(it.next(), null)
      if (seen.size() == 10) m.putAll(identityMap(replaced: _*))
      if (seen.size() == 20) m.putAll(m)
    }
    assertMappings(seen, mappings.map { case (k, _) => (k, null) })
    assertMappings(m, replaced)
  }

  /* Once sealed, takes no new keys: put() ignores them, or uses `canonicalKey`
   * instead if that is not null.
   */
  private class SealableMap(canonicalKey: AnyRef)
      extends IdentityHashMap[AnyRef, AnyRef] {
    var isSealed: Boolean = false

    override def put(key: AnyRef, value: AnyRef): AnyRef =
      if (!isSealed || containsKey(key)) super.put(key, value)
      else if (canonicalKey ne null) super.put(canonicalKey, value)
      else null
  }

  /* Calls putAll() with many new keys in the middle of each kind of traversal.
   * The map keeps its keys, so each must be visited exactly once.
   */
  private def assertPutAllKeepsTraversalsValid(
      mappings: Seq[(AnyRef, AnyRef)],
      canonicalKey: AnyRef
  )(check: (SealableMap, ju.Map[AnyRef, AnyRef]) => Unit): Unit = {
    val traversals = Seq[(String, (SealableMap, AnyRef => Unit) => Unit)](
      "iterator" -> { (m, visit) =>
        val it = m.keySet().iterator()
        while (it.hasNext()) visit(it.next())
      },
      "keySet" -> ((m, visit) => m.keySet().forEach(k => visit(k))),
      "entrySet" -> ((m, visit) =>
        m.entrySet().forEach(e => visit(e.getKey()))
      ),
      "map" -> ((m, visit) => m.forEach((k, _) => visit(k)))
    )
    val added = identityMap(distinctMappings(1000): _*)
    for ((name, traverse) <- traversals) {
      val m = new SealableMap(canonicalKey)
      fill[SealableMap](m)(mappings: _*).isSealed = true
      val seen = identityMap()
      var visits = 0
      traverse(
        m,
        { k =>
          visits += 1
          seen.put(k, null)
          if (visits == mappings.size / 2) m.putAll(added)
        }
      )
      // The JVM rearranges its table here and skips mappings
      if (!executingInJVM) {
        assertEquals(name, mappings.size, visits)
        assertMappings(seen, mappings.map { case (k, _) => (k, null) })
      }
      check(m, added)
    }
  }

  @Test def putAllOfIgnoredKeysKeepsTraversalsValid(): Unit = {
    val mappings = distinctMappings(100)
    assertPutAllKeepsTraversalsValid(mappings, canonicalKey = null) { (m, _) =>
      assertMappings(m, mappings)
    }
  }

  @Test def putAllOfCanonicalizedKeysKeepsTraversalsValid(): Unit = {
    val mappings = distinctMappings(100)
    val canonicalKey = mappings.head._1
    assertPutAllKeepsTraversalsValid(mappings, canonicalKey) { (m, added) =>
      val value = m.get(canonicalKey)
      assertTrue(added.containsValue(value))
      assertMappings(m, (canonicalKey -> value) +: mappings.tail)
    }
  }

  @Test def expectedSizeIsOnlyAHint(): Unit = {
    val mappings = distinctMappings(100)
    for (size <- Seq(0, 1, 2, 7, 8, 9, 99, 100, 101, 1 << 16)) {
      val m = new IdentityHashMap[AnyRef, AnyRef](size)
      assertTrue(m.isEmpty())
      assertFalse(m.containsKey(null))
      assertMappings(fill(m)(mappings: _*), mappings)
    }
    for (size <- Seq(-1, Int.MinValue))
      assertThrows(
        classOf[IllegalArgumentException],
        new IdentityHashMap[AnyRef, AnyRef](size)
      )
  }

  @Test def selfReferentialToStringDoesNotOverflow(): Unit = {
    val m = new IdentityHashMap[AnyRef, AnyRef]()
    assertEquals("{}", m.toString())
    assertEquals("[]", m.keySet().toString())
    assertEquals("[]", m.values().toString())
    assertEquals("[]", m.entrySet().toString())

    m.put(m, m)
    assertEquals("{(this Map)=(this Map)}", m.toString())
    assertEquals("[{(this Map)=(this Map)}]", m.keySet().toString())
    assertEquals("[{(this Map)=(this Map)}]", m.values().toString())
    assertEquals(
      "[{(this Map)=(this Map)}={(this Map)=(this Map)}]",
      m.entrySet().toString()
    )

    val viewMap = new IdentityHashMap[AnyRef, AnyRef]()
    val ks = viewMap.keySet()
    val vs = viewMap.values()
    viewMap.put(ks, vs)
    assertEquals("[(this Collection)]", ks.toString())
    assertEquals("[(this Collection)]", vs.toString())
  }

  @Test def copiesRejectNull(): Unit = {
    val none: ju.Map[AnyRef, AnyRef] = null
    assertThrows(
      classOf[NullPointerException],
      new IdentityHashMap[AnyRef, AnyRef](none)
    )
    assertThrows(classOf[NullPointerException], identityMap().putAll(none))
  }

  @Test def iteratorRemovesTheLastReturnedMapping(): Unit = {
    val mappings = distinctMappings(20)
    val m = identityMap(mappings: _*)
    val it = m.keySet().iterator()
    assertThrows(classOf[IllegalStateException], it.remove())
    while (it.hasNext()) {
      val k = it.next()
      // Looking ahead must not change what is removed
      it.hasNext()
      it.remove()
      assertFalse(m.containsKey(k))
      assertThrows(classOf[IllegalStateException], it.remove())
    }
    assertTrue(m.isEmpty())
    assertFalse(it.hasNext())
    assertThrows(classOf[NoSuchElementException], it.next())
  }

  @Test def randomOperationsMatchModel(): Unit = {
    val random = new Random(5760)
    // Keys whose `equals` is `eq`, so that any correct map can be the model
    val keys = null +: Array.fill[AnyRef](299)(new Object)
    val model = scala.collection.mutable.HashMap.empty[AnyRef, AnyRef]
    val m = new IdentityHashMap[AnyRef, AnyRef]()

    for (step <- 1 to 20000) {
      val k = keys(random.nextInt(keys.length))
      val expected = model.getOrElse(k, null)
      // Phases that grow the map alternate with ones that shrink it
      val growing = step / 2000 % 2 == 0
      if (random.nextInt(10) < (if (growing) 7 else 3)) {
        val v = if (random.nextInt(10) == 0) null else new Object
        assertSame(expected, m.put(k, v))
        model.put(k, v)
      } else {
        assertSame(expected, m.remove(k))
        model.remove(k)
      }
      if (step % 500 == 0) {
        assertMappings(m, model.toSeq)
        for (k <- keys if !model.contains(k)) assertFalse(m.containsKey(k))
      }
    }
  }
}

class IdentityHashMapFactory extends MapFactory {
  override def implementationName: String =
    "java.util.IdentityHashMap"

  override def empty[K: ClassTag, V: ClassTag]: IdentityHashMap[K, V] =
    new IdentityHashMap[K, V]

  def allowsNullKeys: Boolean = true
  def allowsNullValues: Boolean = true
  override def isIdentityBased: Boolean = true

}
