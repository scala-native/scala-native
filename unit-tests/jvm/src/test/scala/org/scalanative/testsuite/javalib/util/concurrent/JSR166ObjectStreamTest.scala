/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd, John Vint.
 *
 * The object-stream helpers (JSR166TestCase.java r1.276), ArrayDeque
 * case (ArrayDequeTest.java r1.61), and StampedLock case
 * (StampedLockTest.java r1.47) are adapted from work by Doug Lea and
 * Martin Buchholz under the same dedication.
 *
 * The mutexes and their serialization cases are adapted from
 * AbstractQueuedSynchronizerTest.java r1.73 and
 * AbstractQueuedLongSynchronizerTest.java r1.53 under the same dedication.
 */
package org.scalanative.testsuite.javalib.util.concurrent

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, ObjectInputStream,
  ObjectOutputStream
}
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicIntegerArray, AtomicLong, AtomicLongArray,
  AtomicReference, AtomicReferenceArray, DoubleAdder, LongAdder
}
import java.util.concurrent.locks.{
  AbstractQueuedLongSynchronizer, AbstractQueuedSynchronizer, ReentrantLock,
  ReentrantReadWriteLock, StampedLock
}
import java.util.concurrent.{
  ArrayBlockingQueue, CompletableFuture, ConcurrentHashMap,
  ConcurrentLinkedDeque, ConcurrentLinkedQueue, ConcurrentSkipListMap,
  ConcurrentSkipListSet, CopyOnWriteArrayList, CopyOnWriteArraySet,
  LinkedBlockingDeque, LinkedBlockingQueue, LinkedTransferQueue,
  PriorityBlockingQueue, Semaphore, SynchronousQueue, ThreadLocalRandom,
  TimeUnit
}
import java.util.{
  ArrayDeque, Arrays, HashSet, NavigableSet, PriorityQueue, TreeMap, TreeSet,
  Vector
}

import org.junit.Assert._
import org.junit.Test

object JSR166ObjectStreamTest {
  // Keep this subclass in the companion, not tied to a JUnit test instance.
  private final class QueueInspectableSemaphore(fair: Boolean)
      extends Semaphore(0, fair) {
    def hasQueuedThread(thread: Thread): Boolean =
      getQueuedThreads().contains(thread)
  }

  // Preserve the sign bit of the original 32-bit AQS locked state.
  private final val IntMutexLocked = (1 << 31) | (1 << 15)
  private final val IntMutexUnlocked = 0

  private final class IntStateMutex extends AbstractQueuedSynchronizer {
    override def isHeldExclusively(): Boolean = {
      val state = getState()
      assertTrue(state == IntMutexUnlocked || state == IntMutexLocked)
      state == IntMutexLocked
    }

    override protected def tryAcquire(acquires: Int): Boolean = {
      assertEquals(IntMutexLocked, acquires)
      compareAndSetState(IntMutexUnlocked, IntMutexLocked)
    }

    override protected def tryRelease(releases: Int): Boolean = {
      if (getState() != IntMutexLocked)
        throw new IllegalMonitorStateException()
      assertEquals(IntMutexLocked, releases)
      setState(IntMutexUnlocked)
      true
    }

    def acquire(): Unit = acquire(IntMutexLocked)
    def acquireInterruptibly(): Unit = acquireInterruptibly(IntMutexLocked)
    def release(): Unit = {
      val _ = release(IntMutexLocked)
    }

    def assertHasExclusiveQueuedThreads(expected: Thread*): Unit = {
      val queued = getQueuedThreads()
      val expectedThreads = new HashSet[Thread]()
      expected.foreach(expectedThreads.add(_))
      assertEquals(expected.nonEmpty, hasQueuedThreads())
      assertEquals(expected.size, getQueueLength())
      assertEquals(expected.size, queued.size())
      assertEquals(expected.isEmpty, queued.isEmpty())
      assertEquals(expectedThreads, new HashSet[Thread](queued))
      assertEquals(
        new HashSet[Thread](queued),
        new HashSet[Thread](getExclusiveQueuedThreads())
      )
      assertEquals(0, getSharedQueuedThreads().size())
      assertTrue(getSharedQueuedThreads().isEmpty())
    }
  }

  // Keep the serialized state in AQLS and retain the original state > 32 bits.
  private final val LongMutexLocked = (1L << 63) | (1L << 15)
  private final val LongMutexUnlocked = 0L

  private final class LongStateMutex extends AbstractQueuedLongSynchronizer {
    override def isHeldExclusively(): Boolean = {
      val state = getState()
      assertTrue(state == LongMutexUnlocked || state == LongMutexLocked)
      state == LongMutexLocked
    }

    override protected def tryAcquire(acquires: Long): Boolean = {
      assertEquals(LongMutexLocked, acquires)
      compareAndSetState(LongMutexUnlocked, LongMutexLocked)
    }

    override protected def tryRelease(releases: Long): Boolean = {
      if (getState() != LongMutexLocked)
        throw new IllegalMonitorStateException()
      setState(LongMutexUnlocked)
      true
    }

    def acquire(): Unit = acquire(LongMutexLocked)
    def acquireInterruptibly(): Unit = acquireInterruptibly(LongMutexLocked)
    def release(): Unit = {
      val _ = release(LongMutexLocked)
    }

