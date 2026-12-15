package scala.scalanative.nio.fs

import java.nio.file.StandardWatchEventKinds._
import java.nio.file._
import java.util.concurrent.TimeUnit
import java.{util => ju}

/** Platform-independent part of a WatchService: the queue of signalled keys,
 *  the closed state and the blocking `poll`/`take` loop. Subclasses deliver
 *  events to their keys from `awaitEvents`.
 */
private[scalanative] abstract class AbstractWatchService extends WatchService {
  import AbstractWatchService._

  private val signalled = new ju.ArrayDeque[AbstractWatchKey]()
  @volatile private var closed = false

  /** Collects pending native notifications, blocking up to `timeoutNanos`.
   *  Returns early when the service gets closed or `wakeup` is called.
   */
  protected def awaitEvents(timeoutNanos: Long): Unit

  /** Wakes threads blocked in `awaitEvents`. Must not take any locks. */
  protected def wakeup(): Unit

  protected def implClose(): Unit

  final def isOpen(): Boolean = !closed

  final def checkOpen(): Unit =
    if (closed) throw new ClosedWatchServiceException()

  private[fs] final def collectPending(): Unit =
    if (!closed) awaitEvents(0L)

  private[fs] final def enqueue(key: AbstractWatchKey): Unit = {
    signalled.synchronized(signalled.addLast(key))
    wakeup()
  }

  private def dequeue(): WatchKey = signalled.synchronized(signalled.poll())

  override def poll(): WatchKey = await(0L)

  override def poll(timeout: Long, unit: TimeUnit): WatchKey =
    await(math.max(0L, unit.toNanos(timeout)))

  override def take(): WatchKey = await(-1L)

  private def await(timeoutNanos: Long): WatchKey = {
    val start = System.nanoTime()
    var first = true
    while (true) {
      checkOpen()
      val key = dequeue()
      if (key != null) return key
      val remaining =
        if (timeoutNanos < 0) MaxWaitSliceNanos
        else timeoutNanos - (System.nanoTime() - start)
      if (!first && remaining <= 0L) return null
      if (Thread.interrupted()) throw new InterruptedException()
      first = false
      awaitEvents(math.min(math.max(remaining, 0L), MaxWaitSliceNanos))
    }
    null
  }

  override def close(): Unit = {
    val wasOpen = synchronized {
      val open = !closed
      closed = true
      open
    }
    if (wasOpen) {
      implClose()
      signalled.synchronized(signalled.clear())
    }
  }
}

private object AbstractWatchService {
  final val MaxWaitSliceNanos = TimeUnit.MILLISECONDS.toNanos(250)
}

private[scalanative] final class WatchEventImpl[T](
    eventKind: WatchEvent.Kind[T],
    eventContext: T
) extends WatchEvent[T] {
  private[fs] var counter = 1

  override def kind(): WatchEvent.Kind[T] = eventKind
  override def context(): T = eventContext
  override def count(): Int = counter
  override def toString(): String = s"$eventKind: $eventContext (x$counter)"
}

/** Event bookkeeping of a WatchKey, following the JDK: an event repeating the
 *  last one, or modifying an entry with a pending ENTRY_MODIFY, only increments
 *  a count; past `MaxEvents` pending events the list collapses into OVERFLOW.
 */
private[scalanative] abstract class AbstractWatchKey(
    service: AbstractWatchService,
    dir: Path
) extends WatchKey {
  import AbstractWatchKey._

  private var events = new ju.ArrayList[WatchEventImpl[_]]()
  private val pendingModify = new ju.HashMap[Any, WatchEventImpl[_]]()
  private var isSignalled = false
  @volatile private var valid = true

  protected def implCancel(): Unit

  override def watchable(): Watchable = dir

  override def isValid(): Boolean = valid

  private[scalanative] final def invalidate(): Unit = valid = false

  private[scalanative] final def signal(): Unit = synchronized {
    if (!isSignalled) {
      isSignalled = true
      service.enqueue(this)
    }
  }

  private[scalanative] final def signalEvent[T](
      kind: WatchEvent.Kind[T],
      context: T
  ): Unit = synchronized {
    val size = events.size()
    val last = if (size == 0) null else events.get(size - 1)
    if (last != null && (last.kind() == OVERFLOW ||
        (last.kind() == kind && last.context() == context)))
      last.counter += 1
    else if (kind == ENTRY_MODIFY && pendingModify.containsKey(context))
      pendingModify.get(context).counter += 1
    else if (size >= MaxEvents || kind == OVERFLOW) {
      if (kind != OVERFLOW) {
        events.clear()
        pendingModify.clear()
      }
      events.add(new WatchEventImpl[Object](OVERFLOW, null))
    } else {
      val event = new WatchEventImpl[T](kind, context)
      if (kind == ENTRY_MODIFY) pendingModify.put(context, event)
      events.add(event)
    }
    signal()
  }

  override def pollEvents(): ju.List[WatchEvent[_]] = {
    service.collectPending()
    synchronized {
      val result = new ju.ArrayList[WatchEvent[_]](events.size())
      events.forEach(e => result.add(e))
      events = new ju.ArrayList[WatchEventImpl[_]]()
      pendingModify.clear()
      result
    }
  }

  override def reset(): Boolean = synchronized {
    if (valid && isSignalled) {
      if (events.isEmpty()) isSignalled = false
      else service.enqueue(this)
    }
    valid
  }

  override def cancel(): Unit = if (valid) {
    valid = false
    implCancel()
    signal()
  }
}

private object AbstractWatchKey {
  final val MaxEvents = 512
}
