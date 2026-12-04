package java.net

import java.io.{Closeable, IOException}
import java.nio.channels.ServerSocketChannel
import java.util.concurrent.locks.ReentrantLock
import java.util.{Collections, Objects, Set => JSet}

import scala.scalanative.meta.LinktimeInfo.isWindows

/* A listening socket over a SocketImpl, like Socket. Sockets of
 * ServerSocketChannels are a subclass in java.nio.channels.
 */
class ServerSocket private[java] (
    private[net] val impl: SocketImpl,
    marker: Unit
) extends Closeable {

  private val lock = new ReentrantLock()
  @volatile private var created = false
  @volatile private var bound = false
  @volatile private var closed = false
  @volatile private var localAddr: InetAddress = null
  @volatile private var localPort = -1

  protected def this(impl: SocketImpl) =
    this(Objects.requireNonNull(impl, "impl"), ())

  def this() = this(ServerSocket.newImpl(), ())

  def this(port: Int, backlog: Int, bindAddr: InetAddress) = {
    this(ServerSocket.newImpl(), ())
    Socket.checkPort(port)
    try bind(new InetSocketAddress(bindAddr, port), backlog)
    catch {
      case e: Throwable =>
        try close()
        catch { case c: IOException => e.addSuppressed(c) }
        throw e
    }
  }

  def this(port: Int, backlog: Int) = this(port, backlog, null)

  def this(port: Int) = this(port, 50, null)

  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  private def ensureCreated(): SocketImpl = locked {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!created) {
      impl.implCreate()
      created = true
    }
    impl
  }

  // ---------------------------------------------------------------------------
  // Bind and accept

  def bind(endpoint: SocketAddress): Unit = bind(endpoint, 50)

  def bind(endpoint: SocketAddress, backlog: Int): Unit = {
    val isa = endpoint match {
      case null                   => new InetSocketAddress(Socket.anyLocal(), 0)
      case isa: InetSocketAddress => isa
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    val i = ensureCreated()
    if (bound) throw new SocketException("Already bound")
    if (isa.isUnresolved) throw new SocketException("Unresolved address")
    i.implBind(Socket.bindAddress(isa.getAddress), isa.getPort)
    i.implListen(if (backlog < 1) 50 else backlog)
    val addr =
      try
        i.getOption(SocketOptions.SO_BINDADDR) match {
          case a: InetAddress => Socket.displayAddress(a)
          case _              => Socket.displayAddress(isa.getAddress)
        }
      catch {
        case _: IOException => Socket.displayAddress(isa.getAddress)
      }
    locked {
      localAddr = addr
      localPort = i.implLocalPort()
      bound = true
    }
  }

  def accept(): Socket = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!bound) throw new SocketException("Socket is not bound yet")
    val s = new Socket(ServerSocket.acceptImplFor(impl))
    implAccept(s)
    s
  }

  protected final def implAccept(s: Socket): Unit = {
    acceptInto(s)
  }

  /* Channel sockets override this; implAccept itself is final. */
  private[java] def acceptInto(s: Socket): Unit = {
    if (isClosed()) throw new SocketException("Socket is closed")
    if (!bound) throw new SocketException("Socket is not bound yet")
    if (s == null || !s.isUnconnectedForAccept)
      throw new SocketException("Socket is not newly created and unbound")
    impl.implAccept(s.impl)
    s.postAccept()
  }

  // ---------------------------------------------------------------------------
  // Queries

  def getChannel(): ServerSocketChannel = null

  def getInetAddress(): InetAddress = if (bound) localAddr else null

  def getLocalPort(): Int = if (bound) localPort else -1

  def getLocalSocketAddress(): SocketAddress =
    if (bound) new InetSocketAddress(localAddr, localPort) else null

  def isBound(): Boolean = bound

  /* An interrupt of a virtual thread closes a system-default impl without
   * going through close().
   */
  def isClosed(): Boolean = closed || (!isWindows && (impl match {
    case n: NetSocketImpl => n.isClosed
    case _                => false
  }))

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

  override def toString(): String =
    if (bound) s"ServerSocket[addr=$localAddr,localport=$localPort]"
    else "ServerSocket[unbound]"

  // ---------------------------------------------------------------------------
  // Options

  def setSoTimeout(timeout: Int): Unit = {
    if (timeout < 0)
      throw new IllegalArgumentException("timeout can't be negative")
    ensureCreated().setOption(
      SocketOptions.SO_TIMEOUT,
      Integer.valueOf(timeout)
    )
  }

  def getSoTimeout(): Int =
    ensureCreated().getOption(SocketOptions.SO_TIMEOUT) match {
      case i: Integer => i.intValue()
      case _          => 0
    }

  def setReuseAddress(on: Boolean): Unit =
    ensureCreated().setOption(
      SocketOptions.SO_REUSEADDR,
      java.lang.Boolean.valueOf(on)
    )

  def getReuseAddress(): Boolean =
    ensureCreated().getOption(SocketOptions.SO_REUSEADDR) match {
      case b: java.lang.Boolean => b.booleanValue()
      case _                    => false
    }

  def setReceiveBufferSize(size: Int): Unit = {
    if (size <= 0) throw new IllegalArgumentException("negative receive size")
    ensureCreated().setOption(SocketOptions.SO_RCVBUF, Integer.valueOf(size))
  }

  def getReceiveBufferSize(): Int =
    ensureCreated().getOption(SocketOptions.SO_RCVBUF) match {
      case i: Integer => i.intValue()
      case _          => 0
    }

  def setOption[T](name: SocketOption[T], value: T): ServerSocket = {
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
}

object ServerSocket {
  @volatile private var factory: SocketImplFactory = null

  def setSocketFactory(fac: SocketImplFactory): Unit = synchronized {
    if (factory != null) throw new SocketException("factory already defined")
    factory = fac
  }

  private def newImpl(): SocketImpl = {
    val f = factory
    if (f != null) f.createSocketImpl()
    else if (isWindows) AbstractPlainSocketImpl()
    else new NetSocketImpl(server = true)
  }

  /* A system-default server accepts into a system-default impl whatever the
   * client factory says; any other server gets what `new Socket()` gets.
   */
  private def acceptImplFor(server: SocketImpl): SocketImpl =
    if (isWindows) {
      if (server.isInstanceOf[AbstractPlainSocketImpl])
        AbstractPlainSocketImpl()
      else Socket.newImplForAccept()
    } else {
      if (server.isInstanceOf[NetSocketImpl]) new NetSocketImpl(server = false)
      else Socket.newImplForAccept()
    }
}
