package scala.scalanative.runtime.io
package unix

import scala.scalanative.posix.poll._
import scala.scalanative.posix.time.timespec
import scala.scalanative.unsafe._

/** Same symbols as posixlib without `@blocking`, for calls that never wait. (An
 *  extern's NIR name is its owner plus its C name, so it needs its own object.)
 */
@extern
private[io] object NonBlocking {
  def poll(fds: Ptr[struct_pollfd], nfds: nfds_t, timeout: CInt): CInt =
    extern
  def epoll_wait(epfd: CInt, evs: CVoidPtr, max: CInt, timeout: CInt): CInt =
    extern
  def kevent(
      kq: CInt,
      changes: CVoidPtr,
      nchanges: CInt,
      events: CVoidPtr,
      nevents: CInt,
      timeout: Ptr[timespec]
  ): CInt = extern
}
