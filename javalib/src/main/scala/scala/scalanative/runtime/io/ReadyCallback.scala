package scala.scalanative.runtime.io

/** Readiness notification of [[BuiltinIOPoller.awaitAsync]]. `ready` runs once,
 *  on the poller thread or on a thread calling `wakeup`, `release` or
 *  `awaitAsync`: it must only hand work off (enqueue a task), never block, take
 *  the registrant's locks or throw. It also runs when `wakeup` or `release`
 *  ended the wait; either way the registrant retries its operation and sees the
 *  fd's state.
 */
trait ReadyCallback {
  def ready(): Unit
}
