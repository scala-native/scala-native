package org.scalanative.testsuite.javalib.util.random

/* JEP356 - Enhanced Pseudo-Random Number Generators
 *
 * Introduced in Java 17.
 */

import java.util.random.RandomGenerator

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class JEP356_RandomGeneratorTestOnJDK17 {

  /* The static method getDefault() is tested in one place, here,
   * because it does not vary by algorithm. It also makes it easier to
   * change if/when the JDK default changes.
   *
   * The static RandomGenerator.of() method is tested in each algorithm file
   * to concentrate testing information that changes by algorithm in the
   * file for that algorithm.  That avoids a huge, hard to maintain, table
   * in this file.
   */

  @Test def getDefault(): Unit = {
    val expectedAlgorithm = ".random.L32X64MixRandom"

    val discoveredAlgorithm =
      RandomGenerator.getDefault().getClass().toString()

    assertTrue(
      s"algorithm tail mismatch, expected suffix: ${expectedAlgorithm} " +
        s"got: ${discoveredAlgorithm}",
      discoveredAlgorithm.endsWith(expectedAlgorithm)
    )
  }

  /* A class implementing RandomGenerator directly is compiled against the
   * JDK interface. It must be able to use the inherited default
   * distribution methods, which must not rely on Scala Native-only state.
   * Issue #5670.
   */
  private final class OnlyNextLong(seed: Long) extends RandomGenerator {
    private val source = new java.util.SplittableRandom(seed)
    var calls = 0

    override def nextLong(): Long = {
      calls += 1
      source.nextLong()
    }
  }

  @Test def directImplementationNextGaussian(): Unit = {
    val rng = new OnlyNextLong(1234L)
    for (_ <- 1 to 1000) {
      val g = rng.nextGaussian()
      assertTrue(
        s"Gaussian sample not finite: $g",
        java.lang.Double.isFinite(g)
      )
    }
    assertTrue("nextLong() of the implementation not used", rng.calls >= 1000)
  }

  @Test def directImplementationNextExponential(): Unit = {
    val rng = new OnlyNextLong(5678L)
    for (_ <- 1 to 1000) {
      val e = rng.nextExponential()
      assertTrue(
        s"exponential sample not finite and >= 0: $e",
        java.lang.Double.isFinite(e) && e >= 0.0
      )
    }
    assertTrue("nextLong() of the implementation not used", rng.calls >= 1000)
  }

  @Test def nextGaussianMeanStddevRejectsNegativeStddev(): Unit = {
    val generators = Seq(
      new OnlyNextLong(1L),
      new java.util.Random(1L),
      new java.util.SplittableRandom(1L),
      RandomGenerator.of("L64X128MixRandom")
    )

    for (rng <- generators) {
      assertThrows(
        classOf[IllegalArgumentException],
        rng.nextGaussian(0.0, -1.0)
      )
      assertThrows(
        classOf[IllegalArgumentException],
        rng.nextGaussian(0.0, Double.NegativeInfinity)
      )
      assertEquals("stddev 0.0", 5.0, rng.nextGaussian(5.0, 0.0), 0.0)
    }
  }

  private final class CountingNextGaussian(seed: Long) extends RandomGenerator {
    private val source = new java.util.SplittableRandom(seed)
    var gaussianCalls = 0

    override def nextLong(): Long = source.nextLong()

    override def nextGaussian(): Double = {
      gaussianCalls += 1
      1000.0
    }
  }

  /* The default nextGaussian(mean, stddev) samples by itself; it does not
   * dispatch to an overridden nextGaussian().
   */
  @Test def nextGaussianMeanStddevDoesNotCallNextGaussian(): Unit = {
    val rng = new CountingNextGaussian(1L)

    val result = rng.nextGaussian(0.0, 1.0)

    assertEquals("overridden nextGaussian() calls", 0, rng.gaussianCalls)
    assertTrue(s"sample out of range: $result", Math.abs(result) < 20.0)
  }
}
