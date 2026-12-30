package java.nio.channels

import java.io.{IOException, InputStream, OutputStream}
import java.net._
import java.util.{Objects, Set => JSet}

/* The java.net views returned by SocketChannel.socket() and
 * ServerSocketChannel.socket(). Every operation goes to the channel, so
 * channel rules apply: an interrupt closes the channel and the operation
 * throws ClosedByInterruptException, and a channel in non-blocking mode makes
 * blocking operations throw IllegalBlockingModeException. Other channel
 * exceptions become the java.net ones the Socket javadoc names.
 */
private[channels] object SocketAdapters {

  /* IO through the channel: channel close exceptions pass through as the
   * JVM does (AsynchronousCloseException, ClosedByInterruptException).
   */
  def mappedIO[T](body: => T): T =
    try body
    catch { case e: RuntimeException => throw translate(e) }

  /* State and option calls: a closed channel is a closed socket. */
  def mapped[T](body: => T): T =
    try body
    catch {
      case _: ClosedChannelException =>
        throw new SocketException("Socket is closed")
      case e: RuntimeException => throw translate(e)
    }

  private def translate(e: RuntimeException): Exception = e match {
    case _: NotYetConnectedException =>
      new SocketException("Socket is not connected")
    case _: AlreadyConnectedException =>
      new SocketException("Already connected")
    case _: ConnectionPendingException =>
      new SocketException("Connection pending")
    case _: AlreadyBoundException => new SocketException("Already bound")
    case _: NotYetBoundException  =>
      new SocketException("Socket is not bound yet")
    case _: UnresolvedAddressException =>
      new SocketException("Unresolved address")
    case _: UnsupportedAddressTypeException =>
      new IllegalArgumentException("Unsupported address type")
    case _ => e
  }

  private lazy val wildcard: InetAddress =
    InetAddress.getByAddress("0.0.0.0", new Array[Byte](4))

  def anyLocal(): InetAddress = wildcard

  /** The IPv6 wildcard of a dual-stack socket is shown as the IPv4 one. */
  def display(a: InetAddress): InetAddress =
    if (a.isAnyLocalAddress()) anyLocal() else a
}

