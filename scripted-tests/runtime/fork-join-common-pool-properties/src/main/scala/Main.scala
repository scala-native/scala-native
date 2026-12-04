// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{
  CountDownLatch, ForkJoinPool, ForkJoinTask, RejectedExecutionException,
  TimeUnit
}

object Main {
  private val Parallelism =
    "java.util.concurrent.ForkJoinPool.common.parallelism"
  private val Spares = "java.util.concurrent.ForkJoinPool.common.maximumSpares"

  // A fresh process calls this before any use of the common pool.
  private def openPool(
      parallelism: Option[String],
      spares: Option[String]
  ): ForkJoinPool = {
    System.clearProperty(Parallelism)
    System.clearProperty(Spares)
    parallelism.foreach(System.setProperty(Parallelism, _))
    spares.foreach(System.setProperty(Spares, _))
    ForkJoinPool.commonPool()
  }

  private def assertPreset(pool: ForkJoinPool): Unit = {
    val rejected =
      try {
        pool.setParallelism(2)
        false
      } catch { case _: UnsupportedOperationException => true }
    assert(rejected, "explicit parallelism must be preset")
  }

  private def assertDisabled(rawValue: String): Unit = {
    val pool = openPool(Some(rawValue), None)
    assert(pool.getParallelism() == 1, "the public getter is floored at one")
    // Scala Native's diagnostic exposes the raw target even for a disabled pool.
    assert(pool.toString().contains(", parallelism = 0, "), pool.toString())
    assertPreset(pool)
  }

  private def assertCompensation(
      pool: ForkJoinPool,
      expectRejection: Boolean
  ): Unit = {
    val done = new CountDownLatch(1)
    val failure = new AtomicReference[Throwable]()
    pool.execute(new Runnable() {
      override def run(): Unit =
        try {
          assert(
            ForkJoinTask.getPool() eq pool,
            "expected the actual common pool worker"
          )
          assert(
            pool.getPoolSize() == 1,
            "expected a singleton before compensation"
          )
          assert(pool.getActiveThreadCount() == 1, "expected one active worker")
          var blockCalls = 0
          val blocker = new ForkJoinPool.ManagedBlocker {
            override def isReleasable(): Boolean = blockCalls != 0
            override def block(): Boolean = {
              blockCalls += 1
              true
            }
          }
          val rejected =
            try {
              ForkJoinPool.managedBlock(blocker)
              false
            } catch { case _: RejectedExecutionException => true }
          assert(
            rejected == expectRejection,
            s"unexpected compensation outcome: rejected=$rejected"
          )
          val expectedCalls = if (expectRejection) 0 else 1
          assert(
            blockCalls == expectedCalls,
            s"expected $expectedCalls block calls, got $blockCalls"
          )
        } catch {
          case t: Throwable => failure.set(t)
        } finally done.countDown()
    })
    // Use a plain latch, not a join that could execute the task on this thread.
    assert(
      done.await(10L, TimeUnit.SECONDS),
      "the common pool worker did not finish"
    )
    val error = failure.get()
    if (error != null) throw error
  }

  private def assertEditableAndCompensate(
      rawParallelism: Option[String],
      expectRejection: Boolean
  ): Unit = {
    val pool = openPool(rawParallelism, Some("0"))
    pool.setParallelism(1)
    assert(pool.getParallelism() == 1)
    assertCompensation(pool, expectRejection)
  }

  def main(args: Array[String]): Unit = {
    assert(args.length == 1, "expected one scenario")
    val scenario = args(0)
    scenario match {
      case "zero-parallelism"     => assertDisabled("0")
      case "negative-parallelism" => assertDisabled("-7")
      case "oversize-parallelism" =>
        val pool = openPool(Some("2147483647"), None)
        assert(pool.getParallelism() == 32767)
        assertPreset(pool)
      case "malformed-parallelism" =>
        assertEditableAndCompensate(Some("bad"), expectRejection = false)
      case "overflow-parallelism" =>
        assertEditableAndCompensate(Some("2147483648"), expectRejection = false)
      case "absent-parallelism" =>
        assertEditableAndCompensate(None, expectRejection = true)
      case "zero-spares" =>
        val pool = openPool(Some("1"), Some("0"))
        assert(pool.getParallelism() == 1)
        assertPreset(pool)
        assertCompensation(pool, expectRejection = true)
      case "malformed-spares" =>
        val pool = openPool(Some("1"), Some("bad"))
        assert(pool.getParallelism() == 1)
        assertPreset(pool)
        assertCompensation(pool, expectRejection = false)
      case _ =>
        throw new IllegalArgumentException(s"unknown scenario: $scenario")
    }
    println(s"PASS $scenario")
  }
}
