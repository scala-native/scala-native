package scala.scalanative.testinterface

import java.io.{Closeable, IOException}
import java.net._

import scala.annotation.tailrec

/** Accepts a single connection on a port of the loopback interface.
 *
 *  A wildcard address is not used, because macOS can assign it a port which
 *  another program already uses on 127.0.0.1, and that program would get the
 *  connection. Listens on ::1 as well, for test binaries in a sandbox which
 *  refuses to connect to 127.0.0.1, see `TestMain.connectToServer`.
 */
private[testinterface] final class LoopbackServer private (
    servers: List[ServerSocket]
) extends Closeable {
  import LoopbackServer._

  def port: Int = servers.head.getLocalPort

  /** Throws `SocketTimeoutException` when nothing connects in time, and
   *  `SocketException` when closed by a different thread.
   */
  def accept(timeoutMillis: Int): Socket = {
    val deadline = System.nanoTime() + timeoutMillis * 1000000L
    @tailrec def poll(): Socket =
      servers.iterator.map(tryAccept).collectFirst { case Some(s) => s } match {
        case Some(socket)                          => socket
        case None if System.nanoTime() >= deadline =>
          throw new SocketTimeoutException("Accept timed out")
        case None => poll()
      }
    poll()
  }

  override def close(): Unit = servers.foreach(_.close())
}

private[testinterface] object LoopbackServer {
  private final val PollMillis = 25
  private final val MaxBindAttempts = 20

  val IPv4: InetAddress =
    InetAddress.getByAddress(Array[Byte](127, 0, 0, 1))
  val IPv6: InetAddress =
    InetAddress.getByAddress(Array.fill[Byte](15)(0) :+ 1.toByte)

  def open(): LoopbackServer = open(tryBind)

  /** @param tryBind
   *    listens on the given address and port, `None` if it is not possible
   */
  def open(
      tryBind: (InetAddress, Int) => Option[ServerSocket]
  ): LoopbackServer = {
    @tailrec def loop(attempts: Int): LoopbackServer =
      tryBind(IPv4, 0) match {
        case None =>
          // Refused by macOS sandboxes allowing only "localhost" (#5797)
          new LoopbackServer(List(new ServerSocket(0, 1, IPv6)))
        case Some(server) =>
          val other = tryBind(IPv6, server.getLocalPort)
          def hasIPv6 = tryBind(IPv6, 0).map(_.close()).isDefined
          if (other.isDefined || !hasIPv6)
            new LoopbackServer(server :: other.toList)
          else {
            // The port is taken on ::1
            server.close()
            if (attempts <= 1)
              throw new BindException(
                "No port is free on both 127.0.0.1 and ::1"
              )
            loop(attempts - 1)
          }
      }
    loop(MaxBindAttempts)
  }

  def tryBind(address: InetAddress, port: Int): Option[ServerSocket] =
    try Some(new ServerSocket(port, /* backlog = */ 1, address))
    catch { case _: IOException => None }

  private def tryAccept(server: ServerSocket): Option[Socket] =
    try {
      server.setSoTimeout(PollMillis)
      Some(server.accept())
    } catch { case _: SocketTimeoutException => None }
}
