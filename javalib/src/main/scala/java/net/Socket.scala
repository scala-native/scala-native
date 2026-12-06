package java.net

import java.io.{Closeable, IOException, InputStream, OutputStream}
import java.nio.channels.SocketChannel
import java.util.concurrent.locks.ReentrantLock
import java.util.{Collections, Objects, Set => JSet}

import scala.scalanative.meta.LinktimeInfo.isWindows

/* A client socket over a SocketImpl: the system default (NetSocketImpl on
 * POSIX, the legacy plain impl on Windows), one from the factory, or a user's
 * through the protected constructor. This class keeps the java.net state
 * (created, bound, connected, closed, shut down) and checks arguments; the
 * impl does the IO. Sockets of channels are a subclass in java.nio.channels
 * that overrides every public method.
 *
 * `lock` guards state changes and is never held across a blocking call, so
 * close() never waits for a blocked operation.
 */
class Socket protected[net] (private[net] val impl: SocketImpl)
    extends Closeable {

  private val lock = new ReentrantLock()
  @volatile private var created = false
  @volatile private var bound = false
  @volatile private var connected = false
  @volatile private var closed = false
  @volatile private var inputShut = false
  @volatile private var outputShut = false
  // The peer, kept after close as the javadoc requires.
  @volatile private var remoteAddr: InetAddress = null
  @volatile private var remotePort = 0
  @volatile private var localPort = -1
  private var in: InputStream = null
  private var out: OutputStream = null

  def this() = this(Socket.newImpl())

  def this(proxy: Proxy) = this(Socket.implFor(proxy))

  def this(host: String, port: Int) = {
    this(Socket.newImpl())
    initConnect(InetAddress.getByName(host), port, null, 0)
  }

  def this(address: InetAddress, port: Int) = {
    this(Socket.newImpl())
    initConnect(Objects.requireNonNull(address), port, null, 0)
  }

  def this(host: String, port: Int, localAddr: InetAddress, localPort: Int) = {
    this(Socket.newImpl())
    initConnect(InetAddress.getByName(host), port, localAddr, localPort)
  }

  def this(
      address: InetAddress,
      port: Int,
      localAddr: InetAddress,
      localPort: Int
  ) = {
    this(Socket.newImpl())
    initConnect(Objects.requireNonNull(address), port, localAddr, localPort)
  }

  def this(host: String, port: Int, stream: Boolean) = {
    this(Socket.newImpl(Socket.checkStream(stream)))
    initConnect(InetAddress.getByName(host), port, null, 0)
  }

  def this(host: InetAddress, port: Int, stream: Boolean) = {
    this(Socket.newImpl(Socket.checkStream(stream)))
    initConnect(Objects.requireNonNull(host), port, null, 0)
  }

  private def initConnect(
      address: InetAddress,
      port: Int,
      localAddr: InetAddress,
      localPort: Int
  ): Unit = {
    Socket.checkPort(port)
    Socket.checkPort(localPort)
    try {
      if (localAddr != null || localPort != 0)
        bind(new InetSocketAddress(localAddr, localPort))
      connect(new InetSocketAddress(address, port))
    } catch {
      case e: Throwable =>
        try close()
        catch { case c: IOException => e.addSuppressed(c) }
        throw e
    }
  }

  // ---------------------------------------------------------------------------
  // State

  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  /** Creates the impl on first use; throws once the socket is closed. */
  private def ensureCreated(): SocketImpl = locked {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!created) {
      if (impl == null) throw new SocketException("No SocketImpl")
      impl.implCreate()
      created = true
    }
    impl
  }

  /** Called by ServerSocket once `impl` holds an accepted connection. */
  private[net] def postAccept(): Unit = locked {
    created = true
    bound = true
    connected = true
    remoteAddr = impl.implAddress()
    remotePort = impl.implPort()
    localPort = impl.implLocalPort()
  }

  private[net] def isUnconnectedForAccept: Boolean =
    !created && !closed && impl != null

  // ---------------------------------------------------------------------------
  // Connect and bind

  def connect(endpoint: SocketAddress): Unit = connect(endpoint, 0)

  def connect(endpoint: SocketAddress, timeout: Int): Unit = {
    if (endpoint == null)
      throw new IllegalArgumentException("connect: The address can't be null")
    if (timeout < 0)
      throw new IllegalArgumentException("connect: timeout can't be negative")
    val isa = endpoint match {
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    val i = ensureCreated()
    if (connected) throw new SocketException("Already connected")
    if (isa.isUnresolved) {
      close()
      throw new UnknownHostException(isa.getHostName)
    }
    try i.implConnect(isa, timeout)
    catch {
      case e: IOException =>
        try close()
        catch { case c: IOException => e.addSuppressed(c) }
        throw e
    }
    locked {
      connected = true
      bound = true
      remoteAddr = i.implAddress()
      remotePort = i.implPort()
      localPort = i.implLocalPort()
    }
  }

  def bind(bindpoint: SocketAddress): Unit = {
    val isa = bindpoint match {
      case null                   => new InetSocketAddress(Socket.anyLocal(), 0)
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    val i = ensureCreated()
    if (bound) throw new SocketException("Already bound")
    if (isa.isUnresolved) throw new SocketException("Unresolved address")
    i.implBind(Socket.bindAddress(isa.getAddress), isa.getPort)
    locked {
      bound = true
      localPort = i.implLocalPort()
    }
  }

  // ---------------------------------------------------------------------------
  // Addresses

  def getChannel(): SocketChannel = null

  def getInetAddress(): InetAddress = if (connected) remoteAddr else null

  def getPort(): Int = if (connected) remotePort else 0

  def getLocalPort(): Int = if (bound) localPort else -1

  def getLocalAddress(): InetAddress =
    if (!bound || isClosed()) Socket.anyLocal()
    else
      try
        impl.getOption(SocketOptions.SO_BINDADDR) match {
          case a: InetAddress => Socket.displayAddress(a)
          case _              => Socket.anyLocal()
        }
      catch { case _: IOException => Socket.anyLocal() }

  def getRemoteSocketAddress(): SocketAddress =
    if (connected) new InetSocketAddress(remoteAddr, remotePort) else null

  def getLocalSocketAddress(): SocketAddress =
    if (!bound) null
    else new InetSocketAddress(getLocalAddress(), getLocalPort())

  // ---------------------------------------------------------------------------
  // Streams

  def getInputStream(): InputStream = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!connected) throw new SocketException("Socket is not connected")
    if (inputShut) throw new SocketException("Socket input is shutdown")
    locked {
      if (in == null) in = new Socket.Input(this, impl.implInputStream())
      in
    }
  }

  def getOutputStream(): OutputStream = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!connected) throw new SocketException("Socket is not connected")
    if (outputShut) throw new SocketException("Socket output is shutdown")
    locked {
      if (out == null) out = new Socket.Output(this, impl.implOutputStream())
      out
    }
  }

  // ---------------------------------------------------------------------------
  // Options

  private def setOpt(id: Int, value: Object): Unit =
    ensureCreated().setOption(id, value)

  private def getOpt(id: Int): Object = ensureCreated().getOption(id)

  private def getBool(id: Int): Boolean = getOpt(id) match {
    case b: java.lang.Boolean => b.booleanValue()
    case _                    => false
  }

  private def getInt(id: Int, default: Int): Int = getOpt(id) match {
    case i: Integer => i.intValue()
    case _          => default
  }

  def setTcpNoDelay(on: Boolean): Unit =
    setOpt(SocketOptions.TCP_NODELAY, java.lang.Boolean.valueOf(on))

  def getTcpNoDelay(): Boolean = getBool(SocketOptions.TCP_NODELAY)

  def setSoLinger(on: Boolean, linger: Int): Unit = {
    val value =
      if (!on) java.lang.Boolean.FALSE
      else if (linger < 0)
        throw new IllegalArgumentException("invalid value for SO_LINGER")
      else Integer.valueOf(Math.min(linger, 65535))
    setOpt(SocketOptions.SO_LINGER, value)
  }

  def getSoLinger(): Int = getInt(SocketOptions.SO_LINGER, -1)

  def sendUrgentData(data: Int): Unit = {
    val i = ensureCreated()
    if (!i.implSupportsUrgentData())
      throw new SocketException("Urgent data not supported")
    i.implSendUrgentData(data)
  }

  def setOOBInline(on: Boolean): Unit =
    setOpt(SocketOptions.SO_OOBINLINE, java.lang.Boolean.valueOf(on))

  def getOOBInline(): Boolean = getBool(SocketOptions.SO_OOBINLINE)

  def setSoTimeout(timeout: Int): Unit = {
    if (timeout < 0)
      throw new IllegalArgumentException("timeout can't be negative")
    setOpt(SocketOptions.SO_TIMEOUT, Integer.valueOf(timeout))
  }

  def getSoTimeout(): Int = getInt(SocketOptions.SO_TIMEOUT, 0)

  def setSendBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("negative send size")
    setOpt(SocketOptions.SO_SNDBUF, Integer.valueOf(size))
  }

  def getSendBufferSize(): Int = getInt(SocketOptions.SO_SNDBUF, 0)

  def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("invalid receive size")
    setOpt(SocketOptions.SO_RCVBUF, Integer.valueOf(size))
  }

  def getReceiveBufferSize(): Int = getInt(SocketOptions.SO_RCVBUF, 0)

  def setKeepAlive(on: Boolean): Unit =
    setOpt(SocketOptions.SO_KEEPALIVE, java.lang.Boolean.valueOf(on))

  def getKeepAlive(): Boolean = getBool(SocketOptions.SO_KEEPALIVE)

  def setTrafficClass(tc: Int): Unit = {
    if (tc < 0 || tc > 255)
      throw new IllegalArgumentException("tc is not in range 0 -- 255")
    setOpt(SocketOptions.IP_TOS, Integer.valueOf(tc))
  }

  def getTrafficClass(): Int = getInt(SocketOptions.IP_TOS, 0)

  def setReuseAddress(on: Boolean): Unit =
    setOpt(SocketOptions.SO_REUSEADDR, java.lang.Boolean.valueOf(on))

  def getReuseAddress(): Boolean = getBool(SocketOptions.SO_REUSEADDR)

  def setOption[T](name: SocketOption[T], value: T): Socket = {
    Objects.requireNonNull(name)
    ensureCreated().implSetOption(name, value)
    this
  }

  def getOption[T](name: SocketOption[T]): T = {
    Objects.requireNonNull(name)
    ensureCreated().implGetOption(name)
  }

  def supportedOptions(): JSet[SocketOption[_]] =
    if (impl == null) Collections.emptySet()
    else impl.implSupportedOptions()

  def setPerformancePreferences(
      connectionTime: Int,
      latency: Int,
      bandwidth: Int
  ): Unit = ()

  // ---------------------------------------------------------------------------
  // Shutdown and close

  def shutdownInput(): Unit = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!connected) throw new SocketException("Socket is not connected")
    if (inputShut) throw new SocketException("Socket input is already shutdown")
    impl.implShutdownInput()
    inputShut = true
  }

  def shutdownOutput(): Unit = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!connected) throw new SocketException("Socket is not connected")
    if (outputShut)
      throw new SocketException("Socket output is already shutdown")
    impl.implShutdownOutput()
    outputShut = true
  }

  def close(): Unit = {
    val wasCreated = locked {
      if (closed) false
      else {
        closed = true
        created
      }
    }
    if (wasCreated) impl.implClose()
  }

  // ---------------------------------------------------------------------------
  // Queries

  def isConnected(): Boolean = connected

  def isBound(): Boolean = bound

  /* An interrupt of a virtual thread closes a system-default impl without
   * going through close().
   */
  def isClosed(): Boolean = closed || (!isWindows && (impl match {
    case n: NetSocketImpl => n.isClosed
    case _                => false
  }))

  def isInputShutdown(): Boolean = inputShut

  def isOutputShutdown(): Boolean = outputShut

  override def toString(): String =
    if (connected)
      s"Socket[addr=$remoteAddr,port=$remotePort,localport=$localPort]"
    else "Socket[unconnected]"
}

