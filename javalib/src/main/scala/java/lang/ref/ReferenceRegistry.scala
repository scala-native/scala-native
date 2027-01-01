package java.lang.ref

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

import scala.annotation.tailrec

import scala.scalanative.concurrent.atomic._
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Intrinsics.{
  atomicLoadByte, castIntToRawSize, stackalloc
}
import scala.scalanative.runtime.RawPtr
import scala.scalanative.runtime.javalib.Proxy

/* Lock-free list of the references with a queue. After a collection that
 * cleared referents, the GC callback enqueues the cleared references. A scan
 * also drops the references the program cleared or enqueued; enough of them
 * trigger one from `add`.
 */
private[java] object ReferenceRegistry {
  // The type of the referents does not matter
  @volatile private var refsHead: Reference[AnyRef] = _

  // Heuristics only: listed references, and those cleared by the program
  // since the last scan
  private val listed = new AtomicInteger(0)
  private val retired = new AtomicInteger(0)
  private final val MinRetiredToScan = 64

  // Scans requested and not yet run, a single thread scans at a time
  private val scanRequests = new AtomicInteger(0)

  // Last reference kept by the scan, written by the single scanning thread
  private var scanLast: Reference[AnyRef] = _

  // A reference that failed to be enqueued, for lack of memory, stays listed
  private def handleCleared(ref: Reference[_]): Boolean =
    try ref.handleCleared()
    catch { case _: Throwable => false }

  // Returns the first reference kept, without allocating
  @tailrec private def enqueueCollectedReferences(
      head: Reference[AnyRef],
      current: Reference[AnyRef],
      prev: Reference[AnyRef]
  ): Reference[AnyRef] =
    if (current == null) {
      scanLast = if (prev != null) prev else head
      head
    } else {
      val next = current.nextReference
      if (!handleCleared(current))
        enqueueCollectedReferences(head, next, current)
      else {
        current.nextReference = null
        listed.decrementAndGet()
        if (prev == null) enqueueCollectedReferences(next, next, null)
        else {
          prev.nextReference = next
          enqueueCollectedReferences(head, next, prev)
        }
      }
    }

  /* A request made while a scan runs, also by a collection nested in it, is
   * handled by another pass of that scan: a referent cleared after the scan
   * visited its reference is not missed.
   */
  @noinline private def handleCollectedReferences(): Unit =
    if (scanRequests.getAndIncrement() == 0) {
      var requests = 1
      try
        while (requests != 0) {
          retired.set(0)
          scanReferences()
          requests = scanRequests.addAndGet(-requests)
        }
      catch {
        case ex: Throwable =>
          scanRequests.set(0) // Let a later request scan
          throw ex
      }
    }

  private def scanReferences(): Unit = {
    // This method is designed for calls from C and therefore should not include
    // non statically reachable fields or methods.
    // Allocates only before detaching the list, which an OutOfMemoryError
    // must not lose.
    // Detach current refs linked-list to allow for unsynchronized updated
    val detachedHead = refsHead.atomic.exchange(null)
    val newHead = enqueueCollectedReferences(detachedHead, detachedHead, null)
    val newLast = scanLast
    scanLast = null

    // Reattach the refs list to the possibly updated head
    if (newHead ne null) {
      assert(newLast ne null)
      while ({
        val head = refsHead
        newLast.nextReference = head
        !refsHead.atomic.compareAndSet(head, newHead)
      }) {}
    }
  }

  // The GC callback runs inside an allocation, so it must not start a thread.
  // It handles references inline and requests the handler, started by `add`.
  private object HandlerState {
    final val Idle = 0
    final val Requested = 1
    final val Starting = 2
    final val Started = 3
  }
  import HandlerState._
  private val handlerState = new AtomicInteger(Idle)

  private lazy val referenceHandlerThread: Thread = Thread
    .ofPlatform()
    .daemon()
    .group(ThreadGroup.System)
    .name("GC-ReferenceHandler")
    .startInternal(() =>
      while (true) {
        // A failed scan, e.g. out of memory, is retried on the next request
        try scanBelowPadding()
        catch { case _: Throwable => () }
        clearStack()
        LockSupport.park()
      }
    )

  // The scan leaves pointers to live referents on the stack. The GC scans it
  // conservatively: they would stay reachable for as long as the thread is
  // parked.
  @noinline private def clearStack(): Unit =
    keep(stackalloc[scala.Byte](castIntToRawSize(4096))) // zeroed

  // `clearStack` does not clear the top of its own frame, the padding keeps
  // the frames of the scan below it
  @noinline private def scanBelowPadding(): Unit = {
    val padding = stackalloc[scala.Byte](castIntToRawSize(256))
    handleCollectedReferences()
    keep(padding)
  }

  // Keeps the zeroed buffer. The load is atomic, otherwise LTO can pass the
  // byte instead of the pointer and drop the buffer.
  @noinline private def keep(buffer: RawPtr): Unit =
    if (atomicLoadByte(buffer, MemoryOrder.SeqCst) != 0)
      throw new IllegalStateException

  // Scans the references outside of a collection
  private def requestScan(): Unit =
    if (LinktimeInfo.isMultithreadingEnabled) {
      handlerState.compareAndSet(Idle, Requested)
      startRequestedHandler()
      if (handlerState.get() == Started)
        LockSupport.unpark(referenceHandlerThread)
    } else handleCollectedReferences()

  private def startRequestedHandler(): Unit =
    if (handlerState.compareAndSet(Requested, Starting)) {
      referenceHandlerThread
      handlerState.set(Started)
      // Callbacks while Starting handled references inline, rescan
      LockSupport.unpark(referenceHandlerThread)
    }

  if (LinktimeInfo.isWeakReferenceSupported) {
    Proxy.GC_setWeakReferencesCollectedCallback { () =>
      if (LinktimeInfo.isMultithreadingEnabled) {
        if (handlerState.get() == Started)
          LockSupport.unpark(referenceHandlerThread)
        else {
          handlerState.compareAndSet(Idle, Requested)
          // A virtual thread cannot unmount inside the allocation
          val previous = Proxy.setKeepsCarrier(true)
          try handleCollectedReferences()
          finally Proxy.setKeepsCarrier(previous)
        }
      } else handleCollectedReferences()
    }
  }

  private[ref] def add(reference: Reference[_]): Unit =
    if (LinktimeInfo.isWeakReferenceSupported) {
      val ref = reference.asInstanceOf[Reference[AnyRef]]
      assert(ref.nextReference == null)
      while ({
        val head = refsHead
        ref.nextReference = head
        !refsHead.atomic.weakCompareAndSet(head, ref)
      }) {}
      val count = listed.incrementAndGet()
      val cleared = retired.get()
      if (cleared >= MinRetiredToScan && cleared >= count / 2) requestScan()
      // After publishing, so a collection while starting the handler sees ref
      else if (LinktimeInfo.isMultithreadingEnabled) startRequestedHandler()
    }

  // A listed reference was cleared or enqueued by the program
  private[ref] def retire(): Unit =
    if (LinktimeInfo.isWeakReferenceSupported) retired.incrementAndGet()

}
