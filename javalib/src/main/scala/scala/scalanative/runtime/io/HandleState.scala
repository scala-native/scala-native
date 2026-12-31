package scala.scalanative.runtime.io

import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.io.EventQueue.Mode

/** State of one handle packed in an `Int`: registered, in the kernel (or poll
 *  set), interest, mode and an arm generation that tells events of an older arm
 *  apart.
 */
private[io] final class HandleState(val bits: Int) extends AnyVal {
  import HandleState._

  def isRegistered: Boolean = (bits & RegisteredBit) != 0
  def inKernel: Boolean = (bits & InKernelBit) != 0
  def interest: Interest = (bits & InterestMask) >>> InterestShift
  def isArmed: Boolean = interest != 0
  def wants(direction: Interest): Boolean = (interest & direction) != 0
  def mode: Mode = (bits & ModeMask) >>> ModeShift
  def isLevelTriggered: Boolean = mode == Mode.LevelTriggered
  def generation: Int = bits & GenerationMask

  /** The arm with `interest`, `mode` and `generation` (from
   *  [[HandleTable.nextGeneration]]), neither registered nor in the kernel yet.
   */
  def rearmed(interest: Interest, mode: Mode, generation: Int): HandleState =
    new HandleState(
      (generation & GenerationMask) |
        (interest << InterestShift) |
        (mode << ModeShift)
    )

  def registered(inKernel: Boolean): HandleState =
    new HandleState(bits | RegisteredBit | (if (inKernel) InKernelBit else 0))

  /** Unregistered, keeping the generation. */
  def unregistered: HandleState = new HandleState(generation)

  /** Still registered, but fired (one-shot) or closed: no longer armed. */
  def disarmed: HandleState =
    new HandleState(bits & ~(InKernelBit | InterestMask))
}

private[io] object HandleState {
  private final val RegisteredBit = 1
  private final val InKernelBit = 2
  private final val InterestShift = 2
  private final val InterestMask = 3 << InterestShift
  private final val ModeShift = 4
  private final val ModeMask = 3 << ModeShift
  private[io] final val GenerationMask = ~0xff
  private[io] final val GenerationStep = 0x100

  val Unknown: HandleState = new HandleState(0)
}

/** Token and state per fd, guarded by the queue lock. */
private[io] final class HandleTable {
  import HandleTable.Slot

  private val slots = new FdTable[Slot]

  /** Makes room for `fd`; the methods below, except [[state]], need it. */
  def add(fd: Int): Unit =
    if (slots(fd) == null) slots(fd) = new Slot

  def state(fd: Int): HandleState = {
    val slot = slots(fd)
    if (slot == null) HandleState.Unknown else new HandleState(slot.state)
  }

  def token(fd: Int): Long = slots(fd).token

  def set(fd: Int, state: HandleState, token: Long): Unit = {
    val slot = slots(fd)
    slot.token = token
    slot.state = state.bits
  }

  def update(fd: Int, state: HandleState): Unit = slots(fd).state = state.bits

  /** A generation `fd` has not used yet; a failed arm does not give it back.
   */
  def nextGeneration(fd: Int): Int = {
    val slot = slots(fd)
    slot.generation += HandleState.GenerationStep
    slot.generation
  }
}

private[io] object HandleTable {
  private final class Slot {
    var token = 0L
    var state = 0 // the bits of a `HandleState`
    var generation = 0 // last one handed out
  }
}