private[channels] final class SocketAdapter(ch: SocketChannelImpl)
    extends Socket(null: SocketImpl) {
  import SocketAdapters._

  @volatile private var timeout = 0

  private def ensureOpen(): Unit =
    if (!ch.isOpen()) throw new SocketException("Socket is closed")

  override def getChannel(): SocketChannel = ch

  override def connect(endpoint: SocketAddress): Unit = connect(endpoint, 0)

  override def connect(endpoint: SocketAddress, timeout: Int): Unit = {
    if (endpoint == null)
      throw new IllegalArgumentException("connect: The address can't be null")
    if (timeout < 0)
      throw new IllegalArgumentException("connect: timeout can't be negative")
    val isa = endpoint match {
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    ensureOpen()
    if (!ch.isBlocking()) throw new IllegalBlockingModeException()
    if (ch.isConnected()) throw new SocketException("Already connected")
    if (isa.isUnresolved) {
      ch.close()
      throw new UnknownHostException(isa.getHostName)
    }
    mappedIO(ch.timedConnect(isa, timeout))
  }

  override def bind(bindpoint: SocketAddress): Unit = {
    ensureOpen()
    bindpoint match {
      case null | _: InetSocketAddress => ()
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    mapped(ch.bind(bindpoint))
  }

  // Addresses, kept after close as for other sockets.

  override def getInetAddress(): InetAddress = {
    val r = ch.remote
    if (r == null || !ch.wasConnected) null else r.getAddress
  }

  override def getPort(): Int = {
    val r = ch.remote
    if (r == null || !ch.wasConnected) 0 else r.getPort
  }

  override def getLocalPort(): Int = {
    val l = ch.local
    if (l == null) -1 else l.getPort
  }

  override def getLocalAddress(): InetAddress = {
    val l = ch.local
    if (l == null || !ch.isOpen()) anyLocal() else display(l.getAddress)
  }

  override def getRemoteSocketAddress(): SocketAddress =
    if (ch.wasConnected) ch.remote else null

  override def getLocalSocketAddress(): SocketAddress = {
    val l = ch.local
    if (l == null) null
    else new InetSocketAddress(getLocalAddress(), l.getPort)
  }

  // Streams

  private lazy val in: InputStream = new InputStream {
    override def read(): Int = {
      val b = new Array[Byte](1)
      if (read(b, 0, 1) == 1) b(0) & 0xff else -1
    }
    override def read(b: Array[Byte], off: Int, len: Int): Int = {
      Objects.checkFromIndexSize(off, len, b.length)
      if (len == 0) 0
      else mappedIO(ch.timedRead(b, off, len, timeout))
    }
    override def available(): Int = mapped(ch.available())
    override def close(): Unit = SocketAdapter.this.close()
  }

  private lazy val out: OutputStream = new OutputStream {
    override def write(b: Int): Unit = write(Array[Byte](b.toByte), 0, 1)
    override def write(b: Array[Byte], off: Int, len: Int): Unit = {
      Objects.checkFromIndexSize(off, len, b.length)
      if (len > 0) mappedIO(ch.blockingWrite(b, off, len))
    }
    override def close(): Unit = SocketAdapter.this.close()
  }

  override def getInputStream(): InputStream = {
    ensureOpen()
    if (!ch.isConnected()) throw new SocketException("Socket is not connected")
    if (ch.isInputShut) throw new SocketException("Socket input is shutdown")
    in
  }

  override def getOutputStream(): OutputStream = {
    ensureOpen()
    if (!ch.isConnected()) throw new SocketException("Socket is not connected")
    if (ch.isOutputShut) throw new SocketException("Socket output is shutdown")
    out
  }

  // Options

  private def set[T](name: SocketOption[T], value: T): Unit =
    mapped(ch.setOption(name, value))

  private def get[T](name: SocketOption[T]): T = mapped(ch.getOption(name))

  override def setTcpNoDelay(on: Boolean): Unit =
    set(StandardSocketOptions.TCP_NODELAY, java.lang.Boolean.valueOf(on))

  override def getTcpNoDelay(): Boolean =
    get(StandardSocketOptions.TCP_NODELAY).booleanValue()

  override def setSoLinger(on: Boolean, linger: Int): Unit = {
    if (on && linger < 0)
      throw new IllegalArgumentException("invalid value for SO_LINGER")
    set(
      StandardSocketOptions.SO_LINGER,
      Integer.valueOf(if (on) Math.min(linger, 65535) else -1)
    )
  }

  override def getSoLinger(): Int =
    get(StandardSocketOptions.SO_LINGER).intValue()

  override def sendUrgentData(data: Int): Unit = {
    ensureOpen()
    mappedIO(ch.sendUrgent(data))
  }

  override def setOOBInline(on: Boolean): Unit =
    mapped(ch.setOOBInline(on))

  override def getOOBInline(): Boolean = mapped(ch.getOOBInline())

  override def setSoTimeout(timeout: Int): Unit = {
    ensureOpen()
    if (timeout < 0)
      throw new IllegalArgumentException("timeout can't be negative")
    this.timeout = timeout
  }

  override def getSoTimeout(): Int = {
    ensureOpen()
    timeout
  }

  override def setSendBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("negative send size")
    set(StandardSocketOptions.SO_SNDBUF, Integer.valueOf(size))
  }

  override def getSendBufferSize(): Int =
    get(StandardSocketOptions.SO_SNDBUF).intValue()

  override def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("invalid receive size")
    set(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(size))
  }

  override def getReceiveBufferSize(): Int =
    get(StandardSocketOptions.SO_RCVBUF).intValue()

  override def setKeepAlive(on: Boolean): Unit =
    set(StandardSocketOptions.SO_KEEPALIVE, java.lang.Boolean.valueOf(on))

  override def getKeepAlive(): Boolean =
    get(StandardSocketOptions.SO_KEEPALIVE).booleanValue()

  override def setTrafficClass(tc: Int): Unit = {
    if (tc < 0 || tc > 255)
      throw new IllegalArgumentException("tc is not in range 0 -- 255")
    set(StandardSocketOptions.IP_TOS, Integer.valueOf(tc))
  }

  override def getTrafficClass(): Int =
    get(StandardSocketOptions.IP_TOS).intValue()

  override def setReuseAddress(on: Boolean): Unit =
    set(StandardSocketOptions.SO_REUSEADDR, java.lang.Boolean.valueOf(on))

  override def getReuseAddress(): Boolean =
    get(StandardSocketOptions.SO_REUSEADDR).booleanValue()

  override def setOption[T](name: SocketOption[T], value: T): Socket = {
    Objects.requireNonNull(name)
    set(name, value)
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    Objects.requireNonNull(name)
    get(name)
  }

  override def supportedOptions(): JSet[SocketOption[_]] =
    ch.supportedOptions()

  override def setPerformancePreferences(
      connectionTime: Int,
      latency: Int,
      bandwidth: Int
  ): Unit = ()

  // Shutdown and close

  override def shutdownInput(): Unit = {
    ensureOpen()
    if (!ch.isConnected()) throw new SocketException("Socket is not connected")
    if (ch.isInputShut)
      throw new SocketException("Socket input is already shutdown")
    mapped(ch.shutdownInput())
  }

  override def shutdownOutput(): Unit = {
    ensureOpen()
    if (!ch.isConnected()) throw new SocketException("Socket is not connected")
    if (ch.isOutputShut)
      throw new SocketException("Socket output is already shutdown")
    mapped(ch.shutdownOutput())
  }

  override def close(): Unit = ch.close()

  override def isConnected(): Boolean = ch.isConnected()

  override def isBound(): Boolean = ch.local != null

  override def isClosed(): Boolean = !ch.isOpen()

  override def isInputShutdown(): Boolean = ch.isInputShut

  override def isOutputShutdown(): Boolean = ch.isOutputShut

  override def toString(): String =
    if (ch.isConnected())
      s"Socket[addr=${getInetAddress()},port=${getPort()}," +
        s"localport=${getLocalPort()}]"
    else "Socket[unconnected]"
}