object Socket {
  @volatile private var factory: SocketImplFactory = null

  def setSocketImplFactory(fac: SocketImplFactory): Unit = synchronized {
    if (factory != null) throw new SocketException("factory already defined")
    factory = fac
  }

  /** The system-default client impl. */
  private[net] def defaultImpl(): SocketImpl =
    if (isWindows) AbstractPlainSocketImpl()
    else new NetSocketImpl(server = false)

  private def newImpl(): SocketImpl = {
    val f = factory
    if (f != null) f.createSocketImpl() else defaultImpl()
  }

  private def newImpl(unit: Unit): SocketImpl = newImpl()

  private[net] def newImplForAccept(): SocketImpl = newImpl()

  private def checkStream(stream: Boolean): Unit =
    if (!stream)
      throw new IllegalArgumentException(
        "Socket does not support datagrams; use DatagramSocket"
      )

  private def implFor(proxy: Proxy): SocketImpl = {
    if (proxy == null) throw new IllegalArgumentException("Invalid Proxy")
    if (proxy.`type`() != Proxy.Type.DIRECT)
      throw new UnsupportedOperationException(
        s"${proxy.`type`()} proxies are not supported by Socket in " +
          "Scala Native; only Proxy.NO_PROXY (DIRECT)"
      )
    defaultImpl()
  }

