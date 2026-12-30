package scala.scalanative.testinterface

import java.io.{Closeable, IOException}
import java.net.{InetAddress, ServerSocket, Socket, SocketTimeoutException}

import scala.annotation.tailrec

/** Accepts a single connection on a port of the loopback interface.
 *
 *  A wildcard address is not used, because macOS can assign it a port which
 *  another program already uses on 127.0.0.1, and that program would get the
 *  connection. Listens on ::1 as well, see `TestMain.connectToServer`.
 */
private[testinterface] final class LoopbackServer private (
    primary: ServerSocket,
    secondary: Option[ServerSocket]
) extends Closeable {
  import LoopbackServer._

  def port: Int = primary.getLocalPort

  /** Throws `SocketTimeoutException` when nothing connects in time, and other
   *  `IOException` when closed by a different thread.
   */
  def accept(timeoutMillis: Int): Socket = secondary match {
    case None        => acceptOn(primary, timeoutMillis)
    case Some(other) =>
      val deadline = System.nanoTime() + timeoutMillis * 1000000L
      @tailrec def poll(): Socket =
        tryAccept(primary, PollMillis).orElse(tryAccept(other, 1)) match {
          case Some(socket)                          => socket
          case None if System.nanoTime() >= deadline =>
            throw new SocketTimeoutException("Accept timed out")
          case None => poll()
        }
      poll()
  }

  override def close(): Unit =
    try primary.close()
    finally secondary.foreach(_.close())
}

private[testinterface] object LoopbackServer {
  private final val PollMillis = 50
  private final val MaxBindAttempts = 20

  private[testinterface] val IPv4: InetAddress =
    InetAddress.getByAddress(Array[Byte](127, 0, 0, 1))
  private[testinterface] val IPv6: InetAddress =
    InetAddress.getByAddress(Array.fill[Byte](15)(0) :+ 1.toByte)

  def open(): LoopbackServer = open(tryBind)

  /** @param tryBind
   *    listens on the given address and port, `None` if it is not possible
   */
  private[testinterface] def open(
      tryBind: (InetAddress, Int) => Option[ServerSocket]
  ): LoopbackServer = {
    @tailrec def loop(attempts: Int): LoopbackServer =
      tryBind(IPv4, 0) match {
        case None =>
          // Refused by macOS sandboxes allowing only "localhost" (#5797)
          val server = tryBind(IPv6, 0).getOrElse(new ServerSocket(0, 1))
          new LoopbackServer(server, None)
        case Some(primary) =>
          val secondary = tryBind(IPv6, primary.getLocalPort)
          def hasIPv6 = tryBind(IPv6, 0).map(_.close()).isDefined
          if (secondary.isDefined || attempts <= 1 || !hasIPv6)
            new LoopbackServer(primary, secondary)
          else {
            // The port is taken on ::1
            primary.close()
            loop(attempts - 1)
          }
      }
    loop(MaxBindAttempts)
  }

  private[testinterface] def tryBind(
      address: InetAddress,
      port: Int
  ): Option[ServerSocket] =
    try Some(new ServerSocket(port, /* backlog = */ 1, address))
    catch { case _: IOException => None }

  private def acceptOn(server: ServerSocket, timeoutMillis: Int): Socket = {
    server.setSoTimeout(timeoutMillis)
    server.accept()
  }

  private def tryAccept(server: ServerSocket, timeoutMillis: Int) =
    try Some(acceptOn(server, timeoutMillis))
    catch { case _: SocketTimeoutException => None }
}
