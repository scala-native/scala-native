package scala.scalanative.runtime.io

import scala.scalanative.libc.stdatomic.atomic_thread_fence
import scala.scalanative.libc.stdatomic.memory_order.{
  memory_order_acquire, memory_order_release
}

/** State of one handle packed in an `Int`, so the polling thread can read it
 *  without the lock: registered, in the kernel (or poll set), interest, mode
 *  and an arm generation that tells events of an older arm apart.
 */
private[io] final class HandleState(val bits: Int) extends AnyVal {
  import HandleState._

  def isRegistered: Boolean = (bits & RegisteredBit) != 0
  def inKernel: Boolean = (bits & InKernelBit) != 0
  def interest: Int = (bits & InterestMask) >>> InterestShift
  def isArmed: Boolean = interest != 0
  def wants(direction: Int): Boolean = (interest & direction) != 0
  def isLevelTriggered: Boolean = (bits & LevelBit) != 0
  def generation: Int = bits & GenerationMask

  /** The next arm with `interest` and `mode`: a new generation, neither
   *  registered nor in the kernel yet.
   */
  def rearmed(interest: Int, mode: Int): HandleState = new HandleState(
    (generation + GenerationStep) |
      (interest << InterestShift) |
      (if (mode == EventQueue.LevelTriggered) LevelBit else 0)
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
  private final val LevelBit = 16
  private final val GenerationMask = ~0xff
  private final val GenerationStep = 0x100

  val Unknown: HandleState = new HandleState(0)
}

/** Token and state per fd. Written under the queue lock, read by `poll` without
 *  it; grows by replacement.
 */
private[io] final class HandleTable private (
    tokens: Array[Long],
    states: Array[Int]
) {
  def this(capacity: Int) =
    this(new Array[Long](capacity), new Array[Int](capacity))

  def state(fd: Int): HandleState =
    if (fd >= 0 && fd < states.length) new HandleState(states(fd))
    else HandleState.Unknown

  def token(fd: Int): Long = tokens(fd)

  /** The token of `fd` for a reader outside the lock that has just read its
   *  state: pairs with the release in [[set]].
   */
  def tokenAfterState(fd: Int): Long = {
    atomic_thread_fence(memory_order_acquire)
    tokens(fd)
  }

  /** Token first: a reader that sees the new state sees its token. */
  def set(fd: Int, state: HandleState, token: Long): Unit = {
    tokens(fd) = token
    atomic_thread_fence(memory_order_release)
    states(fd) = state.bits
  }

  def update(fd: Int, state: HandleState): Unit = states(fd) = state.bits

  /** This table, or a copy large enough to hold `fd`. */
  def ensureCapacity(fd: Int): HandleTable =
    if (fd < states.length) this
    else {
      val n = NativeIO.grownSize(states.length, fd)
      new HandleTable(
        java.util.Arrays.copyOf(tokens, n),
        java.util.Arrays.copyOf(states, n)
      )
    }
}