  private[java] def checkPort(port: Int): Int =
    if (port < 0 || port > 65535)
      throw new IllegalArgumentException(s"Port out of range: $port")
    else port

  private lazy val wildcard: InetAddress =
    InetAddress.getByAddress("0.0.0.0", new Array[Byte](4))

  /** The wildcard address as java.net reports it: the IPv4 one. */
  private[net] def anyLocal(): InetAddress = wildcard

  /** The IPv6 wildcard of a dual-stack socket is shown as the IPv4 one. */
  private[net] def displayAddress(a: InetAddress): InetAddress =
    if (a.isAnyLocalAddress()) anyLocal() else a

  /* The legacy Windows impl binds the wildcard of the IP stack in use, not
   * the IPv4 one.
   */
  private[net] def bindAddress(a: InetAddress): InetAddress =
    if (isWindows) {
      if (a == null || a.isAnyLocalAddress())
        SocketHelpers.getWildcardAddressForBind()
      else a
    } else a

  /* The streams returned by getInputStream/getOutputStream: closing one
   * closes the socket.
   */
  private final class Input(socket: Socket, in: InputStream)
      extends InputStream {
    override def read(): Int = in.read()
    override def read(b: Array[Byte], off: Int, len: Int): Int =
      in.read(b, off, len)
    override def skip(n: Long): Long = in.skip(n)
    override def available(): Int =
      if (socket.isClosed()) throw new SocketException("Socket is closed")
      else in.available()
    override def close(): Unit = socket.close()
  }

  private final class Output(socket: Socket, out: OutputStream)
      extends OutputStream {
    override def write(b: Int): Unit = out.write(b)
    override def write(b: Array[Byte], off: Int, len: Int): Unit =
      out.write(b, off, len)
    override def flush(): Unit = out.flush()
    override def close(): Unit = socket.close()
  }
}
