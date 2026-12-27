package scala.scalanative.runtime.io.windows

import scala.scalanative.unsafe._

/** IO completion port and AFD poll glue (`nio/win_iocp.c`). Handles are passed
 *  as `Long`; functions returning `CInt` return 0 or a Win32 error code.
 */
@extern
private[scalanative] object WinIocp {
  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_create")
  def createPort(port: Ptr[Long]): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_open")
  def openAfd(port: Long, key: Long, afd: Ptr[Long]): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_socket_base")
  def socketBase(socket: Long, base: Ptr[Long]): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_op_new")
  def newOp(handle: CInt, generation: CInt): CVoidPtr = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_op_free")
  def freeOp(op: CVoidPtr): Unit = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_op_handle")
  def opHandle(op: CVoidPtr): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_op_generation")
  def opGeneration(op: CVoidPtr): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_op_events")
  def opEvents(op: CVoidPtr): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_poll")
  def poll(
      afd: Long,
      op: CVoidPtr,
      base: Long,
      events: CInt,
      event: Long
  ): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_cancel")
  def cancel(afd: Long, op: CVoidPtr): Unit = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_afd_cancel_all")
  def cancelAll(afd: Long): Unit = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_entry_size")
  def entrySize: CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_entry_key")
  def entryKey(entries: CVoidPtr, i: CInt): Long = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_entry_overlapped")
  def entryOverlapped(entries: CVoidPtr, i: CInt): CVoidPtr = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_entry_bytes")
  def entryBytes(entries: CVoidPtr, i: CInt): CInt = extern

  /** Waits up to `timeoutMillis` (-1: no limit). */
  @blocking
  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_wait")
  def await(
      port: Long,
      entries: CVoidPtr,
      max: CInt,
      timeoutMillis: CInt,
      count: Ptr[CInt]
  ): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_post")
  def post(port: Long, key: Long): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_event_create")
  def createEvent(event: Ptr[Long]): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_event_set")
  def setEvent(event: Long): Unit = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_event_reset")
  def resetEvent(event: Long): Unit = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_wait_packet_create")
  def createWaitPacket(packet: Ptr[Long]): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_wait_packet_associate")
  def associateWaitPacket(
      packet: Long,
      port: Long,
      target: Long,
      key: Long,
      context: Long
  ): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_wait_packet_cancel")
  def cancelWaitPacket(packet: Long): CInt = extern

  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_handle_close")
  def closeHandle(handle: Long): Unit = extern
}

/** [[WinIocp.await]] without `@blocking`, for zero timeouts. */
@extern
private[scalanative] object WinIocpNow {
  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  @name("scalanative_win_iocp_wait")
  def await(
      port: Long,
      entries: CVoidPtr,
      max: CInt,
      timeoutMillis: CInt,
      count: Ptr[CInt]
  ): CInt = extern
}
