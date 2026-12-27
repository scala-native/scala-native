package scala.scalanative.runtime.io

import scala.scalanative.runtime.IOPoller.Interest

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
  def mode: Int = (bits & ModeMask) >>> ModeShift
  def isLevelTriggered: Boolean = mode == EventQueue.LevelTriggered
  def generation: Int = bits & GenerationMask

  /** The arm with `interest`, `mode` and `generation` (from
   *  [[HandleTable.nextGeneration]]), neither registered nor in the kernel yet.
   */
  def rearmed(interest: Interest, mode: Int, generation: Int): HandleState =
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

/** Token and state per fd, guarded by the queue lock; grows by replacement. */
private[io] final class HandleTable private (
    tokens: Array[Long],
    states: Array[Int],
    generations: Array[Int] // last one handed out per fd
) {
  def this(capacity: Int) =
    this(
      new Array[Long](capacity),
      new Array[Int](capacity),
      new Array[Int](capacity)
    )

  def state(fd: Int): HandleState =
    if (fd >= 0 && fd < states.length) new HandleState(states(fd))
    else HandleState.Unknown

  def token(fd: Int): Long = tokens(fd)

  def set(fd: Int, state: HandleState, token: Long): Unit = {
    tokens(fd) = token
    states(fd) = state.bits
  }

  def update(fd: Int, state: HandleState): Unit = states(fd) = state.bits

  /** A generation `fd` has not used yet; a failed arm does not give it back.
   */
  def nextGeneration(fd: Int): Int = {
    val g = generations(fd) + HandleState.GenerationStep
    generations(fd) = g
    g
  }

  /** This table, or a copy large enough to hold `fd`. */
  def ensureCapacity(fd: Int): HandleTable =
    if (fd < states.length) this
    else {
      val n = NativeIO.grownSize(states.length, fd)
      new HandleTable(
        java.util.Arrays.copyOf(tokens, n),
        java.util.Arrays.copyOf(states, n),
        java.util.Arrays.copyOf(generations, n)
      )
    }
}
