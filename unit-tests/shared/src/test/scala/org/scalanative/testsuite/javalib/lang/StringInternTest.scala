package org.scalanative.testsuite.javalib.lang

import java.lang.ref.WeakReference
import java.util.concurrent.{ConcurrentHashMap, CountDownLatch}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class StringInternTest {
  import StringInternTest._

  @noinline private def copyOf(s: String): String = new String(s.toCharArray)

  @Test def literalInternsToItself(): Unit = {
    val literal = "intern-literal"
    assertSame(literal, literal.intern())
  }

  @Test def runtimeStringInternsToLiteral(): Unit = {
    val copy = copyOf("intern-ab")
    assertNotSame("intern-ab", copy)
    assertSame("intern-ab", copy.intern())
  }

  @Test def concatenationInternsToLiteral(): Unit = {
    val suffix = copyOf("-suffix")
    assertSame("intern-with-suffix", ("intern-with" + suffix).intern())
  }

  // The same literal in javalib and in this class is a single instance
  @Test def literalsAreSharedAcrossLibraries(): Unit = {
    assertSame("null", String.valueOf(null: AnyRef))
    assertSame("true", java.lang.Boolean.toString(true))
    assertSame("false", copyOf("false").intern())
  }

  @Test def runtimeStringsInternToFirstInstance(): Unit = {
    val content = s"intern-runtime-${System.nanoTime()}"
    val first = copyOf(content)
    val second = copyOf(content)
    assertSame(first, first.intern())
    assertSame(first, second.intern())
  }

  @Test def differentContentsStayDistinct(): Unit = {
    val a = copyOf("intern-diff-a").intern()
    val b = copyOf("intern-diff-b").intern()
    assertNotSame(a, b)
    assertEquals("intern-diff-a", a)
    assertEquals("intern-diff-b", b)
    // "Aa" and "BB" share a hash code
    assertEquals("Aa".hashCode, "BB".hashCode)
    assertSame("Aa", copyOf("Aa").intern())
    assertSame("BB", copyOf("BB").intern())
    assertSame("", copyOf("").intern())
  }

  @Test def manyRuntimeStrings(): Unit = {
    val prefix = s"intern-many-${System.nanoTime()}-"
    val interned = Array.tabulate(5000)(i => copyOf(prefix + i).intern())
    for (i <- interned.indices) {
      assertSame(interned(i), copyOf(prefix + i).intern())
      assertEquals(prefix + i, interned(i))
    }
  }

  @Test def concurrentInterning(): Unit = {
    val threads = if (Platform.isMultithreadingEnabled) 8 else 1
    val keys = 2000
    val prefix = s"intern-concurrent-${System.nanoTime()}-"
    val canonical = new ConcurrentHashMap[Integer, String]()
    val start = new CountDownLatch(1)
    @volatile var failure: Throwable = null
    val workers = Seq.tabulate(threads) { t =>
      new Thread(() =>
        try {
          start.await()
          var i = 0
          while (i < keys) {
            val key = (i * 7 + t * 13) % keys
            val interned = copyOf(prefix + key).intern()
            val previous = canonical.putIfAbsent(key, interned)
            if (previous != null && (previous ne interned))
              throw new AssertionError(s"two canonical instances of $key")
            i += 1
          }
        } catch { case e: Throwable => failure = e }
      )
    }
    if (Platform.isMultithreadingEnabled) {
      workers.foreach(_.start())
      start.countDown()
      workers.foreach(_.join())
    } else {
      start.countDown()
      workers.foreach(_.run())
    }
    if (failure != null) throw failure
    assertEquals(keys, canonical.size())
  }

  // Collections between rounds of garbage make the table drop entries
  @Test def heldStringsSurviveCollections(): Unit = {
    val prefix = s"intern-held-${System.nanoTime()}-"
    val held = Array.tabulate(2000)(i => copyOf(prefix + i).intern())
    for (round <- 0 until 5) {
      var i = 0
      while (i < 20000) {
        copyOf(s"$prefix-garbage-$round-$i").intern()
        i += 1
      }
      System.gc()
    }
    for (i <- held.indices) {
      assertSame(held(i), held(i).intern())
      assertSame(held(i), copyOf(prefix + i).intern())
    }
  }

  @Test def unreferencedInternedStringsAreCollected(): Unit = {
    ClassValueReachabilityTest.assumeCollectable()
    val refs = Seq.fill(8)(
      ClassValueReachabilityTest.onOtherThread(internedWeakly())
    )
    ClassValueReachabilityTest.assertAnyCollected(refs)
  }
}

object StringInternTest {
  @noinline def internedWeakly(): WeakReference[AnyRef] = {
    val s = new String(s"intern-weak-${System.nanoTime()}".toCharArray)
    new WeakReference[AnyRef](s.intern())
  }
}
