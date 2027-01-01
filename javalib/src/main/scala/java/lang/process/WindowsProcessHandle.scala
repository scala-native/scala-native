package java.lang.process

import java.nio.file.WindowsException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.{CountDownLatch, TimeUnit}

import scala.annotation.tailrec
// Required only for cross-compilation with Scala 2
import scala.language.existentials

import scala.scalanative.javalib.io.ObjectHandle
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.VirtualThread
import scala.scalanative.runtime.io.ReadyCallback
import scala.scalanative.runtime.io.windows.WaitableHandle
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows._

import HandleApi._

private[process] class WindowsProcessHandle(
    private val _pid: DWord,
    private val handle: Handle,
    override val builder: ProcessBuilder
) extends GenericProcessHandle(ObjectHandle(handle)) {
  override final def pid(): Long = _pid.toLong

  override def supportsNormalTermination(): Boolean = false

  override protected def destroyImpl(force: Boolean): Boolean =
    ProcessThreadsApi.TerminateProcess(handle, 1.toUInt)

  override protected def close(): Unit = {
    super.close() // ends the exit checker's waits on the handle
    CloseHandle(handle)
  }

  override protected def getExitCodeImpl: Option[Int] = {
    val exitCode: Ptr[DWord] = stackalloc[DWord]()
    val exited =
      SynchApi.WaitForSingleObject(
        handle,
        0.toUInt
      ) == SynchApiExt.WAIT_OBJECT_0
    if (exited && ProcessThreadsApi.GetExitCodeProcess(handle, exitCode))
      Some((!exitCode).toInt)
    else None
  }

}

object WindowsProcessHandle {

  object ProcessExitCheckerFactory extends ProcessExitChecker.Factory {

    override def createSingle(processId: ObjectHandle)(implicit
        pr: ProcessRegistry
    ): ProcessExitChecker =
      new Single(processId.asHandle)

    private class Single(handle: Handle)(implicit pr: ProcessRegistry)
        extends ProcessExitChecker {
      // No wait may be registered once `close` released the handle: its value
      // may then belong to another object.
      private val lock = new ReentrantLock()
      private var closed = false // guarded by `lock`

      override def close(): Unit =
        if (LinktimeInfo.isMultithreadingEnabled) {
          lock.lock()
          try {
            closed = true
            WaitableHandle.release(handle.toLong)
          } finally lock.unlock()
        }

      @inline
      private def checkIfExited(): Boolean =
        pr.completeWith(0)(-1) // pid doesn't matter here

      override def waitAndReapSome(
          timeout: Long,
          unitOpt: Option[TimeUnit]
      ): Boolean = {
        val deadline = unitOpt.map(unit =>
          System.nanoTime() + Math.max(0L, unit.toNanos(timeout))
        )
        if (LinktimeInfo.isMultithreadingEnabled) waitOrPark(deadline)
        else waitUntil(deadline)
      }

      private def waitOrPark(deadline: Option[Long]): Boolean =
        Thread.currentThread() match {
          case vt: VirtualThread if !vt.isPinned => parkUntil(deadline)
          case _                                 => waitUntil(deadline)
        }

      // Released by the poller once the handle may be signaled.
      private val signal = new AtomicReference[CountDownLatch]()

      /** A latch released once the process may have exited. */
      private def armed(): CountDownLatch = {
        lock.lock()
        try {
          val current = signal.get()
          if (current != null) current
          else {
            val latch = new CountDownLatch(1)
            val callback: ReadyCallback = () => {
              signal.compareAndSet(latch, null)
              latch.countDown()
            }
            signal.set(latch)
            var queued = false
            try
              queued = !closed && WaitableHandle.await(handle.toLong, callback)
            finally if (!queued) callback.ready()
            latch
          }
        } finally lock.unlock()
      }

      @tailrec
      private def parkUntil(deadline: Option[Long]): Boolean = {
        val left = deadline.fold(Long.MaxValue)(_ - System.nanoTime())
        checkIfExited() || (left > 0L && {
          val latch = armed()
          if (!checkIfExited()) {
            if (deadline.isEmpty) latch.await()
            else latch.await(left, TimeUnit.NANOSECONDS)
          }
          parkUntil(deadline)
        })
      }

      /* Constants.Infinite (0xFFFFFFFF) must never be passed for finite waits.
       * With multithreading, wait in short slices to notice interrupts.
       */
      private final val MaxWaitMillis =
        if (LinktimeInfo.isMultithreadingEnabled) 100L else 0xfffffffeL

      @tailrec
      private def waitUntil(deadline: Option[Long]): Boolean = {
        val remainingMillis = deadline.fold(Long.MaxValue) { deadline =>
          val remainingNanos = deadline - System.nanoTime()
          // round up, so that a sub-millisecond remainder still waits
          if (remainingNanos <= 0L) 0L
          else (remainingNanos - 1L) / 1000000L + 1L
        }
        val capped = remainingMillis > MaxWaitMillis
        val millis = Math.min(remainingMillis, MaxWaitMillis)
        waitOnce(millis.toUInt) match {
          case Some(res) => res
          case None      =>
            if (Thread.interrupted()) throw new InterruptedException()
            capped && waitUntil(deadline)
        }
      }

      // None on timeout
      private def waitOnce(millis: UInt): Option[Boolean] =
        SynchApi.WaitForSingleObject(handle, millis) match {
          case SynchApiExt.WAIT_TIMEOUT => None
          case SynchApiExt.WAIT_FAILED  =>
            if (!checkIfExited())
              throw WindowsException("Failed to wait on process handle")
            Some(true) // someone may have closed the handle
          case _ => Some(checkIfExited())
        }
    }

  }

}
