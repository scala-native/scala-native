package java.net

import java.io.{FileDescriptor, IOException, InputStream, OutputStream}
import java.lang.impl.Interruptible
import java.net.{StandardSocketOptions => SSO}
import java.nio.channels.{
  ClosedChannelException, UnresolvedAddressException,
  UnsupportedAddressTypeException
}
import java.util.Objects
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.net.{Net, NetFd, NetOptions}
import scala.scalanative.posix.sys.socket
import scala.scalanative.runtime.ByteArray
import scala.scalanative.runtime.io.IOWait

/* The system-default SocketImpl on POSIX: a non-blocking descriptor owned by
 * a NetFd, with blocking operations waiting through the net core (a virtual
 * thread parks on its poller, other threads poll(2)).
 *
 * Concurrency: at most one thread reads, one writes and one accepts at a
 * time (each direction has a single waiter in NetFd); connect excludes
 * readers and writers. close() never takes these locks: it closes the NetFd,
 * which releases every waiter.
 *
 * Interrupts: on a virtual thread a blocking operation registers this impl as
 * the thread's Interruptible, so Thread.interrupt() closes the socket and the
 * operation fails with SocketException, keeping the interrupt status. Other
 * threads are not interruptible here.
 */
private[net] final class NetSocketImpl(server: Boolean)
    extends SocketImpl
    with Interruptible {

  @volatile private var nfd: NetFd = _
  private var ipv6 = false
  @volatile private var timeout = 0
  @volatile private var closed = false
  @volatile private var closedByInterrupt = false
  @volatile private var inputShut = false
  @volatile private var outputShut = false
  private var in: InputStream = _
  private var out: OutputStream = _

  private val readLock = new ReentrantLock()
  private val writeLock = new ReentrantLock()
  private val acceptLock = new ReentrantLock()

  // ---------------------------------------------------------------------------
  // Lifecycle

  protected def create(stream: Boolean): Unit = {
    if (!stream)
      throw new IOException("Datagram sockets are not supported by Socket")
    if (nfd != null) throw new SocketException("Already created")
    val v6 = Net.ipv6Available
    val fdNum = Net.openStreamSocket(v6)
    // Like other runtimes, a listener can rebind a port in TIME_WAIT.
    if (server)
      Net.setIntOption(fdNum, socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    install(fdNum, v6)
  }

  private def install(fdNum: Int, v6: Boolean): Unit = {
    ipv6 = v6
    fd = new FileDescriptor(fdNum)
    nfd = new NetFd(fdNum)
  }

  protected def close(): Unit = {
    closed = true
    val n = nfd
    if (n != null) n.close()
  }

  private[java] def onInterrupt(thread: Thread): Unit = {
    closedByInterrupt = true
    close()
  }

  private[net] def isClosed: Boolean = closed

  private def ensureOpen(): NetFd = {
    val n = nfd
    if (closed || n == null || n.isCancelled) throw closedException()
    n
  }

  private def closedException(): SocketException =
    new SocketException(
      if (closedByInterrupt) "Closed by interrupt" else "Socket closed"
    )

  /* Runs a blocking operation: interruptible on a virtual thread, with the
   * net core's channel exceptions turned into java.net ones.
   */
  @inline private def blocking[T](body: => T): T = {
    val vt = Thread.currentThread().isVirtual()
    if (vt) {
      try beginInterruptible()
      catch { case e: IOException => throw translate(e) }
    }
    try body
    catch { case e: Exception => throw translate(e) }
    finally if (vt) endInterruptible()
  }

  @inline private def nonBlocking[T](body: => T): T =
    try body
    catch { case e: Exception => throw translate(e) }

  private def translate(e: Exception): Exception = e match {
    case _: ClosedChannelException     => closedException()
    case _: UnresolvedAddressException =>
      new SocketException("Unresolved address")
    case _: UnsupportedAddressTypeException =>
      new SocketException("Protocol family unavailable")
    case _ => e
  }

  @inline private def locked[T](lock: ReentrantLock)(body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  // ---------------------------------------------------------------------------
  // Addresses

  /* An address of the socket's family: IPv4 addresses on an IPv6 socket
   * become mapped ones in Net.encode; IPv6 ones on an IPv4 socket fail.
   */
  private def checkFamily(addr: InetAddress): Unit =
    if (!ipv6 && addr.isInstanceOf[Inet6Address])
      throw new SocketException("Protocol family unavailable")

  protected def bind(host: InetAddress, port: Int): Unit = nonBlocking {
    val n = ensureOpen()
    val isa =
      if (host == null || host.isAnyLocalAddress()) Net.anyAddress(ipv6, port)
      else {
        checkFamily(host)
        new InetSocketAddress(host, port)
      }
    Net.bind(n, ipv6, isa)
    localport = Net.localAddress(n).getPort
  }

  protected def listen(backlog: Int): Unit = nonBlocking {
    Net.listen(ensureOpen(), if (backlog < 1) 50 else backlog)
  }

  private[net] def localAddress(): InetAddress = nonBlocking {
    Net.localAddress(ensureOpen()).getAddress
  }

  // ---------------------------------------------------------------------------
  // Connect

  protected def connect(host: String, port: Int): Unit =
    connect(new InetSocketAddress(InetAddress.getByName(host), port), 0)

  protected def connect(address: InetAddress, port: Int): Unit =
    connect(new InetSocketAddress(address, port), 0)

  protected def connect(address: SocketAddress, timeout: Int): Unit = {
    val isa = address match {
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    if (isa.isUnresolved) throw new UnknownHostException(isa.getHostName)
    val target = Net.connectTarget(isa)
    blocking {
      val n = ensureOpen()
      checkFamily(target.getAddress)
      locked(readLock) {
        locked(writeLock) {
          val deadline = Net.deadline(timeout)
          if (!Net.startConnect(n, ipv6, target))
            Net.finishConnect(n, blocking = true, deadline)
          this.address = target.getAddress
          this.port = target.getPort
          this.localport = Net.localAddress(n).getPort
          useBlockingModeIfPlatform(n)
        }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Accept

  protected def accept(s: SocketImpl): Unit = {
    val target = s match {
      case t: NetSocketImpl => t
      case _                =>
        throw new IOException(
          "A system-default ServerSocket can only accept into a Socket " +
            "that uses the system-default SocketImpl"
        )
    }
    blocking {
      val n = ensureOpen()
      locked(acceptLock) {
        val a = Net.accept(n, blocking = true, Net.deadline(timeout))
        target.installAccepted(a, ipv6)
      }
    }
  }

  private def installAccepted(a: Net.Accepted, v6: Boolean): Unit = {
    install(a.fd, v6)
    useBlockingModeIfPlatform(nfd)
    address = a.remote.getAddress
    port = a.remote.getPort
    localport =
      try Net.localAddress(nfd).getPort
      catch { case _: IOException => 0 }
  }

  /* A socket connected or accepted by a platform thread is likely used by
   * one: its fd goes to blocking mode (see NetFd), so a read or write is one
   * blocking call. A timed read polls instead, and the first virtual thread
   * to use the fd switches it back to non-blocking for good. Not on Windows,
   * checked at link time so the POSIX-only mode is never linked there.
   */
  private def useBlockingModeIfPlatform(n: NetFd): Unit =
    if (!isWindows) {
      if (IOWait.currentPoller() == null) n.enterBlockingMode()
    }

  // ---------------------------------------------------------------------------
  // IO

  private[net] def read(b: Array[Byte], off: Int, len: Int): Int = {
    Objects.checkFromIndexSize(off, len, b.length)
    if (len == 0) 0
    else
      blocking {
        val n = ensureOpen()
        locked(readLock) {
          if (inputShut) -1
          else {
            val ptr = b.asInstanceOf[ByteArray].at(off)
            Net.read(n, ptr, len, blocking = true, Net.deadline(timeout))
          }
        }
      }
  }

  private[net] def write(b: Array[Byte], off: Int, len: Int): Unit = {
    Objects.checkFromIndexSize(off, len, b.length)
    if (len > 0)
      blocking {
        val n = ensureOpen()
        locked(writeLock) {
          if (outputShut) throw new SocketException("Socket output is shutdown")
          val ptr = b.asInstanceOf[ByteArray].at(off)
          Net.write(n, ptr, len, blocking = true)
        }
      }
  }

  protected def available(): Int = nonBlocking {
    val n = ensureOpen()
    if (inputShut) 0 else Net.available(n)
  }

  protected def getInputStream(): InputStream = synchronized {
    if (in == null) in = new NetSocketImpl.Input(this)
    in
  }

  protected def getOutputStream(): OutputStream = synchronized {
    if (out == null) out = new NetSocketImpl.Output(this)
    out
  }

  private[net] def closeFromStream(): Unit = close()

  private[net] def availableFromStream(): Int = available()

  override protected def shutdownInput(): Unit = nonBlocking {
    Net.shutdown(ensureOpen(), socket.SHUT_RD)
    inputShut = true
  }

  override protected def shutdownOutput(): Unit = nonBlocking {
    Net.shutdown(ensureOpen(), socket.SHUT_WR)
    outputShut = true
  }

  override protected def supportsUrgentData(): Boolean = true

  protected def sendUrgentData(data: Int): Unit = blocking {
    val n = ensureOpen()
    locked(writeLock)(Net.sendUrgent(n, data.toByte))
  }

  // ---------------------------------------------------------------------------
  // Options: the SocketOptions int IDs used by Socket and ServerSocket

  def setOption(optID: Int, value: Object): Unit = nonBlocking {
    val n = ensureOpen()
    def bool = value match {
      case b: java.lang.Boolean => b
      case _ => throw new SocketException(s"Bad value for option $optID")
    }
    def int = value match {
      case i: Integer => i
      case _ => throw new SocketException(s"Bad value for option $optID")
    }
    optID match {
      case SocketOptions.SO_TIMEOUT =>
        val t = int.intValue()
        if (t < 0) throw new IllegalArgumentException("timeout < 0")
        timeout = t
      case SocketOptions.SO_LINGER =>
        val v = value match {
          case b: java.lang.Boolean if !b.booleanValue() => Integer.valueOf(-1)
          case i: Integer => Integer.valueOf(Math.max(i.intValue(), 0))
          case _ => throw new SocketException("Bad value for SO_LINGER")
        }
        NetOptions.set(n, ipv6, SSO.SO_LINGER, v)
      case SocketOptions.TCP_NODELAY =>
        NetOptions.set(n, ipv6, SSO.TCP_NODELAY, bool)
      case SocketOptions.SO_KEEPALIVE =>
        NetOptions.set(n, ipv6, SSO.SO_KEEPALIVE, bool)
      case SocketOptions.SO_REUSEADDR =>
        NetOptions.set(n, ipv6, SSO.SO_REUSEADDR, bool)
      case SocketOptions.SO_SNDBUF =>
        NetOptions.set(n, ipv6, SSO.SO_SNDBUF, int)
      case SocketOptions.SO_RCVBUF =>
        NetOptions.set(n, ipv6, SSO.SO_RCVBUF, int)
      case SocketOptions.IP_TOS =>
        NetOptions.set(n, ipv6, SSO.IP_TOS, int)
      case SocketOptions.SO_OOBINLINE =>
        val on = if (bool.booleanValue()) 1 else 0
        n.use { fd =>
          if (!Net.setIntOption(fd, socket.SOL_SOCKET, socket.SO_OOBINLINE, on))
            throw Net.socketException(
              "setsockopt(SO_OOBINLINE)",
              scala.scalanative.libc.errno.errno
            )
        }
      case _ => throw new SocketException(s"Unsupported option $optID")
    }
  }

  def getOption(optID: Int): Object = nonBlocking {
    val n = ensureOpen()
    optID match {
      case SocketOptions.SO_TIMEOUT  => Integer.valueOf(timeout)
      case SocketOptions.SO_BINDADDR => Net.localAddress(n).getAddress
      case SocketOptions.SO_LINGER   =>
        val v = NetOptions.get(n, ipv6, SSO.SO_LINGER).asInstanceOf[Integer]
        if (v.intValue() < 0) java.lang.Boolean.FALSE else v
      case SocketOptions.TCP_NODELAY =>
        NetOptions.get(n, ipv6, SSO.TCP_NODELAY).asInstanceOf[Object]
      case SocketOptions.SO_KEEPALIVE =>
        NetOptions.get(n, ipv6, SSO.SO_KEEPALIVE).asInstanceOf[Object]
      case SocketOptions.SO_REUSEADDR =>
        NetOptions.get(n, ipv6, SSO.SO_REUSEADDR).asInstanceOf[Object]
      case SocketOptions.SO_SNDBUF =>
        NetOptions.get(n, ipv6, SSO.SO_SNDBUF).asInstanceOf[Object]
      case SocketOptions.SO_RCVBUF =>
        NetOptions.get(n, ipv6, SSO.SO_RCVBUF).asInstanceOf[Object]
      case SocketOptions.IP_TOS =>
        NetOptions.get(n, ipv6, SSO.IP_TOS).asInstanceOf[Object]
      case SocketOptions.SO_OOBINLINE =>
        val v =
          n.use(fd => Net.intOption(fd, socket.SOL_SOCKET, socket.SO_OOBINLINE))
        java.lang.Boolean.valueOf(v != 0)
      case _ => throw new SocketException(s"Unsupported option $optID")
    }
  }

  // Options: the SocketOption API used by Socket.setOption and friends

  override protected def supportedOptions(): java.util.Set[SocketOption[_]] =
    if (server) NetOptions.listenerOptions else NetOptions.streamOptions

  override protected def setOption[T](name: SocketOption[T], value: T): Unit =
    nonBlocking {
      NetOptions.checkSupported(name, supportedOptions())
      NetOptions.set(ensureOpen(), ipv6, name, value)
    }

  override protected def getOption[T](name: SocketOption[T]): T =
    nonBlocking {
      NetOptions.checkSupported(name, supportedOptions())
      NetOptions.get(ensureOpen(), ipv6, name).asInstanceOf[T]
    }
}

private[net] object NetSocketImpl {

  final class Input(impl: NetSocketImpl) extends InputStream {
    @volatile private var eof = false

    override def read(): Int = {
      val b = new Array[Byte](1)
      if (read(b, 0, 1) == 1) b(0) & 0xff else -1
    }

    override def read(b: Array[Byte], off: Int, len: Int): Int = {
      Objects.checkFromIndexSize(off, len, b.length)
      if (len == 0) 0
      else if (eof) -1
      else {
        val n = impl.read(b, off, len)
        if (n < 0) eof = true
        n
      }
    }

    override def available(): Int = if (eof) 0 else impl.availableFromStream()

    override def close(): Unit = impl.closeFromStream()
  }

  final class Output(impl: NetSocketImpl) extends OutputStream {
    override def write(b: Int): Unit =
      write(Array[Byte](b.toByte), 0, 1)

    override def write(b: Array[Byte], off: Int, len: Int): Unit =
      impl.write(b, off, len)

    override def close(): Unit = impl.closeFromStream()
  }
}