private[channels] final class ServerSocketAdapter(ch: ServerSocketChannelImpl)
    extends ServerSocket(null: SocketImpl, ()) {
  import SocketAdapters._

  @volatile private var timeout = 0

  private def ensureOpen(): Unit =
    if (!ch.isOpen()) throw new SocketException("Socket is closed")

  override def getChannel(): ServerSocketChannel = ch

  override def bind(endpoint: SocketAddress): Unit = bind(endpoint, 50)

  override def bind(endpoint: SocketAddress, backlog: Int): Unit = {
    ensureOpen()
    endpoint match {
      case null | _: InetSocketAddress => ()
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    mapped(ch.bind(endpoint, if (backlog < 1) 50 else backlog))
  }

  override def accept(): Socket = {
    ensureOpen()
    if (ch.local == null) throw new SocketException("Socket is not bound yet")
    val sc =
      if (ch.isBlocking()) mappedIO(ch.timedAccept(timeout))
      else {
        val c = mappedIO(ch.accept())
        if (c == null) throw new IllegalBlockingModeException()
        c
      }
    sc.socket()
  }

  override private[java] def scalanativeAcceptInto(s: Socket): Unit = {
    ensureOpen()
    if (!ch.isBlocking()) throw new IllegalBlockingModeException()
    throw new IOException(
      "The socket of a ServerSocketChannel cannot accept into another Socket"
    )
  }

  override def getInetAddress(): InetAddress = {
    val l = ch.local
    if (l == null) null else display(l.getAddress)
  }

  override def getLocalPort(): Int = {
    val l = ch.local
    if (l == null) -1 else l.getPort
  }

  override def getLocalSocketAddress(): SocketAddress = {
    val l = ch.local
    if (l == null) null
    else new InetSocketAddress(display(l.getAddress), l.getPort)
  }

  override def isBound(): Boolean = ch.local != null

  override def isClosed(): Boolean = !ch.isOpen()

  override def close(): Unit = ch.close()

  override def toString(): String = {
    val l = ch.local
    if (l == null) "ServerSocket[unbound]"
    else
      s"ServerSocket[addr=${display(l.getAddress)},localport=${l.getPort}]"
  }

  override def setSoTimeout(timeout: Int): Unit = {
    ensureOpen()
    if (timeout < 0)
      throw new IllegalArgumentException("timeout can't be negative")
    this.timeout = timeout
  }

  override def getSoTimeout(): Int = {
    ensureOpen()
    timeout
  }

  override def setReuseAddress(on: Boolean): Unit =
    mapped(
      ch.setOption(
        StandardSocketOptions.SO_REUSEADDR,
        java.lang.Boolean.valueOf(on)
      )
    )

  override def getReuseAddress(): Boolean =
    mapped(ch.getOption(StandardSocketOptions.SO_REUSEADDR)).booleanValue()

  override def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("negative receive size")
    mapped(
      ch.setOption(StandardSocketOptions.SO_RCVBUF, Integer.valueOf(size))
    )
  }

  override def getReceiveBufferSize(): Int =
    mapped(ch.getOption(StandardSocketOptions.SO_RCVBUF)).intValue()

  override def setOption[T](name: SocketOption[T], value: T): ServerSocket = {
    Objects.requireNonNull(name)
    mapped(ch.setOption(name, value))
    this
  }

  override def getOption[T](name: SocketOption[T]): T = {
    Objects.requireNonNull(name)
    mapped(ch.getOption(name))
  }

  override def supportedOptions(): JSet[SocketOption[_]] =
    ch.supportedOptions()

  override def setPerformancePreferences(
      connectionTime: Int,
      latency: Int,
      bandwidth: Int
  ): Unit = ()
}
