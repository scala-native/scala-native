package scala.scalanative
package runtime

import java.lang.Thread

import scala.scalanative.annotation.alwaysinline

/** Marks possibly-blocking regions when a [[VirtualThread]] runs on a carrier
 *  thread. Applied automatically by the compiler to the extern blocking calls.
 */
private[runtime] object Blocker {

  /** Runs `body` with `begin`/`end` pairing; inlined at every call site. */
  @alwaysinline
  def apply[T](body: => T): T = {
    val attempted = begin()
    try body
    finally end(attempted)
  }

  /** Like [[apply]] when `mayBlock` mirrors JDK `Blocker.begin(boolean)`. */
  @alwaysinline
  def when[T](mayBlock: scala.Boolean)(body: => T): T =
    if (mayBlock) apply(body)
    else body

  def begin(): scala.Boolean =
    Thread.currentThread() match {
      case vt: VirtualThread =>
        val carrier = vt.carrierThread
        if (carrier eq null) false
        else {
          val native = NativeThread.currentNativeThread
          if (native == null) vt.scheduler.beginCarrierCompensatedBlock(carrier)
          else if (native.carrierCompensationSuppressed) false
          else {
            // Keeps the thread on this carrier, see VirtualThread.isPinned
            native.carrierCompensationSuppressed = true
            try vt.scheduler.beginCarrierCompensatedBlock(carrier)
            finally native.carrierCompensationSuppressed = false
          }
        }
      case _ => false
    }

  def begin(blocking: scala.Boolean): scala.Boolean =
    if (blocking) begin()
    else false

  def end(attempted: scala.Boolean): Unit =
    if (attempted)
      Thread.currentThread() match {
        case vt: VirtualThread =>
          val carrier = vt.carrierThread
          if (carrier ne null) {
            val native = NativeThread.currentNativeThread
            if (native == null)
              vt.scheduler.endCarrierCompensatedBlock(carrier, true)
            else {
              val previous = native.carrierCompensationSuppressed
              native.carrierCompensationSuppressed = true
              try vt.scheduler.endCarrierCompensatedBlock(carrier, true)
              finally native.carrierCompensationSuppressed = previous
            }
          }
        case _ => ()
      }
}
