/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 *
 * The object-stream helpers are adapted from JSR166TestCase.java r1.276,
 * written by Doug Lea and Martin Buchholz under the same dedication.
 */
package org.scalanative.testsuite.javalib.util.concurrent

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, ObjectInputStream,
  ObjectOutputStream
}
import java.util.Arrays
import java.util.concurrent.atomic.{
  AtomicIntegerArray, AtomicLongArray, AtomicReferenceArray
}
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.{
  ArrayBlockingQueue, CompletableFuture, ConcurrentLinkedQueue,
  CopyOnWriteArrayList, CopyOnWriteArraySet, LinkedBlockingQueue,
  PriorityBlockingQueue, SynchronousQueue, ThreadLocalRandom, TimeUnit
}

import org.junit.Assert._
import org.junit.Test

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

  // JSR-166 CVS: TimeUnitTest.java r1.37, testSerialization.
  @Test def timeUnitSerialization(): Unit = {
    for (unit <- TimeUnit.values()) assertSame(unit, serialClone(unit))
  }
}
