package scala.scalanative.runtime.io
package unix

import scala.scalanative.posix.poll._
import scala.scalanative.posix.time.timespec
import scala.scalanative.unsafe._

/** The C functions behind posixlib's `poll`, `epoll_wait` and `kevent`,
 *  declared without `@blocking`. Used for calls that return at once, to skip
 *  the switch to the unmanaged GC state and the carrier thread compensation
 *  around them.
 */
@extern
private[io] object NonBlocking {
  def poll(fds: Ptr[struct_pollfd], nfds: nfds_t, timeout: CInt): CInt =
    extern
  def epoll_wait(epfd: CInt, evs: CVoidPtr, max: CInt, timeout: CInt): CInt =
    extern

  @name("scalanative_kevent")
  def kevent(
      kq: CInt,
      changes: CVoidPtr,
      nchanges: CInt,
      events: CVoidPtr,
      nevents: CInt,
      timeout: Ptr[timespec]
  ): CInt = extern
}
