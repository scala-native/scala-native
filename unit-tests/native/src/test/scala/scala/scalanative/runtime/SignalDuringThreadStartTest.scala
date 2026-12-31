package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled
import scala.scalanative.libc.signal
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.{signal => psignal, unistd}
import scala.scalanative.unsafe._

object SignalDuringThreadStartTest {
  @BeforeClass def checkRuntime(): Unit = {
    assumeMultithreadingIsEnabled()
    assumeFalse("No POSIX signals", isWindows)
  }

  @volatile private var handled = false
}

class SignalDuringThreadStartTest {
  import SignalDuringThreadStartTest._

  // Issue #5956
  @Test def startsThreadsWhileSignalsArrive(): Unit = if (!isWindows) {
    // Ignored by default, so a late signal does no harm
    val sig = psignal.SIGURG
    val previous = signal.signal(sig, (_: CInt) => handled = true)
    @volatile var done = false
    val sender = new Thread(() =>
      while (!done) {
        var i = 0
        while (i < 1000) {
          psignal.kill(unistd.getpid(), sig)
          i += 1
        }
        // Constant signals would keep interrupted sleeps from ending
        Thread.sleep(1)
      }
    )
    sender.start()
    try {
      val ran = new AtomicInteger
      val deadline = System.nanoTime() + 2000000000L
      var started = 0
      while (started < 5000 && System.nanoTime() < deadline) {
        val thread = new Thread(() => { ran.incrementAndGet(); () })
        thread.start()
        thread.join()
        started += 1
      }
      assertEquals(started, ran.get())
      assertTrue("no signal was handled", handled)
    } finally {
      done = true
      sender.join()
      signal.signal(sig, previous)
    }
  }

  @Test def threadInheritsSignalMask(): Unit = if (!isWindows) {
    // sigset_t of posixlib is smaller than the one of glibc
    def isBlocked(sig: CInt): Boolean = {
      val mask = stackalloc[Long](16).asInstanceOf[Ptr[psignal.sigset_t]]
      assertEquals(0, psignal.pthread_sigmask(psignal.SIG_BLOCK, null, mask))
      psignal.sigismember(mask, sig) == 1
    }
    val added = stackalloc[Long](16).asInstanceOf[Ptr[psignal.sigset_t]]
    val previous = stackalloc[Long](16).asInstanceOf[Ptr[psignal.sigset_t]]
    psignal.sigemptyset(added)
    psignal.sigaddset(added, psignal.SIGURG)
    assertEquals(
      0,
      psignal.pthread_sigmask(psignal.SIG_BLOCK, added, previous)
    )
    var urgBlocked, usr1Blocked = false
    try {
      val usr1BlockedHere = isBlocked(psignal.SIGUSR1)
      val thread = new Thread(() => {
        urgBlocked = isBlocked(psignal.SIGURG)
        usr1Blocked = isBlocked(psignal.SIGUSR1)
      })
      thread.start()
      thread.join()
      assertTrue("SIGURG in the creator", isBlocked(psignal.SIGURG))
      assertTrue("SIGURG in the thread", urgBlocked)
      assertEquals("SIGUSR1", usr1BlockedHere, usr1Blocked)
    } finally psignal.pthread_sigmask(psignal.SIG_SETMASK, previous, null)
  }
}
