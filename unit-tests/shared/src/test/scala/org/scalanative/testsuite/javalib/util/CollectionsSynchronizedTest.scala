package org.scalanative.testsuite.javalib.util

import java.util._
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.function._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class CollectionsSynchronizedTest {

  private def requireMultithreading(): Unit =
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)

  private def assertHolds(mutex: AnyRef): Unit =
    assertTrue("mutex not held", Thread.holdsLock(mutex))

  private def intList(n: Int): List[Integer] = {
    val l = new ArrayList[Integer]
    for (i <- 0 until n) l.add(i)
    l
  }

  private def intMap(n: Int): TreeMap[Integer, Integer] = {
    val m = new TreeMap[Integer, Integer]
    for (i <- 0 until n) m.put(i, i)
    m
  }

  /* Runs `op` in another thread while this thread holds `mutex`, and checks
   * that `op` only completes after the mutex is released.
   */
  private def assertBlocksOn(mutex: AnyRef)(op: () => Unit): Unit = {
    val started = new CountDownLatch(1)
    val done = new CountDownLatch(1)
    @volatile var failure: Throwable = null
    val t = new Thread(() => {
      started.countDown()
      try op()
      catch { case e: Throwable => failure = e }
      done.countDown()
    })
    mutex.synchronized {
      t.start()
      assertTrue(started.await(10, TimeUnit.SECONDS))
      assertFalse(
        "operation completed while mutex was held",
        done.await(50, TimeUnit.MILLISECONDS)
      )
    }
    assertTrue(done.await(10, TimeUnit.SECONDS))
    t.join()
    if (failure != null) throw failure
  }

  private def runConcurrently(threads: Int)(body: Int => Unit): Unit = {
    val start = new CountDownLatch(1)
    @volatile var failure: Throwable = null
    val ts = (0 until threads).map { id =>
      val t = new Thread(() => {
        start.await()
        try body(id)
        catch { case e: Throwable => failure = e }
      })
      t.start()
      t
    }
    start.countDown()
    ts.foreach(_.join())
    if (failure != null) throw failure
  }

  @Test def collectionCallbacksHoldMutex(): Unit = {
    requireMultithreading()
    val c = Collections.synchronizedCollection[Integer](intList(4))
    c.forEach(_ => assertHolds(c))
    c.removeIf { _ => assertHolds(c); false }
  }

  @Test def listCallbacksAndViewsHoldMutex(): Unit = {
    requireMultithreading()
    val l = Collections.synchronizedList[Integer](intList(4))
    l.forEach(_ => assertHolds(l))
    l.replaceAll { e => assertHolds(l); e }
    l.sort { (a, b) => assertHolds(l); a.compareTo(b) }
    val sub = l.subList(1, 3)
    assertTrue(sub.isInstanceOf[RandomAccess])
    sub.forEach(_ => assertHolds(l))
    sub.subList(0, 1).removeIf { _ => assertHolds(l); false }
  }

  @Test def sortedAndNavigableSetViewsHoldMutex(): Unit = {
    requireMultithreading()
    val s = Collections.synchronizedNavigableSet[Integer](
      new TreeSet[Integer](intList(8))
    )
    s.headSet(4).forEach(_ => assertHolds(s))
    s.tailSet(4, false).forEach(_ => assertHolds(s))
    s.subSet(1, 6).removeIf { _ => assertHolds(s); false }
    s.descendingSet().headSet(2).forEach(_ => assertHolds(s))

    val ss = Collections.synchronizedSortedSet[Integer](
      new TreeSet[Integer](intList(8))
    )
    ss.subSet(1, 5).tailSet(2).forEach(_ => assertHolds(ss))
  }

  @Test def mapCallbacksAndViewsHoldMutex(): Unit = {
    requireMultithreading()
    val m = Collections.synchronizedMap[Integer, Integer](intMap(4))
    m.forEach((_, _) => assertHolds(m))
    m.replaceAll { (_, v) => assertHolds(m); v }
    m.compute(1, (_, v) => { assertHolds(m); v })
    m.computeIfAbsent(10, _ => { assertHolds(m); Integer.valueOf(10) })
    m.computeIfPresent(10, (_, v) => { assertHolds(m); v })
    m.merge(1, 1, (a, _) => { assertHolds(m); a })
    m.keySet().forEach(_ => assertHolds(m))
    m.values().removeIf { _ => assertHolds(m); false }
    m.entrySet().forEach(_ => assertHolds(m))
    assertSame(m.keySet(), m.keySet())
  }

  @Test def sortedAndNavigableMapViewsHoldMutex(): Unit = {
    requireMultithreading()
    val m = Collections.synchronizedNavigableMap[Integer, Integer](intMap(8))
    m.headMap(4).forEach((_, _) => assertHolds(m))
    m.tailMap(4, true).compute(5, (_, v) => { assertHolds(m); v })
    m.subMap(1, 6).keySet().forEach(_ => assertHolds(m))
    m.descendingMap().entrySet().forEach(_ => assertHolds(m))
    m.navigableKeySet().headSet(3).forEach(_ => assertHolds(m))
    m.descendingKeySet().removeIf { _ => assertHolds(m); false }

    val sm = Collections.synchronizedSortedMap[Integer, Integer](intMap(8))
    sm.subMap(1, 6).headMap(4).values().forEach(_ => assertHolds(sm))
  }

  @Test def viewOperationsBlockWhileMutexIsHeld(): Unit = {
    requireMultithreading()
    val l = Collections.synchronizedList[Integer](intList(8))
    assertBlocksOn(l)(() => l.add(1))
    assertBlocksOn(l)(() => l.subList(0, 4).size())

    val m = Collections.synchronizedNavigableMap[Integer, Integer](intMap(8))
    val keys = m.keySet()
    val tail = m.tailMap(2)
    assertBlocksOn(m)(() => keys.contains(1))
    assertBlocksOn(m)(() => m.values().size())
    assertBlocksOn(m)(() => tail.remove(3))
    assertBlocksOn(m)(() => m.descendingMap().firstKey())

    val s = Collections.synchronizedNavigableSet[Integer](
      new TreeSet[Integer](intList(8))
    )
    val head = s.headSet(5)
    assertBlocksOn(s)(() => head.add(0))
    assertBlocksOn(s)(() => s.descendingSet().pollFirst())
  }

  @Test def concurrentUpdatesAreNotLost(): Unit = {
    requireMultithreading()
    val threads = 4
    val iterations = 5000

    val list = Collections.synchronizedList(new ArrayList[Integer])
    val map = Collections.synchronizedMap(new HashMap[Integer, Integer])
    val set = Collections.synchronizedNavigableSet(new TreeSet[Integer])

    runConcurrently(threads) { id =>
      for (i <- 0 until iterations) {
        list.add(i)
        map.merge(i % 16, 1, (a: Integer, b: Integer) => a + b)
        set.add(id * iterations + i)
        if (i % 2 == 0) set.remove(id * iterations + i)
      }
    }

    assertEquals(threads * iterations, list.size())
    var total = 0
    map.values().forEach(v => total += v)
    assertEquals(threads * iterations, total)
    assertEquals(threads * iterations / 2, set.size())
  }

  @Test def nullArgumentsThrowNPE(): Unit = {
    def assertNPE(op: => Any): Unit =
      try {
        op
        fail("expected NullPointerException")
      } catch { case _: NullPointerException => () }

    assertNPE(Collections.synchronizedCollection[Integer](null))
    assertNPE(Collections.synchronizedSet[Integer](null))
    assertNPE(Collections.synchronizedSortedSet[Integer](null))
    assertNPE(Collections.synchronizedNavigableSet[Integer](null))
    assertNPE(Collections.synchronizedList[Integer](null))
    assertNPE(Collections.synchronizedMap[Integer, Integer](null))
    assertNPE(Collections.synchronizedSortedMap[Integer, Integer](null))
    assertNPE(Collections.synchronizedNavigableMap[Integer, Integer](null))
  }
}