    def assertHasExclusiveQueuedThreads(expected: Thread*): Unit = {
      val queued = getQueuedThreads()
      val expectedThreads = new HashSet[Thread]()
      expected.foreach(expectedThreads.add(_))
      assertEquals(expected.nonEmpty, hasQueuedThreads())
      assertEquals(expected.size, getQueueLength())
      assertEquals(expected.size, queued.size())
      assertEquals(expected.isEmpty, queued.isEmpty())
      assertEquals(expectedThreads, new HashSet[Thread](queued))
      assertEquals(
        new HashSet[Thread](queued),
        new HashSet[Thread](getExclusiveQueuedThreads())
      )
      assertEquals(0, getSharedQueuedThreads().size())
      assertTrue(getSharedQueuedThreads().isEmpty())
    }
  }
}

/** JVM reference cases until Scala Native has object streams (#4852). Use
 *  actual object streams, not a collection copy: the serialized form of an
 *  empty SynchronousQueue also carries its fairness policy.
 */
class JSR166ObjectStreamTest {
  private def serialBytes(value: AnyRef): Array[Byte] = {
    val bytes = new ByteArrayOutputStream
    val output = new ObjectOutputStream(bytes)
    try output.writeObject(value)
    finally output.close()
    bytes.toByteArray
  }

  private def serialClone[A <: AnyRef](value: A): A = {
    val input = new ObjectInputStream(
      new ByteArrayInputStream(serialBytes(value))
    )
    val result =
      try input.readObject().asInstanceOf[A]
      finally input.close()
    assertSame(value.getClass, result.getClass)
    result
  }

  // JSR-166 CVS: SynchronousQueueTest.java r1.69, testSerialization.
  @Test def synchronousQueueSerialization(): Unit = {
    val default = new SynchronousQueue[Item]()
    val nonfair = new SynchronousQueue[Item](false)
    val fair = new SynchronousQueue[Item](true)
    assertArrayEquals(serialBytes(default), serialBytes(nonfair))
    assertFalse(Arrays.equals(serialBytes(default), serialBytes(fair)))

    for (original <- Seq(default, nonfair, fair)) {
      val copy = serialClone(original)
      assertNotSame(original, copy)
      assertArrayEquals(serialBytes(original), serialBytes(copy))
      assertTrue(copy.isEmpty)
      assertEquals(0, copy.size())
      assertEquals(0, copy.remainingCapacity())
      assertFalse(copy.offer(new Item(0)))
    }
  }

