package org.scalanative.testsuite.javalib.util

import java.util._
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.Platform

class CollectionsSynchronizedTestOnJDK21 {

  @Before def requireMultithreading(): Unit =
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)

  private def assertHolds(mutex: AnyRef): Unit =
    assertTrue("mutex not held", Thread.holdsLock(mutex))

  private def intMap(n: Int): TreeMap[Integer, Integer] = {
    val m = new TreeMap[Integer, Integer]
    for (i <- 0 until n) m.put(i, i)
    m
  }

  @Test def listReversedHoldsMutex(): Unit = {
    val backing = new ArrayList[Integer]
    for (i <- 0 until 4) backing.add(i)
    val l = Collections.synchronizedList[Integer](backing)
    val r = l.reversed()
    r.removeIf { e => assertHolds(l); e == 0 }
    r.reversed().forEach(_ => assertHolds(l))
    assertEquals(List.of(3, 2, 1), r)

    val done = new CountDownLatch(1)
    val t = new Thread(() => { r.addFirst(9); done.countDown() })
    l.synchronized {
      t.start()
      assertFalse(done.await(50, TimeUnit.MILLISECONDS))
    }
    assertTrue(done.await(10, TimeUnit.SECONDS))
    t.join()
    assertEquals(Integer.valueOf(9), l.getLast())
  }

  @Test def setReversedHoldsMutex(): Unit = {
    val backing = new TreeSet[Integer]
    for (i <- 0 until 4) backing.add(i)
    val s = Collections.synchronizedNavigableSet[Integer](backing)
    s.reversed().removeIf { e => assertHolds(s); e == 0 }
    assertEquals(Integer.valueOf(3), s.reversed().getFirst())

    val ss = Collections.synchronizedSortedSet[Integer](backing)
    // JDK does not lock reversed views of synchronized SortedSets.
    ss.reversed().removeIf { e =>
      if (!Platform.executingInJVM) assertHolds(ss)
      e == 1
    }
    assertEquals(Integer.valueOf(2), ss.reversed().getLast())
  }

  @Test def sequencedMapViewsHoldMutex(): Unit = {
    val m = Collections.synchronizedNavigableMap[Integer, Integer](intMap(4))
    m.sequencedKeySet().forEach(_ => assertHolds(m))
    m.sequencedValues().removeIf { _ => assertHolds(m); false }
    m.sequencedEntrySet().removeIf { _ => assertHolds(m); false }
    assertEquals(Integer.valueOf(0), m.sequencedKeySet().getFirst())

    val sm = Collections.synchronizedSortedMap[Integer, Integer](intMap(4))
    sm.sequencedValues().forEach(_ => assertHolds(sm))
    sm.sequencedEntrySet().forEach(_ => assertHolds(sm))
  }
}
