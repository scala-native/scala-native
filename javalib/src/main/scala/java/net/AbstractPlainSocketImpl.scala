package java.net

import java.io.{FileDescriptor, IOException, InputStream, OutputStream}

import scala.scalanative.libc.LibcExt
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.netinet.{in, tcp}
import scala.scalanative.posix.sys.ioctl._
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.sys.socket.{SHUT_RD, SHUT_RDWR, SHUT_WR}
import scala.scalanative.posix.sys.socketOps._
import scala.scalanative.posix.sys.time._
import scala.scalanative.posix.sys.timeOps._
// Import posix name errno as variable, not class or type.
import scala.scalanative.posix.{errno => posixErrno, unistd}
import scala.scalanative.runtime.Platform
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.WinSocketApi._
import scala.scalanative.windows.WinSocketApiExt._
import scala.scalanative.windows._

import posixErrno._

private[net] abstract class AbstractPlainSocketImpl extends SocketImpl {
  import AbstractPlainSocketImpl._

  protected def setSocketFdBlocking(fd: FileDescriptor, blocking: Boolean): Unit
  protected def useNonBlockingConnect(timeout: Int): Boolean
  protected def tryPollOnConnect(sockFd: FileDescriptor, timeout: Int): Unit
  protected def wakeUpBlockedConnect(): Unit
  protected def tryPollOnAccept(): Unit

  fd = new FileDescriptor
  protected var shutInput = false
  protected var shutOutput = false

  protected var timeout = 0
  private var listening = false

  private final val useIPv4Only = SocketHelpers.getUseIPv4Stack()

  @volatile protected final var isClosed: Boolean =
    fd == InvalidSocketDescriptor

  private def throwIfClosed(methodName: String): Unit = {
    if (isClosed) {
      throw new SocketException(s"$methodName: Socket is closed")
    }
  }

  private def throwCannotBind(addr: InetAddress): Nothing = {
    throw new BindException(
      "Couldn't bind to an address: " + addr.getHostAddress() +
        " on port: " + port.toString
    )
  }

  private def fetchLocalPort(family: Int): Option[Int] = {
    val len = stackalloc[socket.socklen_t]()
    if (family == socket.AF_INET) {
      val sin = stackalloc[in.sockaddr_in]()
      !len = sizeof[in.sockaddr_in].toUInt

      if (socket.getsockname(
            fd.fd,
            sin.asInstanceOf[Ptr[socket.sockaddr]],
            len
          ) == -1) {
        None
      } else {
        Some(SocketHelpersNative.getSockaddrInPort(sin))
      }
    } else {
      val sin = stackalloc[in.sockaddr_in6]()
      !len = sizeof[in.sockaddr_in6].toUInt

      if (socket.getsockname(
            fd.fd,
            sin.asInstanceOf[Ptr[socket.sockaddr]],
            len
          ) == -1) {
        None
      } else {
        Some(SocketHelpersNative.getSockaddrIn6Port(sin))
      }
    }
  }

  private def bind4(addr: InetAddress, port: Int): Unit = {
    val sa4 = stackalloc[in.sockaddr_in]()
    val sa4Len = sizeof[in.sockaddr_in].toUInt
    SocketHelpers.prepareSockaddrIn4(addr, port, sa4)

    val bindRes = socket.bind(
      fd.fd,
      sa4.asInstanceOf[Ptr[socket.sockaddr]],
      sa4Len
    )

    if (bindRes < 0)
      throwCannotBind(addr)

    this.localport = fetchLocalPort(socket.AF_INET).getOrElse {
      throwCannotBind(addr)
    }
  }

  private def bind6(addr: InetAddress, port: Int): Unit = {
    val sa6 = stackalloc[in.sockaddr_in6]()
    val sa6Len = sizeof[in.sockaddr_in6].toUInt

    // By contract, all the bytes in sa6 are zero going in.
    SocketHelpers.prepareSockaddrIn6(addr, port, sa6)

    val bindRes = socket.bind(
      fd.fd,
      sa6.asInstanceOf[Ptr[socket.sockaddr]],
      sa6Len
    )

    if (bindRes < 0)
      throwCannotBind(addr)

    this.localport = fetchLocalPort(sa6.sin6_family.toInt).getOrElse {
      throwCannotBind(addr)
    }
  }

  private lazy val bindFunc =
    if (useIPv4Only) bind4(_: InetAddress, _: Int)
    else bind6(_: InetAddress, _: Int)

  override def bind(addr: InetAddress, port: Int): Unit = {
    throwIfClosed("bind")

    bindFunc(addr, port)
  }

  override def listen(backlog: Int): Unit = {
    if (socket.listen(fd.fd, backlog) == -1) {
      throw new SocketException("Listen failed")
    }
    listening = true
  }

  override def accept(s: SocketImpl): Unit = {
    throwIfClosed("accept") // Do not send negative fd.fd to poll()

    if (timeout > 0)
      tryPollOnAccept()

    val storage = stackalloc[socket.sockaddr_storage]()
    val address = storage.asInstanceOf[Ptr[socket.sockaddr]]
    val addressLen = stackalloc[socket.socklen_t]()
    !addressLen = sizeof[in.sockaddr_in6].toUInt

    val newFd = socket.accept(fd.fd, address, addressLen)
    if (newFd == -1) {
      throw new SocketException("Accept failed")
    }

    val insAddr = SocketHelpers.sockaddrStorageToInetSocketAddress(address)
    val target = s.asInstanceOf[AbstractPlainSocketImpl]
    target.address = insAddr.getAddress
    target.port = insAddr.getPort
    target.localport = this.localport
    target.fd = new FileDescriptor(newFd)
  }

  private def connect4(addr: InetAddress, port: Int, timeout: Int): Unit = {
    val sa4 = stackalloc[in.sockaddr_in]()
    SocketHelpers.prepareSockaddrIn4(addr, port, sa4)
    doConnect(
      sa4.asInstanceOf[Ptr[socket.sockaddr]],
      sizeof[in.sockaddr_in].toUInt,
      socket.AF_INET,
      addr,
      port,
      timeout
    )
  }

  private def connect6(addr: InetAddress, port: Int, timeout: Int): Unit = {
    val sa6 = stackalloc[in.sockaddr_in6]()
    // By contract, all the bytes in sa6 are zero going in.
    SocketHelpers.prepareSockaddrIn6(addr, port, sa6)
    doConnect(
      sa6.asInstanceOf[Ptr[socket.sockaddr]],
      sizeof[in.sockaddr_in6].toUInt,
      sa6.sin6_family.toInt,
      addr,
      port,
      timeout
    )
  }

  private def doConnect(
      sa: Ptr[socket.sockaddr],
      saLen: socket.socklen_t,
      family: Int,
      addr: InetAddress,
      port: Int,
      timeout: Int
  ): Unit = {
    // close() may replace `fd` concurrently, keep using the one we started with
    val sockFd = fd
    val nonBlocking = useNonBlockingConnect(timeout)
    if (nonBlocking)
      setSocketFdBlocking(sockFd, blocking = false)

    try {
      if (socket.connect(sockFd.fd, sa, saLen) < 0) {
        val err = lastError()
        val inProgress =
          if (isWindows) err == WSAEINPROGRESS || err == WSAEWOULDBLOCK
          else err == EINPROGRESS
        if (nonBlocking && inProgress) tryPollOnConnect(sockFd, timeout)
        else
          throw new ConnectException(
            s"Could not connect to address: $addr on port: $port, errno: $err"
          )
      }
    } catch {
      case _: IOException if isClosed => throwIfClosed("connect")
    } finally {
      if (nonBlocking && !isClosed) {
        try setSocketFdBlocking(sockFd, blocking = true)
        catch { case _: IOException if isClosed => () }
      }
    }
    throwIfClosed("connect")

    this.address = addr
    this.port = port
    this.localport = fetchLocalPort(family).getOrElse {
      throw new ConnectException(
        "Could not resolve a local port when connecting"
      )
    }
  }

  private def connectTo(addr: InetAddress, port: Int, timeout: Int): Unit =
    if (useIPv4Only) connect4(addr, port, timeout)
    else connect6(addr, port, timeout)

  override def connect(host: String, port: Int): Unit = {
    throwIfClosed("connect")
    val addr = InetAddress.getByName(host)
    connectTo(addr, port, 0)
  }
  override def connect(address: InetAddress, port: Int): Unit = {
    throwIfClosed("connect")
    connectTo(address, port, 0)
  }

  override def connect(address: SocketAddress, timeout: Int): Unit = {
    throwIfClosed("connect")
    val insAddr = address match {
      case insAddr: InetSocketAddress => insAddr
      case _ => throw new IllegalArgumentException("Unsupported address type")
    }
    val addr = insAddr.getAddress
    val port = insAddr.getPort
    connectTo(addr, port, timeout)
  }

  override def close(): Unit = {
    if (!isClosed) {
      isClosed = true
      wakeUpBlockedConnect()
      if (isWindows) {
        WinSocketApi.closeSocket(fd.handle)
      } else {
        /* The OS fd at this point may be quiescent or in use by another thread in a blocking syscall.
         * Shutting it down is a best-effort attempt to interrupt such operations and signal closure.
         * We intentionally ignore the return value of `shutdown()` since the fd's exact state is unknown
         * and success/failure is not actionable here.
         */
        try {
          shutdownBoth()
        } catch {
          case _: SocketException => ()
        }
        unistd.close(fd.fd)
      }
      fd = InvalidSocketDescriptor
    }
  }

  override def getOutputStream(): OutputStream = {
    if (isClosed) {
      throw new SocketException("Socket is closed")
    }
    if (shutOutput) {
      throw new SocketException("Socket output is shutdown")
    }
    new SocketOutputStream(this)
  }

  override def getInputStream(): InputStream = {
    if (isClosed) {
      throw new SocketException("Socket is closed")
    }
    if (shutInput) {
      throw new SocketException("Socket input is shutdown")
    }
    new SocketInputStream(this)
  }

  override def shutdownOutput(): Unit = shutdown(SHUT_WR) {
    shutOutput = true
  }

  override def shutdownInput(): Unit = shutdown(SHUT_RD) {
    shutInput = true
  }

  def shutdownBoth(): Unit = shutdown(SHUT_RDWR) {
    shutInput = true
    shutOutput = true
  }

  private def shutdown(how: CInt)(onSuccess: => Unit): Unit = {
    require(
      how == SHUT_RD || how == SHUT_WR || how == SHUT_RDWR,
      s"Invalid shutdown mode $how. Allowed: SHUT_RD, SHUT_WR, SHUT_RDWR."
    )
    socket.shutdown(fd.fd, how) match {
      case 0 => onSuccess
      case _ =>
        val side =
          if (how == SHUT_RD) "input"
          else if (how == SHUT_WR) "output"
          else "input and output"
        throw new SocketException(
          s"Error while shutting down socket's $side: ${LibcExt.strError()}"
        )
    }
  }

  def write(buffer: Array[Byte], offset: Int, count: Int): Int = {
    if (shutOutput) {
      throw new IOException("Trying to write to a shut down socket")
    } else if (isClosed) {
      0
    } else {
      val cArr = buffer.at(offset)
      var sent = 0
      while (sent < count) {
        val ret = socket
          .send(fd.fd, cArr + sent, (count - sent).toUInt, socket.MSG_NOSIGNAL)
          .toInt
        if (ret < 0) {
          throw new IOException("Could not send the packet to the client")
        }
        sent += ret
      }
      sent
    }
  }

  def read(buffer: Array[Byte], offset: Int, count: Int): Int = {
    if (shutInput) -1
    else {
      val bytesNum = socket
        .recv(fd.fd, buffer.at(offset), count.toUInt, 0)
        .toInt

      def timeoutDetected = mapLastError(
        onUnix = { err => err == EAGAIN || err == EWOULDBLOCK },
        onWindows = { err => err == WSAEWOULDBLOCK || err == WSAETIMEDOUT }
      )
      def interruptDetected = mapLastError(
        onUnix = { _ == EINTR },
        onWindows = { _ == WSAEINTR }
      )

      bytesNum match {
        case _ if (bytesNum > 0) => bytesNum

        case 0 => if (count == 0) 0 else -1

        case _ if timeoutDetected =>
          throw new SocketTimeoutException("Socket timeout while reading data")

        case _ if interruptDetected && !Thread.interrupted() =>
          read(buffer, offset, count)

        case _ =>
          throw new SocketException(s"read failed, errno: ${lastError()}")
      }
    }
  }

  override def sendUrgentData(data: Int): Unit =
    throw new SocketException("Urgent data not supported")

  override def available(): Int = {
    if (shutInput) {
      0
    } else {
      val bytesAvailable = stackalloc[CInt]()
      ioctl(fd.fd, FIONREAD, bytesAvailable.asInstanceOf[Ptr[Byte]])
      !bytesAvailable match {
        case -1 =>
          throw new IOException(
            "Error while trying to estimate available bytes to read"
          )
        case x => x
      }
    }
  }

  // We can't directly map values in SocketOptions to the native ones,
  // because some of them have the same value, but require different levels
  // for example IP_TOS and TCP_NODELAY have the same value on my machine
  private def nativeValueFromOption(option: Int) = option match {
    case SocketOptions.IP_TOS =>
      SocketHelpers.getTrafficClassSocketOption()
    case SocketOptions.SO_KEEPALIVE => socket.SO_KEEPALIVE
    case SocketOptions.SO_LINGER    => socket.SO_LINGER
    case SocketOptions.SO_TIMEOUT   => socket.SO_RCVTIMEO
    case SocketOptions.SO_OOBINLINE => socket.SO_OOBINLINE
    case SocketOptions.SO_RCVBUF    => socket.SO_RCVBUF
    case SocketOptions.SO_SNDBUF    => socket.SO_SNDBUF
    case SocketOptions.SO_REUSEADDR => socket.SO_REUSEADDR
    case SocketOptions.TCP_NODELAY  => tcp.TCP_NODELAY
    case _                          => sys.error(s"Unknown option: $option")
  }

  override def getOption(optID: Int): Object = {
    if (isClosed) {
      throw new SocketException("Socket is closed")
    }

    if (listening && optID == SocketOptions.SO_TIMEOUT) {
      return Integer.valueOf(this.timeout)
    }

    if (optID == SocketOptions.SO_BINDADDR) {
      // Without the "" host fetchFdLocalAddress sets: InetAddress.equals
      // compares host names too.
      val a = SocketHelpers.fetchFdLocalAddress(fd.fd)
      return InetAddress.getByAddress(a.getAddress())
    }

    val level = optID match {
      case SocketOptions.TCP_NODELAY => in.IPPROTO_TCP
      case SocketOptions.IP_TOS      => SocketHelpers.getIPPROTO()
      case _                         => socket.SOL_SOCKET
    }

    val optValue = nativeValueFromOption(optID)

    val opt = if (optID == SocketOptions.SO_LINGER) {
      stackalloc[socket.linger]().asInstanceOf[Ptr[Byte]]
    } else {
      stackalloc[CInt]().asInstanceOf[Ptr[Byte]]
    }

    val len = stackalloc[socket.socklen_t]()
    !len = if (optID == SocketOptions.SO_LINGER) {
      sizeof[socket.linger].toUInt
    } else {
      sizeof[CInt].toUInt
    }

    if (socket.getsockopt(fd.fd, level, optValue, opt, len) != 0) {
      throw new SocketException(
        "Exception while getting socket option with id: "
          + optValue + ", errno: " + lastError()
      )
    }

    optID match {
      case SocketOptions.TCP_NODELAY | SocketOptions.SO_KEEPALIVE |
          SocketOptions.SO_REUSEADDR | SocketOptions.SO_OOBINLINE =>
        Boolean.box(!(opt.asInstanceOf[Ptr[CInt]]) != 0)
      case SocketOptions.SO_LINGER =>
        val linger = opt.asInstanceOf[Ptr[socket.linger]]
        if (linger.l_onoff != 0) {
          Integer.valueOf(linger.l_linger)
        } else {
          Integer.valueOf(-1)
        }
      case SocketOptions.SO_TIMEOUT =>
        Integer.valueOf(this.timeout)
      case other => {
        val value = Integer.valueOf(!(opt.asInstanceOf[Ptr[CInt]]))

        if (!Platform.isLinux()) value
        else { // SN Issue #5826
          if ((optID == SocketOptions.SO_RCVBUF) ||
              (optID == SocketOptions.SO_SNDBUF))
            Integer.valueOf(value / 2)
          else
            value
        }
      }
    }
  }

  override def setOption(optID: Int, value: Object): Unit = {
    if (isClosed) {
      throw new SocketException("Socket is closed")
    }

    if (listening && optID == SocketOptions.SO_TIMEOUT) {
      this.timeout = value.asInstanceOf[Int]
      return
    }

    val level = optID match {
      case SocketOptions.IP_TOS      => SocketHelpers.getIPPROTO()
      case SocketOptions.TCP_NODELAY => in.IPPROTO_TCP
      case _                         => socket.SOL_SOCKET
    }
    val optValue = nativeValueFromOption(optID)

    val len = {
      optID match {
        case SocketOptions.SO_LINGER  => sizeof[socket.linger]
        case SocketOptions.SO_TIMEOUT =>
          if (isWindows) sizeof[DWord]
          else sizeof[timeval]
        case _ => sizeof[CInt]
      }
    }.toUInt

    val opt = optID match {
      case SocketOptions.TCP_NODELAY | SocketOptions.SO_KEEPALIVE |
          SocketOptions.SO_REUSEADDR | SocketOptions.SO_OOBINLINE =>
        val ptr = stackalloc[CInt]()
        !ptr = if (value.asInstanceOf[Boolean]) 1 else 0
        ptr.asInstanceOf[Ptr[Byte]]
      case SocketOptions.SO_LINGER =>
        val ptr = stackalloc[socket.linger]()
        val linger = value match {
          case b: java.lang.Boolean if !b.booleanValue() => -1
          case v                                         => v.asInstanceOf[Int]
        }
        if (linger == -1) {
          ptr.l_onoff = 0
          ptr.l_linger = 0
        } else {
          ptr.l_onoff = 1
          ptr.l_linger = linger
        }

        ptr.asInstanceOf[Ptr[Byte]]
      case SocketOptions.SO_TIMEOUT =>
        val mseconds = value.asInstanceOf[Int]
        this.timeout = mseconds

        if (isWindows) {
          val ptr = stackalloc[DWord]()
          !ptr = mseconds.toUInt
          ptr.asInstanceOf[Ptr[Byte]]
        } else {
          val ptr = stackalloc[timeval]()

          ptr.tv_sec = mseconds / 1000
          ptr.tv_usec = (mseconds % 1000) * 1000

          ptr.asInstanceOf[Ptr[Byte]]
        }

      case _ =>
        val ptr = stackalloc[CInt]()
        !ptr = value.asInstanceOf[Int]
        ptr.asInstanceOf[Ptr[Byte]]
    }

    if (socket.setsockopt(fd.fd, level, optValue, opt, len) != 0) {
      throw new SocketException(
        "Exception while setting socket option with id: "
          + optValue + ", errno: " + lastError()
      )
    }
  }

  private def lastError(): CInt = mapLastError(identity, identity)
  private def mapLastError[T](
      onUnix: CInt => T,
      onWindows: CInt => T
  ): T = {
    if (isWindows)
      onWindows(WSAGetLastError())
    else
      onUnix(errno)
  }
}

private[net] object AbstractPlainSocketImpl {
  final val InvalidSocketDescriptor = new FileDescriptor()

  /* Windows only: POSIX systems use NetSocketImpl. */
  def apply(): AbstractPlainSocketImpl = new WindowsPlainSocketImpl()
}
