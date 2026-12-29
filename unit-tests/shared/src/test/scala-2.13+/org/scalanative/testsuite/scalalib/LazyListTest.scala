package org.scalanative.testsuite.scalalib

import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

class LazyListTest {

  @Test def evaluatesElementsOnce(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val evaluated = new AtomicInteger()
    val list = LazyList.tabulate(1000) { i =>
      evaluated.incrementAndGet()
      i
    }
    val sums = new Array[Int](4)
    val threads =
      Array.tabulate(sums.length)(i => new Thread(() => sums(i) = list.sum))
    threads.foreach(_.start())
    threads.foreach(_.join())
    sums.foreach(assertEquals(499500, _))
    assertEquals(1000, evaluated.get())
  }
}
