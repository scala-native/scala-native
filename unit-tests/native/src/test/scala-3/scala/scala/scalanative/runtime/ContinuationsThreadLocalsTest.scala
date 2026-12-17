package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, LinkedBlockingQueue, TimeUnit}

// `Array` alone is scala.scalanative.runtime.Array in this package.
import scala.Array

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.{
  isContinuationsSupported, isMultithreadingEnabled
}
import scala.scalanative.unsafe.Ptr

import Continuations._

/** A continuation resumed on another thread has to see that thread's
 *  thread-locals, also in a frame that read them before it was suspended
 *  (#5149).
 */
class ContinuationsThreadLocalsTest:
  import ContinuationsThreadLocalsTest._

  @Test def threadLocalsFollowTheCarrierAcrossSuspend(): Unit =
    if isContinuationsSupported && isMultithreadingEnabled then
      val workers = 4
      val fibers = 8
      val hops = 2000

      val carriers = Array.tabulate(workers)(new Carrier(_))
      val finished = new CountDownLatch(fibers)
      val failure = new AtomicReference[String](null)
      @volatile var done = false

      def hop(fiber: Fiber)(using BoundaryLabel[Unit]): Unit =
        var i = 0
        while i < hops do
          val from = fiber.carrier
          val before = mismatch(from)
          if before != null then
            failure.compareAndSet(null, s"$before before suspend, hop $i")

          val target = carriers((from.index + 1) % workers)
          suspend[Unit] { k =>
            fiber.resume = k
            target.ready.put(fiber)
          }

          val to = fiber.carrier
          val after = mismatch(to)
          if after != null then
            failure.compareAndSet(
              null,
              s"$after after suspend, hop $i: fiber ${fiber.id} moved from " +
                s"carrier ${from.index} to ${to.index}"
            )
          i += 1

      def workerLoop(self: Carrier): Unit =
        // Read here, in a frame that never leaves this thread.
        self.thread = Thread.currentThread()
        self.nativeThread = NativeThread.currentNativeThread
        self.threadInfo = NativeThread.TLS.currentThreadInfo()
        while !done do
          val fiber = self.ready.poll(50, TimeUnit.MILLISECONDS)
          if fiber != null then
            fiber.carrier = self
            val resume = fiber.resume
            if resume == null then
              boundary[Unit] {
                hop(fiber)
                finished.countDown()
              }
            else
              fiber.resume = null
              resume()

      val threads = carriers.map { carrier =>
        val thread =
          new Thread(() => workerLoop(carrier), s"tls-carrier-${carrier.index}")
        thread.start()
        thread
      }
      try
        var id = 0
        while id < fibers do
          carriers(id % workers).ready.put(new Fiber(id))
          id += 1
        assertTrue(
          s"Timed out, failure=${failure.get()}",
          finished.await(120, TimeUnit.SECONDS)
        )
      finally
        done = true
        threads.foreach(_.join(20000))

      assertNull(failure.get(), failure.get())

object ContinuationsThreadLocalsTest:
  final class Fiber(val id: Int):
    // Set by the carrier about to run the fiber; avoids a thread-local read.
    @volatile var carrier: Carrier = null
    @volatile var resume: () => Unit = null

  final class Carrier(val index: Int):
    val ready = new LinkedBlockingQueue[Fiber]()
    @volatile var thread: Thread = null
    @volatile var nativeThread: NativeThread = null
    @volatile var threadInfo: Ptr[NativeThread.ThreadInfo] = null

  // Inlined and unguarded, so the reads on both sides of a suspend share a
  // frame and the optimizer is free to merge them.
  private inline def mismatch(carrier: Carrier): String =
    val javaThread = Thread.currentThread()
    val thread = NativeThread.currentThread
    val nativeThread = NativeThread.currentNativeThread
    val threadInfo = NativeThread.TLS.currentThreadInfo()
    if javaThread ne carrier.thread then "Thread.currentThread"
    else if thread ne carrier.thread then "NativeThread.currentThread"
    else if nativeThread ne carrier.nativeThread then
      "NativeThread.currentNativeThread"
    else if threadInfo != carrier.threadInfo then "currentThreadInfo"
    else null