  // JSR-166 CVS: ArrayBlockingQueueTest.java r1.100, testSerialization.
  @Test def arrayBlockingQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    // Cover both an unwrapped and a wrapped backing array deterministically.
    for (offset <- Seq(0, size / 2)) {
      val original = new ArrayBlockingQueue[Item](size)
      assertTrue(original.isEmpty)
      for (_ <- 0 until offset) original.add(new Item(42))
      for (_ <- 0 until offset) original.remove()
      for (i <- 0 until size) assertTrue(original.offer(new Item(i)))
      assertFalse(original.isEmpty)
      assertEquals(0, original.remainingCapacity())
      assertEquals(size, original.size())
      assertEquals(new Item(0), original.peek())

      val copy = serialClone(original)
      assertNotSame(original, copy)
      assertEquals(original.size(), copy.size())
      assertEquals(original.toString, copy.toString)
      assertArrayEquals(original.toArray(), copy.toArray())
      for (i <- 0 until size) {
        assertFalse(copy.isEmpty)
        val next = original.remove()
        assertEquals(i, next.intValue)
        assertEquals(next, copy.remove())
      }
      assertTrue(original.isEmpty)
      assertTrue(copy.isEmpty)
    }
  }

  // JSR-166 CVS: ArrayDequeTest.java r1.61, testSerialization.
  @Test def arrayDequeSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    // Randomize various aspects of memory layout, including capacity slop
    // and wraparound.
    val random = ThreadLocalRandom.current()
    val original = random.nextInt(6) match {
      case 0 => new ArrayDeque[Item]()
      case 1 => new ArrayDeque[Item](0)
      case 2 => new ArrayDeque[Item](1)
      case 3 => new ArrayDeque[Item](math.max(0, size - 1))
      case 4 => new ArrayDeque[Item](size)
      case 5 => new ArrayDeque[Item](size + 1)
      case _ => throw new AssertionError()
    }
    val fortyTwo = new Item(42)
    random.nextInt(3) match {
      case 0 =>
        original.addFirst(fortyTwo)
        assertEquals(42, original.removeLast().intValue())
      case 1 =>
        original.addLast(fortyTwo)
        assertEquals(42, original.removeFirst().intValue())
      case 2 => // do nothing
      case _ => throw new AssertionError()
    }
    assertTrue(original.isEmpty())
    if (random.nextBoolean()) {
      for (i <- 0 until size) assertTrue(original.offerLast(new Item(i)))
    } else {
      for (i <- (size - 1) to 0 by -1) original.addFirst(new Item(i))
    }
    assertEquals(size, original.size())
    assertFalse(original.isEmpty())
    assertEquals(0, original.peekFirst().intValue())
    assertEquals(size - 1, original.peekLast().intValue())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(
      Arrays.toString(original.toArray()),
      Arrays.toString(copy.toArray())
    )
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      assertEquals(original.remove().intValue(), copy.remove().intValue())
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: ConcurrentHashMapTest.java r1.66, testSerialization.
  @Test def concurrentHashMapSerialization(): Unit = {
    val original = new ConcurrentHashMap[Item, String](5)
    def put(key: Int, value: String): Unit = {
      val _ = original.put(new Item(key), value)
    }
    assertTrue(original.isEmpty())
    put(1, "A")
    put(2, "B")
    put(3, "C")
    put(4, "D")
    put(5, "E")
    assertFalse(original.isEmpty())
    assertEquals(5, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: ConcurrentHashMap8Test.java r1.39, testSerialization.
  @Test def concurrentHashMapKeySetSerialization(): Unit = {
    val size = 20
    val original = ConcurrentHashMap.newKeySet[Item]()
    assertTrue(original.isEmpty())
    for (i <- 0 until size) assertTrue(original.add(new Item(i)))
    assertEquals(size == 0, original.isEmpty())
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: ConcurrentLinkedDequeTest.java r1.40, testSerialization.
  @Test def concurrentLinkedDequeSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new ConcurrentLinkedDeque[Item]()
    assertTrue(original.isEmpty())
    for (i <- 0 until size) assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())
    assertEquals(0, original.peekFirst().value)
    assertEquals(size - 1, original.peekLast().value)

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.remove()
      val copyFirst = copy.remove()
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: ConcurrentLinkedQueueTest.java r1.52, testSerialization.
  @Test def concurrentLinkedQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new ConcurrentLinkedQueue[Item]()
    assertTrue(original.isEmpty)
    for (i <- 0 until size) assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty)
    assertEquals(size, original.size())
    assertEquals(new Item(0), original.peek())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertArrayEquals(original.toArray(), copy.toArray())
    for (i <- 0 until size) {
      assertFalse(copy.isEmpty)
      val next = original.remove()
      assertEquals(i, next.intValue)
      assertEquals(next, copy.remove())
    }
    assertTrue(original.isEmpty)
    assertTrue(copy.isEmpty)
  }

  // JSR-166 CVS: ConcurrentSkipListMapTest.java r1.44, testSerialization.
  @Test def concurrentSkipListMapSerialization(): Unit = {
    val original = new ConcurrentSkipListMap[Item, String]()
    def put(key: Int, value: String): Unit = {
      val _ = original.put(new Item(key), value)
    }
    assertTrue(original.isEmpty())
    put(1, "A")
    put(5, "E")
    put(3, "C")
    put(2, "B")
    put(4, "D")
    assertFalse(original.isEmpty())
    assertEquals(5, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
    copy.clear()
    assertTrue(copy.isEmpty())
    assertFalse(original.equals(copy))
  }

  // JSR-166 CVS: ConcurrentSkipListSubMapTest.java r1.28, testSerialization.
  @Test def concurrentSkipListSubMapSerialization(): Unit = {
    val map = new ConcurrentSkipListMap[Item, String]()
    def put(key: Item, value: String): Unit = {
      val _ = map.put(key, value)
    }
    val one = new Item(1)
    val seven = new Item(7)
    assertTrue(map.isEmpty())
    put(new Item(0), "Z")
    put(one, "A")
    put(new Item(5), "E")
    put(new Item(3), "C")
    put(new Item(2), "B")
    put(new Item(4), "D")
    put(seven, "F")
    assertFalse(map.isEmpty())
    assertEquals(7, map.size())
    val original = map.subMap(one, true, seven, false)
    val copy = serialClone(original)

    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: ConcurrentSkipListSubMapTest.java r1.28,
  // testDescendingSerialization.
  @Test def concurrentSkipListSubMapDescendingSerialization(): Unit = {
    val map = new ConcurrentSkipListMap[Item, String]()
    def put(key: Item, value: String): Unit = {
      val _ = map.put(key, value)
    }
    assertTrue(map.isEmpty())
    put(new Item(-1), "A")
    put(new Item(-5), "E")
    put(new Item(-3), "C")
    put(new Item(-2), "B")
    put(new Item(-4), "D")
    assertFalse(map.isEmpty())
    assertEquals(5, map.size())
    val original = map.descendingMap()
    val copy = serialClone(original)

    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: ConcurrentSkipListSetTest.java r1.52, testSerialization.
  @Test def concurrentSkipListSetSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new ConcurrentSkipListSet[Item]()
    assertTrue(original.isEmpty())
    for (i <- (size - 1) to 0 by -2) assertTrue(original.add(new Item(i)))
    for (i <- (size & 1) until size by 2) assertTrue(original.add(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())

    checkSkipListSetSerialization(original)
  }

  // JSR-166 CVS: ConcurrentSkipListSubSetTest.java r1.41, testSerialization.
  @Test def concurrentSkipListSubSetSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val items = Array.tabulate(size)(i => new Item(i))
    val set = new ConcurrentSkipListSet[Item]()
    assertTrue(set.isEmpty())
    for (i <- (size - 1) to 0 by -2) assertTrue(set.add(items(i)))
    for (i <- (size & 1) until size by 2) assertTrue(set.add(items(i)))
    assertTrue(set.add(new Item(-size)))
    assertTrue(set.add(new Item(size)))
    val original = set.subSet(items(0), true, new Item(size), false)
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())

    checkSkipListSetSerialization(original)
  }

  // JSR-166 CVS: ConcurrentSkipListSubSetTest.java r1.41,
  // testDescendingSerialization.
  @Test def concurrentSkipListSubSetDescendingSerialization(): Unit = {
    val set = new ConcurrentSkipListSet[Item]()
    assertTrue(set.isEmpty())
    for (i <- 1 to 5) {
      val _ = set.add(new Item(-i))
    }
    val original = set.descendingSet()
    assertEquals(5, original.size())

    checkSkipListSetSerialization(original)
  }

  private def checkSkipListSetSerialization(
      original: NavigableSet[Item]
  ): Unit = {
    val copy = serialClone(original)
    assertNotSame(copy, original)
    assertEquals(original.size(), copy.size())
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.pollFirst()
      val copyFirst = copy.pollFirst()
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: CopyOnWriteArrayListTest.java r1.52, testSerialization.
  @Test def copyOnWriteArrayListSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new CopyOnWriteArrayList[Item]()
    assertTrue(original.isEmpty)
    for (i <- 0 until size) assertTrue(original.add(new Item(i)))
    assertFalse(original.isEmpty)
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty) {
      assertFalse(copy.isEmpty)
      assertEquals(original.remove(0).intValue(), copy.remove(0).intValue())
    }
    assertTrue(copy.isEmpty)
  }

  // JSR-166 CVS: CopyOnWriteArraySetTest.java r1.44, testSerialization.
  @Test def copyOnWriteArraySetSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new CopyOnWriteArraySet[Item]()
    assertTrue(original.isEmpty)
    for (i <- 0 until size) assertTrue(original.add(new Item(i)))
    assertFalse(original.isEmpty)
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertArrayEquals(original.toArray(), copy.toArray())
    assertEquals(original, copy)
    assertEquals(copy, original)

    assertArrayEquals(
      Array.tabulate[Object](size)(i => new Item(i)),
      copy.toArray()
    )
    assertEquals((0 until size).mkString("[", ", ", "]"), copy.toString)
  }

  // JSR-166 CVS: LinkedBlockingDequeTest.java r1.90, testSerialization.
  @Test def linkedBlockingDequeSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new LinkedBlockingDeque[Item](size)
    assertTrue(original.isEmpty())
    for (i <- 0 until size) assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(0, original.remainingCapacity())
    assertEquals(size, original.size())
    assertEquals(0, original.peekFirst().intValue())
    assertEquals(size - 1, original.peekLast().intValue())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      assertEquals(original.remove().intValue(), copy.remove().intValue())
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: LinkedBlockingQueueTest.java r1.84, testSerialization.
  @Test def linkedBlockingQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new LinkedBlockingQueue[Item](size)
    assertTrue(original.isEmpty)
    for (i <- 0 until size) assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty)
    assertEquals(0, original.remainingCapacity())
    assertEquals(size, original.size())
    assertEquals(new Item(0), original.peek())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertArrayEquals(original.toArray(), copy.toArray())
    while (!original.isEmpty) {
      assertFalse(copy.isEmpty)
      assertEquals(original.remove(), copy.remove())
    }
    assertTrue(copy.isEmpty)
  }

  // JSR-166 CVS: LinkedTransferQueueTest.java r1.89, testSerialization.
  @Test def linkedTransferQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new LinkedTransferQueue[Item]()
    assertTrue(original.isEmpty())
    assertEquals(0, original.size())
    assertNull(original.peek())
    assertNull(original.poll())
    val random = ThreadLocalRandom.current()
    val expiredTimeouts = Array(Long.MinValue, -1L, 0L)
    val units = TimeUnit.values()
    assertNull(
      original.poll(
        expiredTimeouts(random.nextInt(expiredTimeouts.length)),
        units(random.nextInt(units.length))
      )
    )
    assertEquals("[]", original.toString)
    assertTrue(Arrays.equals(original.toArray(), Array.empty[Object]))
    assertFalse(original.iterator().hasNext())
    assertThrows(
      classOf[java.util.NoSuchElementException],
      () => {
        original.element()
        ()
      }
    )
    assertThrows(
      classOf[java.util.NoSuchElementException],
      () => {
        original.iterator().next()
        ()
      }
    )
    assertThrows(
      classOf[java.util.NoSuchElementException],
      () => {
        original.remove()
        ()
      }
    )
    for (i <- 0 until size) {
      assertEquals(i, original.size())
      assertTrue(original.offer(new Item(i)))
      assertEquals(Integer.MAX_VALUE, original.remainingCapacity())
    }
    assertFalse(original.isEmpty())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      assertEquals(original.remove().intValue(), copy.remove().intValue())
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: PriorityQueueTest.java r1.49, testSerialization.
  @Test def priorityQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new PriorityQueue[Item](size)
    assertTrue(original.isEmpty())
    for (i <- (size - 1) to 0 by -2) assertTrue(original.offer(new Item(i)))
    for (i <- (size & 1) until size by 2)
      assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())
    assertEquals(0, original.peek().intValue())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      assertEquals(original.remove().intValue(), copy.remove().intValue())
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: PriorityBlockingQueueTest.java r1.87, testSerialization.
  @Test def priorityBlockingQueueSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new PriorityBlockingQueue[Item](size)
    assertTrue(original.isEmpty)
    for (i <- (size - 1) to 0 by -2) assertTrue(original.offer(new Item(i)))
    for (i <- (size & 1) until size by 2)
      assertTrue(original.offer(new Item(i)))
    assertFalse(original.isEmpty)
    assertEquals(Integer.MAX_VALUE, original.remainingCapacity())
    assertEquals(size, original.size())
    assertEquals(0, original.peek().intValue())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    while (!original.isEmpty) {
      assertFalse(copy.isEmpty)
      assertEquals(original.remove().intValue(), copy.remove().intValue())
    }
    assertTrue(copy.isEmpty)
  }

  // JSR-166 CVS: AtomicBooleanTest.java r1.30, testSerialization.
  @Test def atomicBooleanSerialization(): Unit = {
    val original = new AtomicBoolean()
    val falseSnapshot = serialClone(original)
    original.set(true)
    val trueSnapshot = serialClone(original)
    assertTrue(original.get())
    assertFalse(falseSnapshot.get())
    assertTrue(trueSnapshot.get())
  }

  // JSR-166 CVS: AtomicIntegerTest.java r1.33, testSerialization.
  @Test def atomicIntegerSerialization(): Unit = {
    val original = new AtomicInteger()
    val initial = serialClone(original)
    assertNotSame(original, initial)
    original.set(22)
    val updated = serialClone(original)
    assertEquals(22, original.get())
    assertEquals(0, initial.get())
    assertEquals(22, updated.get())
  }

  // JSR-166 CVS: AtomicLongTest.java r1.34, testSerialization.
  @Test def atomicLongSerialization(): Unit = {
    val original = new AtomicLong()
    val initial = serialClone(original)
    assertNotSame(original, initial)
    original.set(-22L)
    val updated = serialClone(original)
    assertNotSame(initial, updated)
    assertEquals(-22L, original.get())
    assertEquals(0L, initial.get())
    assertEquals(-22L, updated.get())
  }

  // JSR-166 CVS: LongAdderTest.java r1.9, testSerialization.
  @Test def longAdderSerialization(): Unit = {
    val original = new LongAdder()
    val initial = serialClone(original)
    assertNotSame(original, initial)
    original.add(-22L)
    val updated = serialClone(original)
    assertNotSame(initial, updated)
    assertEquals(-22L, original.sum())
    assertEquals(0L, initial.sum())
    assertEquals(-22L, updated.sum())
  }

  // JSR-166 CVS: DoubleAdderTest.java r1.8, testSerialization.
  @Test def doubleAdderSerialization(): Unit = {
    val original = new DoubleAdder()
    val initial = serialClone(original)
    assertNotSame(original, initial)
    original.add(-22.0)
    val updated = serialClone(original)
    // The CVS JUnit 3 overload compares boxed doubles.
    assertEquals(Double.box(-22.0), Double.box(original.sum()))
    assertEquals(Double.box(0.0), Double.box(initial.sum()))
    assertEquals(Double.box(-22.0), Double.box(updated.sum()))
  }

  // JSR-166 CVS: AtomicReferenceTest.java r1.31, testSerialization.
  @Test def atomicReferenceSerialization(): Unit = {
    val original = new AtomicReference[Item]()
    val initial = serialClone(original)
    assertNotSame(original, initial)
    val one = new Item(1)
    original.set(one)
    val updated = serialClone(original)
    assertNotSame(initial, updated)
    assertEquals(one, original.get())
    assertNull(initial.get())
    assertEquals(one, updated.get())
  }

  // JSR-166 CVS: AtomicIntegerArrayTest.java r1.39, testSerialization.
  @Test def atomicIntegerArraySerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new AtomicIntegerArray(size)
    for (i <- 0 until size) original.set(i, -i)

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.length(), copy.length())
    for (i <- 0 until size) {
      assertEquals(original.get(i), copy.get(i))
    }
  }

  // JSR-166 CVS: AtomicLongArrayTest.java r1.38, testSerialization.
  @Test def atomicLongArraySerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new AtomicLongArray(size)
    for (i <- 0 until size) original.set(i, -i.toLong)

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.length(), copy.length())
    for (i <- 0 until size) {
      assertEquals(original.get(i), copy.get(i))
    }
  }

  // JSR-166 CVS: AtomicReferenceArrayTest.java r1.40, testSerialization.
  @Test def atomicReferenceArraySerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val minusOne = new Item(-1)
    val original = new AtomicReferenceArray[Item](size)
    for (i <- 0 until size) original.set(i, minusOne)

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.length(), copy.length())
    for (i <- 0 until size) {
      assertEquals(original.get(i), copy.get(i))
    }
  }

  // JSR-166 CVS: ReentrantLockTest.java r1.71, testSerialization.
  @Test def reentrantLockSerialization(): Unit =
    checkReentrantLockSerialization(fair = false)

  @Test def reentrantLockSerializationFair(): Unit =
    checkReentrantLockSerialization(fair = true)

  private def checkReentrantLockSerialization(fair: Boolean): Unit = {
    val original = new ReentrantLock(fair)
    original.lock()
    try {
      val copy = serialClone(original)
      assertEquals(fair, original.isFair())
      assertEquals(original.isFair(), copy.isFair())
      assertTrue(original.isLocked())
      assertFalse(copy.isLocked())
      assertEquals(1, original.getHoldCount())
      assertEquals(0, copy.getHoldCount())
      copy.lock()
      try {
        copy.lock()
        try {
          assertTrue(copy.isLocked())
          assertEquals(2, copy.getHoldCount())
          assertEquals(1, original.getHoldCount())
        } finally copy.unlock()
      } finally copy.unlock()
      assertTrue(original.isLocked())
      assertFalse(copy.isLocked())
    } finally original.unlock()
  }

  // JSR-166 CVS: ReentrantReadWriteLockTest.java r1.84, testSerialization.
  @Test def reentrantReadWriteLockSerialization(): Unit =
    checkReentrantReadWriteLockSerialization(fair = false)

  @Test def reentrantReadWriteLockSerializationFair(): Unit =
    checkReentrantReadWriteLockSerialization(fair = true)

  private def checkReentrantReadWriteLockSerialization(fair: Boolean): Unit = {
    val original = new ReentrantReadWriteLock(fair)
    original.writeLock().lock()
    try {
      original.readLock().lock()
      try {
        val copy = serialClone(original)
        assertEquals(original.isFair(), copy.isFair())
        assertTrue(original.isWriteLocked())
        assertFalse(copy.isWriteLocked())
        assertEquals(1, original.getReadLockCount())
        assertEquals(0, copy.getReadLockCount())

        copy.writeLock().lock()
        try {
          copy.readLock().lock()
          try {
            assertTrue(copy.isWriteLocked())
            assertEquals(1, copy.getReadLockCount())
          } finally copy.readLock().unlock()
        } finally copy.writeLock().unlock()

        assertFalse(copy.isWriteLocked())
        assertEquals(1, original.getReadLockCount())
        assertEquals(0, copy.getReadLockCount())
      } finally original.readLock().unlock()
    } finally original.writeLock().unlock()
  }

  // JSR-166 CVS: StampedLockTest.java r1.47, testSerialization.
  // A serialized lock deserializes as unlocked.
  @Test def stampedLockSerialization(): Unit = {
    val original = new StampedLock()
    val originalStamp = original.writeLock()
    try {
      val copy = serialClone(original)
      assertTrue(original.isWriteLocked())
      assertFalse(copy.isWriteLocked())

      // A bad deserialized state must fail rather than block the test.
      val copyStamp = copy.tryWriteLock()
      assertTrue(copyStamp != 0L)
      try assertTrue(copy.isWriteLocked())
      finally copy.unlockWrite(copyStamp)

      assertFalse(copy.isWriteLocked())
    } finally original.unlockWrite(originalStamp)
  }

  // JSR-166 CVS: SemaphoreTest.java r1.45, testSerialization.
  @Test def semaphoreSerialization(): Unit =
    checkSemaphoreSerialization(fair = false)

  @Test def semaphoreSerializationFair(): Unit =
    checkSemaphoreSerialization(fair = true)

  private def checkSemaphoreSerialization(fair: Boolean): Unit = {
    val original = new Semaphore(3, fair)
    original.acquire()
    original.acquire()
    original.release()

    val copy = serialClone(original)
    assertEquals(fair, original.isFair())
    assertEquals(fair, copy.isFair())
    assertEquals(2, original.availablePermits())
    assertEquals(2, copy.availablePermits())
    copy.acquire()
    copy.acquire()
    copy.release()
    assertEquals(2, original.availablePermits())
    assertEquals(1, copy.availablePermits())
    assertFalse(original.hasQueuedThreads())
    assertFalse(copy.hasQueuedThreads())

    checkQueuedSemaphoreSerialization(fair)
  }

  private def checkQueuedSemaphoreSerialization(fair: Boolean): Unit = {
    val original = new JSR166ObjectStreamTest.QueueInspectableSemaphore(fair)
    val workerFailure = new AtomicReference[Throwable]()
    val waiter = new Thread(
      () => original.acquire(),
      "jsr166-semaphore-serialization"
    )
    val timeoutMillis = 10000L
    waiter.setDaemon(true)
    waiter.setUncaughtExceptionHandler((_, failure) =>
      workerFailure.set(failure)
    )
    waiter.start()
    try {
      val deadline =
        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
      while (!original.hasQueuedThread(waiter) && waiter.isAlive() &&
          System.nanoTime() - deadline < 0L) Thread.`yield`()
      assertTrue(
        "waiter did not enter the original queue",
        original.hasQueuedThread(waiter)
      )
      assertTrue(original.hasQueuedThreads())
      assertTrue(waiter.isAlive())

      val copy = serialClone(original)
      assertEquals(fair, original.isFair())
      assertEquals(fair, copy.isFair())
      assertEquals(0, original.availablePermits())
      assertEquals(0, copy.availablePermits())
      assertTrue(original.hasQueuedThreads())
      assertFalse(copy.hasQueuedThreads())

      original.release()
      waiter.join(timeoutMillis)
      assertFalse("waiter did not finish after release", waiter.isAlive())
      assertNull("waiter failed", workerFailure.get())
      assertFalse(original.hasQueuedThreads())
      assertFalse(copy.hasQueuedThreads())
    } finally {
      if (waiter.isAlive()) {
        waiter.interrupt()
        waiter.join(timeoutMillis)
      }
    }
  }

  // JSR-166 CVS: AbstractQueuedSynchronizerTest.java r1.73, testSerialization.
  @Test def abstractQueuedSynchronizerSerialization(): Unit = {
    val original = new JSR166ObjectStreamTest.IntStateMutex
    val unlockedCopy = serialClone(original)
    assertNotSame(original, unlockedCopy)
    assertFalse(unlockedCopy.isHeldExclusively())

    val workerFailure = new AtomicReference[Throwable]()
    val waiter = new Thread(
      () =>
        try {
          original.acquireInterruptibly()
          fail("expected InterruptedException")
        } catch {
          case _: InterruptedException => assertFalse(Thread.interrupted())
        },
      "jsr166-aqs-serialization"
    )
    val timeoutMillis = 10000L
    waiter.setDaemon(true)
    waiter.setUncaughtExceptionHandler((_, failure) =>
      workerFailure.set(failure)
    )

    original.acquire()
    val copy =
      try {
        waiter.start()
        val deadline =
          System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!original.isQueued(waiter) && waiter.isAlive() &&
            System.nanoTime() - deadline < 0L) Thread.`yield`()
        assertTrue("waiter did not enter the queue", original.isQueued(waiter))
        assertTrue(waiter.isAlive())
        assertTrue(original.isHeldExclusively())

        val lockedCopy = serialClone(original)
        assertNotSame(original, lockedCopy)
        assertTrue(lockedCopy.isHeldExclusively())
        original.assertHasExclusiveQueuedThreads(waiter)
        lockedCopy.assertHasExclusiveQueuedThreads()

        waiter.interrupt()
        waiter.join(timeoutMillis)
        assertFalse(
          "waiter did not finish after interruption",
          waiter.isAlive()
        )
        assertNull("waiter failed", workerFailure.get())
        lockedCopy
      } finally {
        try {
          if (waiter.isAlive()) {
            waiter.interrupt()
            waiter.join(timeoutMillis)
          }
        } finally original.release()
      }

    assertFalse(original.isHeldExclusively())
    assertTrue(copy.isHeldExclusively())
    original.assertHasExclusiveQueuedThreads()
    copy.assertHasExclusiveQueuedThreads()
  }

  // JSR-166 CVS: AbstractQueuedLongSynchronizerTest.java r1.53, testSerialization.
  @Test def abstractQueuedLongSynchronizerSerialization(): Unit = {
    val original = new JSR166ObjectStreamTest.LongStateMutex
    val unlockedCopy = serialClone(original)
    assertNotSame(original, unlockedCopy)
    assertFalse(unlockedCopy.isHeldExclusively())

    val workerFailure = new AtomicReference[Throwable]()
    val waiter = new Thread(
      () =>
        try {
          original.acquireInterruptibly()
          fail("expected InterruptedException")
        } catch {
          case _: InterruptedException => assertFalse(Thread.interrupted())
        },
      "jsr166-aqls-serialization"
    )
    val timeoutMillis = 10000L
    waiter.setDaemon(true)
    waiter.setUncaughtExceptionHandler((_, failure) =>
      workerFailure.set(failure)
    )

    original.acquire()
    val copy =
      try {
        waiter.start()
        val deadline =
          System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!original.isQueued(waiter) && waiter.isAlive() &&
            System.nanoTime() - deadline < 0L) Thread.`yield`()
        assertTrue("waiter did not enter the queue", original.isQueued(waiter))
        assertTrue(waiter.isAlive())
        assertTrue(original.isHeldExclusively())

        val lockedCopy = serialClone(original)
        assertNotSame(original, lockedCopy)
        assertTrue(lockedCopy.isHeldExclusively())
        original.assertHasExclusiveQueuedThreads(waiter)
        lockedCopy.assertHasExclusiveQueuedThreads()

        waiter.interrupt()
        waiter.join(timeoutMillis)
        assertFalse(
          "waiter did not finish after interruption",
          waiter.isAlive()
        )
        assertNull("waiter failed", workerFailure.get())
        lockedCopy
      } finally {
        try {
          if (waiter.isAlive()) {
            waiter.interrupt()
            waiter.join(timeoutMillis)
          }
        } finally original.release()
      }

    assertFalse(original.isHeldExclusively())
    assertTrue(copy.isHeldExclusively())
    original.assertHasExclusiveQueuedThreads()
    copy.assertHasExclusiveQueuedThreads()
  }

  // JSR-166 CVS: ThreadLocalRandom8Test.java r1.13, testSerialization.
  @Test def threadLocalRandomSerialization(): Unit = {
    assertSame(
      ThreadLocalRandom.current(),
      serialClone(ThreadLocalRandom.current())
    )
    // In the current implementation, there is exactly one shared instance.
    if (java.lang.Boolean.getBoolean("jsr166.testImplementationDetails")) {
      assertSame(
        ThreadLocalRandom.current(),
        CompletableFuture
          .supplyAsync[ThreadLocalRandom](() =>
            serialClone(ThreadLocalRandom.current())
          )
          .join()
      )
    }
  }

  // JSR-166 CVS: TreeMapTest.java r1.37, testSerialization.
  @Test def treeMapSerialization(): Unit = {
    val original = new TreeMap[Item, String]()
    def put(key: Int, value: String): Unit = {
      val _ = original.put(new Item(key), value)
    }
    assertTrue(original.isEmpty())
    put(1, "A")
    put(5, "E")
    put(3, "C")
    put(2, "B")
    put(4, "D")
    assertFalse(original.isEmpty())
    assertEquals(5, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: TreeSubMapTest.java r1.26, testSerialization.
  @Test def treeSubMapSerialization(): Unit = {
    val map = new TreeMap[Item, String]()
    def put(key: Item, value: String): Unit = {
      val _ = map.put(key, value)
    }
    val one = new Item(1)
    val seven = new Item(7)
    assertTrue(map.isEmpty())
    put(new Item(0), "Z")
    put(one, "A")
    put(new Item(5), "E")
    put(new Item(3), "C")
    put(new Item(2), "B")
    put(new Item(4), "D")
    put(seven, "F")
    assertFalse(map.isEmpty())
    assertEquals(7, map.size())
    val original = map.subMap(one, true, seven, false)
    val copy = serialClone(original)

    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: TreeSubMapTest.java r1.26,
  // testDescendingSerialization.
  @Test def treeSubMapDescendingSerialization(): Unit = {
    val map = new TreeMap[Item, String]()
    def put(key: Item, value: String): Unit = {
      val _ = map.put(key, value)
    }
    assertTrue(map.isEmpty())
    put(new Item(-1), "A")
    put(new Item(-5), "E")
    put(new Item(-3), "C")
    put(new Item(-2), "B")
    put(new Item(-4), "D")
    assertFalse(map.isEmpty())
    assertEquals(5, map.size())
    val original = map.descendingMap()
    val copy = serialClone(original)

    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
  }

  // JSR-166 CVS: TreeSetTest.java r1.50, testSerialization.
  @Test def treeSetSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new TreeSet[Item]()
    assertTrue(original.isEmpty())
    for (i <- (size - 1) to 0 by -2) assertTrue(original.add(new Item(i)))
    for (i <- (size & 1) until size by 2) assertTrue(original.add(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.pollFirst()
      val copyFirst = copy.pollFirst()
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: TreeSubSetTest.java r1.40, testSerialization.
  @Test def treeSubSetSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val items = Array.tabulate(size)(i => new Item(i))
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    for (i <- (size - 1) to 0 by -2) assertTrue(set.add(items(i)))
    for (i <- (size & 1) until size by 2) assertTrue(set.add(items(i)))
    assertTrue(set.add(new Item(-size)))
    assertTrue(set.add(new Item(size)))
    val original = set.subSet(items(0), true, new Item(size), false)
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.pollFirst()
      val copyFirst = copy.pollFirst()
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: TreeSubSetTest.java r1.40, testDescendingSerialization.
  @Test def treeSubSetDescendingSerialization(): Unit = {
    val set = new TreeSet[Item]()
    assertTrue(set.isEmpty())
    for (i <- 1 to 5) {
      val _ = set.add(new Item(-i))
    }
    val original = set.descendingSet()
    assertEquals(5, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.pollFirst()
      val copyFirst = copy.pollFirst()
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }

  // JSR-166 CVS: TimeUnitTest.java r1.37, testSerialization.
  @Test def timeUnitSerialization(): Unit = {
    for (unit <- TimeUnit.values()) assertSame(unit, serialClone(unit))
  }

  // JSR-166 CVS: VectorTest.java r1.13, testSerialization (Doug Lea and Martin Buchholz).
  @Test def vectorSerialization(): Unit = {
    val size = 32 // JSR166TestCase.SIZE
    val original = new Vector[Item]()
    assertTrue(original.isEmpty())
    for (i <- 0 until size) assertTrue(original.add(new Item(i)))
    assertFalse(original.isEmpty())
    assertEquals(size, original.size())

    val copy = serialClone(original)
    assertNotSame(original, copy)
    assertEquals(original.size(), copy.size())
    assertEquals(original.toString, copy.toString)
    assertTrue(Arrays.equals(original.toArray(), copy.toArray()))
    assertEquals(original, copy)
    assertEquals(copy, original)
    while (!original.isEmpty()) {
      assertFalse(copy.isEmpty())
      val first = original.remove(0)
      val copyFirst = copy.remove(0)
      if (first ne copyFirst) assertEquals(first.value, copyFirst.value)
    }
    assertTrue(copy.isEmpty())
  }
}
