package org.scalanative.testsuite.javalib.util

import java.util.Arrays

import org.junit.Assert._
import org.junit.Test

/* Arrays.mismatch and compare process many elements at once: every length
 * around sizes of blocks, ranges at any offset, a difference at each position.
 */
class ArraysVectorMismatchTestOnJDK9 {
  private val lengths = (0 to 140) ++ Seq(191, 192, 193, 200)

  private def positions(len: Int): Seq[Int] =
    if (len <= 72) 0 until len
    else ((0 until len by 5) ++ (len - 9 until len)).distinct

  /* `mismatch` and `compare` get arrays with ranges of `len` elements from 3
   * and `offset`, `change` changes an element.
   */
  private def check[A](
      create: Int => A,
      change: (A, Int) => Unit,
      mismatch: (A, Int, Int, A, Int, Int) => Int,
      compare: (A, Int, Int, A, Int, Int) => Int
  ): Unit =
    for (len <- lengths; offset <- Seq(3, 4)) {
      val a = create(len + 20)
      // Elements outside of ranges differ
      change(a, 2)
      change(a, 3 + len)
      def b() = {
        val array = create(len + 20 + offset - 3)
        val moved = create(len + 20)
        System.arraycopy(moved, 3, array, offset, len)
        array
      }
      val same = b()
      assertEquals(-1, mismatch(a, 3, 3 + len, same, offset, offset + len))
      assertEquals(0, compare(a, 3, 3 + len, same, offset, offset + len))
      if (len > 0) {
        val shorter = offset + len - 1
        assertEquals(len - 1, mismatch(a, 3, 3 + len, same, offset, shorter))
        assertEquals(1, compare(a, 3, 3 + len, same, offset, shorter))
      }
      for (at <- positions(len)) {
        val changed = b()
        change(changed, offset + at)
        if (at + 4 < len) change(changed, offset + at + 4)
        assertEquals(
          s"$len at $at",
          at,
          mismatch(a, 3, 3 + len, changed, offset, offset + len)
        )
        assertTrue(compare(a, 3, 3 + len, changed, offset, offset + len) < 0)
      }
    }

  @Test def bytes(): Unit = check[Array[Byte]](
    Array.tabulate(_)(i => (i % 50).toByte),
    (a, i) => a(i) = 100,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def shorts(): Unit = check[Array[Short]](
    Array.tabulate(_)(i => (i - 300).toShort),
    (a, i) => a(i) = 0x7f00,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def chars(): Unit = check[Array[Char]](
    Array.tabulate(_)(i => (i + 300).toChar),
    (a, i) => a(i) = 0xff00,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def ints(): Unit = check[Array[Int]](
    Array.tabulate(_)(i => i - 100),
    (a, i) => a(i) = 1 << 30,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def longs(): Unit = check[Array[Long]](
    Array.tabulate(_)(i => i - 100L),
    (a, i) => a(i) = 1L << 60,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def booleans(): Unit = check[Array[Boolean]](
    new Array[Boolean](_),
    (a, i) => a(i) = true,
    Arrays.mismatch(_, _, _, _, _, _),
    Arrays.compare(_, _, _, _, _, _)
  )

  @Test def unsigned(): Unit =
    for (len <- Seq(5, 40, 150); at <- 0 until len) {
      val bytes = new Array[Byte](len)
      val negative = bytes.clone()
      negative(at) = -1
      assertEquals(1, Integer.signum(Arrays.compare(bytes, negative)))
      assertEquals(-1, Integer.signum(Arrays.compareUnsigned(bytes, negative)))
      val longs = new Array[Long](len)
      val negativeLongs = longs.clone()
      negativeLongs(at) = -1L
      assertEquals(1, Arrays.compare(longs, negativeLongs))
      assertEquals(-1, Arrays.compareUnsigned(longs, negativeLongs))
    }
}
