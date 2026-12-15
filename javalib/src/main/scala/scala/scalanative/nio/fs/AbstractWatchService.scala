package scala.scalanative.nio.fs

import java.nio.file.StandardWatchEventKinds._
import java.nio.file._
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.{util => ju}

/** Platform-independent part of a WatchService: the queue of signalled keys,
 *  the closed state and the `poll`/`take` loop. Native notifications are
 *  collected by the calling threads in `awaitEvents`; native resources are
 *  freed by `closeNative` once the service is closed and no thread uses them.
 */
private[scalanative] abstract class AbstractWatchService extends WatchService {
  import AbstractWatchService._

  private val signalled = new ju.ArrayDeque[AbstractWatchKey]()
  @volatile private var closed = false
  // One reference held while open, plus one per thread using native state.
  private val nativeRefs = new AtomicInteger(1)

  /** Delivers pending native notifications to keys, blocking up to
   *  `timeoutNanos`; returns early after `wakeup`.
   */
  protected def awaitEvents(timeoutNanos: Long): Unit

  /** Makes one thread blocked in `awaitEvents` return. */
  protected def wakeup(): Unit

  /** Invalidates all keys; called once by `close`. */
  protected def implClose(): Unit

  protected def closeNative(): Unit

  final def isOpen(): Boolean = !closed

  final def checkOpen(): Unit =
    if (closed) throw new ClosedWatchServiceException()

  protected final def registeredKinds(
      events: Array[WatchEvent.Kind[_]],
      modifiers: Array[WatchEvent.Modifier]
  ): Set[WatchEvent.Kind[_]] = {
    if (modifiers.nonEmpty)
      throw new UnsupportedOperationException(
        s"Modifier not supported: ${modifiers.head.name()}"
      )
    val kinds = events.toSet[WatchEvent.Kind[_]].filter {
      case null => throw new NullPointerException()
      case ENTRY_CREATE | ENTRY_DELETE | ENTRY_MODIFY => true
      case OVERFLOW                                   => false
      case other => throw new UnsupportedOperationException(other.name())
    }
    if (kinds.isEmpty)
      throw new IllegalArgumentException("No events to register")
    checkOpen()
    kinds
  }

  private def acquireNative(): Boolean = {
    var n = nativeRefs.get()
    while (n > 0) {
      if (nativeRefs.compareAndSet(n, n + 1)) return true
      n = nativeRefs.get()
    }
    false
  }

  private def releaseNative(): Unit =
    if (nativeRefs.decrementAndGet() == 0) closeNative()

  private def wakeupAll(): Unit =
    if (acquireNative()) {
      try {
        var waiters = nativeRefs.get() - 2
        while (waiters > 0) {
          wakeup()
          waiters -= 1
        }
      } finally releaseNative()
    }

  private[fs] final def collectPending(): Unit =
    if (!closed && acquireNative()) {
      try awaitEvents(0L)
      finally releaseNative()
    }

  private[fs] final def enqueue(key: AbstractWatchKey): Unit = {
    signalled.synchronized(signalled.addLast(key))
    if (nativeRefs.get() > 1) wakeupAll()
  }

  private def pollSignalled(): AbstractWatchKey =
    signalled.synchronized(signalled.poll())

  override def poll(): WatchKey = {
    checkOpen()
    val key = pollSignalled()
    if (key != null) key
    else {
      collectPending()
      pollSignalled()
    }
  }

  override def poll(timeout: Long, unit: TimeUnit): WatchKey =
    await(math.max(0L, unit.toNanos(timeout)))

  override def take(): WatchKey = await(-1L)

  // Waits in slices so that Thread.interrupt is noticed.
  private def await(timeoutNanos: Long): WatchKey = {
    val start = System.nanoTime()
    var first = true
    while (true) {
      checkOpen()
      val key = pollSignalled()
      if (key != null) return key
      val remaining =
        if (timeoutNanos < 0) MaxWaitSliceNanos
        else timeoutNanos - (System.nanoTime() - start)
      if (!first && remaining <= 0L) return null
      if (Thread.interrupted()) throw new InterruptedException()
      first = false
      if (acquireNative()) {
        try awaitEvents(math.min(math.max(remaining, 0L), MaxWaitSliceNanos))
        finally releaseNative()
      }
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
      wakeupAll()
      releaseNative()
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
 *  last one, or modifying an entry with a pending ENTRY_MODIFY and no later
 *  event, only increments a count; on overflow, or past `MaxEvents` pending
 *  events, the list collapses into OVERFLOW.
 */
private[scalanative] abstract class AbstractWatchKey(
    service: AbstractWatchService,
    dir: Path,
    @volatile private[scalanative] var kinds: Set[WatchEvent.Kind[_]]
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

  /** Records an event unless its kind is not registered; OVERFLOW always is. */
  private[scalanative] final def signalEvent[T](
      kind: WatchEvent.Kind[T],
      context: T
  ): Unit = if (kind == OVERFLOW || kinds.contains(kind)) synchronized {
    val size = events.size()
    val last = if (size == 0) null else events.get(size - 1)
    if (last != null && (last.kind() == OVERFLOW ||
        (last.kind() == kind && last.context() == context)))
      last.counter += 1
    else if (kind == ENTRY_MODIFY && pendingModify.containsKey(context))
      pendingModify.get(context).counter += 1
    else if (kind == OVERFLOW || size >= MaxEvents) {
      events.clear()
      pendingModify.clear()
      events.add(new WatchEventImpl[Object](OVERFLOW, null))
    } else {
      val event = new WatchEventImpl[T](kind, context)
      if (kind == ENTRY_MODIFY) pendingModify.put(context, event)
      else pendingModify.remove(context)
      events.add(event)
    }
    signal()
  }

  override def pollEvents(): ju.List[WatchEvent[_]] = {
    service.collectPending()
    synchronized {
      val result = events.asInstanceOf[ju.List[WatchEvent[_]]]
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
