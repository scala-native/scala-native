package org.scalanative.testsuite.javalib.util.random

import java.util.Random
import java.util.random.RandomGenerator

import org.junit.Assert._
import org.junit.Test

class RandomGeneratorDirectImplementationTest {
  private final class CountingGenerator(seed: Long) extends RandomGenerator {
    private val delegate = new Random(seed)
    private var count = 0

    def draws: Int = count

    override def nextLong(): Long = {
      count += 1
      delegate.nextLong()
    }
  }

  @Test def directImplementationInheritsNextGaussian(): Unit = {
    val source = new CountingGenerator(41L)
    val generator: RandomGenerator = source
    val sample = generator.nextGaussian()

    assertTrue("finite Gaussian sample", java.lang.Double.isFinite(sample))
    assertTrue("Gaussian sampler used the supplied generator", source.draws > 0)
  }

  @Test def directImplementationInheritsNextExponential(): Unit = {
    val source = new CountingGenerator(73L)
    val generator: RandomGenerator = source
    val sample = generator.nextExponential()

    assertTrue("finite exponential sample", java.lang.Double.isFinite(sample))
    assertTrue("nonnegative exponential sample", sample >= 0.0)
    assertTrue(
      "exponential sampler used the supplied generator",
      source.draws > 0
    )
  }
}
