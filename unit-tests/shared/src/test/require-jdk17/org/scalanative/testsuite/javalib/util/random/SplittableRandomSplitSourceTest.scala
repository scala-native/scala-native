package org.scalanative.testsuite.javalib.util.random

import java.util.random.RandomGenerator.SplittableGenerator
import java.util.stream.Stream
import java.util.{Random, SplittableRandom}

import org.junit.Assert._
import org.junit.Test

class SplittableRandomSplitSourceTest {

  private final class FixedSource(words: Array[Long])
      extends Random(0L)
      with SplittableGenerator {
    var draws = 0
    var splitCalls = 0

    override def nextLong(): Long = {
      val word = words(draws)
      draws += 1
      word
    }

    override def split(): SplittableGenerator = {
      splitCalls += 1
      new FixedSource(words)
    }

    override def split(source: SplittableGenerator): SplittableGenerator =
      unexpected("split(source)")

    override def splits(streamSize: Long): Stream[SplittableGenerator] =
      unexpected("splits(size)")

    override def splits(
        source: SplittableGenerator
    ): Stream[SplittableGenerator] =
      unexpected("splits(source)")

    override def splits(
        streamSize: Long,
        source: SplittableGenerator
    ): Stream[SplittableGenerator] =
      unexpected("splits(size, source)")

    private def unexpected(operation: String): Nothing =
      throw new AssertionError(s"The source was asked to perform $operation")
  }

  private def fixedWords(): Array[Long] = Array(
    0x123456789abcdefL,
    0x5eed123456789abcL,
    0x13579bdf2468aceL,
    0x2a09e667f3bcc909L
  )

  private def assertLongs(
      rng: SplittableGenerator,
      first: Long,
      second: Long,
      third: Long
  ): Unit = {
    assertEquals(first, rng.nextLong())
    assertEquals(second, rng.nextLong())
    assertEquals(third, rng.nextLong())
  }

  // These literal sequences were observed through the Java 21 and 25 public APIs.
  @Test def testSplitUsesDistinctSourceBits(): Unit = {
    for (seed <- Array(11L, 37L)) {
      val origin = new SplittableRandom(seed)
      val source = new FixedSource(fixedWords())
      val child: SplittableRandom = origin.split(source)

      assertEquals(2, source.draws)
      assertEquals(0, source.splitCalls)
      assertEquals(new SplittableRandom(seed).nextLong(), origin.nextLong())
      assertLongs(
        child,
        7509691476772319345L,
        -1409322985361122180L,
        -4997157703240684129L
      )
    }

    val source = new FixedSource(
      Array(0x123456789abcdefL, 0x2a09e667f3bcc909L)
    )
    val child = new SplittableRandom(11L).split(source)
    assertEquals(2, source.draws)
    assertEquals(0, source.splitCalls)
    assertLongs(
      child,
      1180372241701115738L,
      2685339038370024171L,
      -1712687697518888795L
    )
  }

  @Test def testSizedSplitsUseEachPairOfSourceBits(): Unit = {
    val source = new FixedSource(fixedWords())
    val children = new SplittableRandom(11L).splits(2L, source).iterator()

    assertTrue(children.hasNext())
    val first = children.next()
    assertTrue(first.isInstanceOf[SplittableRandom])
    assertLongs(
      first,
      7509691476772319345L,
      -1409322985361122180L,
      -4997157703240684129L
    )

    assertTrue(children.hasNext())
    val second = children.next()
    assertTrue(second.isInstanceOf[SplittableRandom])
    assertLongs(
      second,
      3343071070462343207L,
      -327443912124152648L,
      -7752982298456321599L
    )

    assertFalse(children.hasNext())
    assertEquals(4, source.draws)
    assertEquals(0, source.splitCalls)
  }

  @Test def testNoArgSplitAndExplicitSelfUseDifferentState(): Unit = {
    val noArg = new SplittableRandom(11L)
    val explicitSelf = new SplittableRandom(11L)
    val implicitSelf = new SplittableRandom(11L)

    assertLongs(
      noArg.split(),
      4571796205088123569L,
      3858759985714206617L,
      -3018208404754226688L
    )
    assertLongs(
      explicitSelf.split(explicitSelf),
      786610187455311901L,
      -1707156644035039720L,
      6901238807335610833L
    )
    assertLongs(
      implicitSelf.splits().limit(1L).findFirst().get(),
      786610187455311901L,
      -1707156644035039720L,
      6901238807335610833L
    )

    assertEquals(-6676940282306817427L, noArg.nextLong())
    assertEquals(-6676940282306817427L, explicitSelf.nextLong())
    assertEquals(-6676940282306817427L, implicitSelf.nextLong())
  }
}
