package scala.scalanative.runtime.io
package unix

import java.util.Arrays

import scala.annotation.tailrec

import scala.scalanative.posix.poll.{poll => posixPoll, _}
import scala.scalanative.posix.pollOps._
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** [[EventQueue]] over `poll(2)`.
 *
 *  Armed fds live in `armed` (under the lock). The polling thread polls a
 *  snapshot of it, rebuilt after changes: pollfd 0 is the wakeup object and
 *  pollfd `i + 1` is `snapshotFds(i)`. Events whose arm generation changed
 *  since the snapshot are dropped.
 */
private[io] final class PollQueue extends EventQueue {
  import EventQueue._
  import FdOps._
  import PollQueue._

  def backend: Backend = Backend.Poll

  private val wake = new Wakeup()

  private[io] def internalHandles: List[Int] = wake.handles

  private[scalanative] def readinessHandle: Int = -1

  private val armed = new FdSet // guarded by `lock`
  @volatile private var dirty = true // `armed` changed since the snapshot

  // Owned by the polling thread.
  private var snapshotFds = new Array[Int](16)
  private var snapshotGenerations = new Array[Int](16)
  private var snapshotSize = 0
  private var pollfds: Ptr[struct_pollfd] = _
  private var scanStart = 0 // where `collect` resumes; kept across rebuilds

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    if (next.isArmed) {
      armed.add(fd)
      changed()
    } else if (armed.remove(fd)) changed()
    next.isArmed
  }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    if (dirty) rebuild()
    val total = (snapshotSize + 1).toUSize
    val rc =
      if (timeoutNanos == 0L) NonBlocking.poll(pollfds, total, 0)
      else posixPoll(pollfds, total, timeoutMillis(timeoutNanos))
    if (rc < 0) waitFailed("poll")
    else {
      val woken = pollfds.revents != 0
      if (woken) {
        wake.drain()
        wakeConsumed()
      }

      val ready = if (woken) rc - 1 else rc
      if (ready == 0) 0
      else {
        // Not `locked`: its by-name body allocates a closure and boxes the
        // count on every poll.
        val suspended = acquire()
        try collect(events, ready)
        finally unlock(suspended)
      }
    }
  }

  protected def signalKernel(): Unit = wake.signal()

  protected def releaseKernel(): Unit = wake.close()

  private def changed(): Unit = {
    dirty = true
    signal()
  }

  /** Clears `dirty` only once done, so a failed rebuild is retried. */
  private def rebuild(): Unit = locked {
    val size = armed.size
    pollfds = scratch
      .ensure(size + 1, sizeOf[struct_pollfd].toInt)
      .asInstanceOf[Ptr[struct_pollfd]]

    if (size > snapshotFds.length) {
      val capacity = grownSize(snapshotFds.length, size)
      val fds = new Array[Int](capacity)
      val generations = new Array[Int](capacity)
      snapshotFds = fds
      snapshotGenerations = generations
    }

    setPollfd(pollfds, wake.readFd, Interest.Read)

    val table = handles
    for (i <- 0 until size) {
      val fd = armed(i)
      val state = table.state(fd)
      snapshotFds(i) = fd
      snapshotGenerations(i) = state.generation
      setPollfd(pollfds + (i + 1), fd, state.interest)
    }

    snapshotSize = size
    dirty = false
  }

  /** Reports up to `ready` signalled pollfds, starting where the previous call
   *  stopped so a full `events` buffer cannot starve later slots. Under `lock`.
   */
  private def collect(events: Events, ready: Int): Int = {
    val size = snapshotSize
    @tailrec def loop(scanned: Int, left: Int, written: Int): Int =
      if (left == 0 || scanned == size || written == events.capacity) {
        if (size > 0) scanStart = (scanStart + scanned) % size
        written
      } else {
        val slot = (scanStart + scanned) % size
        val revents = (pollfds + (slot + 1)).revents.toInt
        if (revents == 0) loop(scanned + 1, left, written)
        else {
          val emitted = report(events, written, slot, revents)
          loop(scanned + 1, left - 1, if (emitted) written + 1 else written)
        }
      }
    loop(0, ready, 0)
  }

  /** Emits the event if its arm is still current; disarms one-shot and closed
   *  (`POLLNVAL`) registrations. Under `lock`.
   */
  private def report(
      events: Events,
      at: Int,
      slot: Int,
      revents: Int
  ): Boolean = {
    val fd = snapshotFds(slot)
    val table = handles
    val state = table.state(fd)
    val current = state.isRegistered && state.inKernel &&
      state.generation == snapshotGenerations(slot)

    current && {
      val emitted = emit(events, at, fd, state.generation, pollFlags(revents))
      if (!state.isLevelTriggered || revents.hasAny(POLLNVAL)) {
        table(fd) = state.disarmed
        armed.remove(fd)
        dirty = true
      }
      emitted
    }
  }
}

private object PollQueue {

  /** `poll` without `@blocking`, for zero timeouts: skips the GC state switch
   *  and the carrier thread compensation around the call.
   */
  @extern
  object NonBlocking {
    def poll(fds: Ptr[struct_pollfd], nfds: nfds_t, timeout: CInt): CInt =
      extern
  }
}

/** Set of fds with O(1) add and remove and dense indexing. */
private final class FdSet {
  private var members = new Array[Int](16)
  private var positions = Array.fill(64)(-1) // fd -> index in `members`
  private var count = 0

  def size: Int = count
  def apply(i: Int): Int = members(i)

  def add(fd: Int): Unit = {
    if (fd >= positions.length) {
      val grown = Array.fill(grownSize(positions.length, fd))(-1)
      System.arraycopy(positions, 0, grown, 0, positions.length)
      positions = grown
    }

    if (positions(fd) < 0) {
      if (count == members.length)
        members = Arrays.copyOf(members, count * 2)
      members(count) = fd
      positions(fd) = count
      count += 1
    }
  }

  /** Returns whether `fd` was a member. */
  def remove(fd: Int): Boolean =
    fd < positions.length && positions(fd) >= 0 && {
      val pos = positions(fd)
      val last = members(count - 1)
      members(pos) = last
      positions(last) = pos
      positions(fd) = -1
      count -= 1
      true
    }
}
