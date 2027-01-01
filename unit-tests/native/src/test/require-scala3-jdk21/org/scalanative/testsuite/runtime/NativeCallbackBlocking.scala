package org.scalanative.testsuite.runtime

import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, TimeUnit}

import scala.scalanative.runtime.NativeThread
import scala.scalanative.unsafe.CFuncPtr0

/** Blocking native callback; outside runtime packages so it is guarded. */
object NativeCallbackBlocking {
  object Mode {
    final val TimedPark = 0
    final val Park = 1
    final val MonitorWait = 2
    final val MonitorWaitKeepsPermit = 3
    final val MonitorEnter = 4
  }

  @volatile private var mode = Mode.TimedPark
  @volatile var carrierChanged = false
  @volatile var permitKept = true
  private val monitor = new Object
  private var releaseMonitor = new CountDownLatch(0)

  def reset(selected: Int): Unit = {
    mode = selected
    carrierChanged = false
    permitKept = true
    if (selected == Mode.MonitorEnter) lockMonitor()
  }

  /** Another thread holds the monitor until `wake`. */
  private def lockMonitor(): Unit = {
    val locked, release = new CountDownLatch(1)
    releaseMonitor = release
    val owner = new Thread(() =>
      monitor.synchronized {
        locked.countDown()
        release.await()
      }
    )
    owner.setDaemon(true)
    owner.start()
    locked.await()
  }

  /** Of a thread that waits for `wake` inside the callback. */
  def blockedState: Thread.State =
    if (mode == Mode.MonitorEnter) Thread.State.BLOCKED
    else Thread.State.WAITING

  def wake(thread: Thread): Unit = mode match {
    case Mode.Park => LockSupport.unpark(thread)
    case Mode.MonitorWait | Mode.MonitorWaitKeepsPermit =>
      monitor.synchronized(monitor.notifyAll())
    case Mode.MonitorEnter => releaseMonitor.countDown()
    case _                 => ()
  }

  val callback: CFuncPtr0[Int] = () => {
    val carrier = NativeThread.currentNativeThread
    mode match {
      case Mode.TimedPark =>
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20))
      case Mode.Park =>
        LockSupport.park()
      case Mode.MonitorWait =>
        monitor.synchronized(monitor.wait())
      case Mode.MonitorWaitKeepsPermit =>
        // Object.wait must not consume a pending LockSupport permit.
        LockSupport.unpark(Thread.currentThread())
        monitor.synchronized(monitor.wait())
        val start = System.nanoTime()
        LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(5))
        permitKept = System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1)
      case Mode.MonitorEnter =>
        monitor.synchronized(())
    }
    carrierChanged = NativeThread.currentNativeThread ne carrier
    1
  }
}
