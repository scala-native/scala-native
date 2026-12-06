package java.net

final class DatagramPacket(
    private var buf: Array[Byte],
    private var offset: Int,
    private var length: Int,
    private var address: InetAddress,
    private var port: Int
) {
  if (length < 0 || offset < 0 || ((offset + length) > buf.length)) {
    throw new IllegalArgumentException("illegal length or offset");
  }
  if (port < 0 || port > 0xffff) {
    throw new IllegalArgumentException("Port out of range:" + port)
  }

  /* The room for a received datagram: `length` becomes the size of the last
   * datagram received, while this stays as setData/setLength left it.
   */
  private var bufLength: Int = length

  private[java] def receiveLength(): Int = bufLength

  private[java] def setReceived(count: Int, from: InetSocketAddress): Unit = {
    this.length = count
    this.address = from.getAddress
    this.port = from.getPort
  }

  def this(buff: Array[Byte], offset: Int, length: Int) =
    this(buff, offset, length, null, 0)

  def this(buff: Array[Byte], length: Int) =
    this(buff, 0, length, null, 0)

  def this(buff: Array[Byte], length: Int, address: InetAddress) =
    this(buff, 0, length, address, 0)

  def this(buff: Array[Byte], length: Int, address: InetAddress, port: Int) =
    this(buff, 0, length, address, port)

  def this(
      buff: Array[Byte],
      offset: Int,
      length: Int,
      address: SocketAddress
  ) = {
    this(buff, offset, length, null, 0)
    setSocketAddress(address)
  }

  def this(buff: Array[Byte], length: Int, address: SocketAddress) =
    this(buff, 0, length, address)

  def getAddress(): InetAddress = address

  def getPort(): Int = port

  def getData(): Array[Byte] = buf

  def getOffset(): Int = offset

  def getLength(): Int = length

  def setData(buff: Array[Byte], offset: Int, length: Int): Unit = {
    if (buff == null) {
      throw new NullPointerException("null packet buffer")
    }
    if (length < 0 || offset < 0 || offset > buff.length - length) {
      throw new IllegalArgumentException("illegal length or offset");
    }
    this.buf = buff
    this.offset = offset
    this.length = length
    this.bufLength = length
  }

  def setData(buff: Array[Byte]): Unit = {
    if (buff == null) {
      throw new NullPointerException("null packet buffer")
    }
    this.buf = buff
    this.offset = 0
    this.length = buff.length
    this.bufLength = buff.length
  }

  def setAddress(iaddr: InetAddress): Unit = {
    this.address = iaddr
  }

  def setPort(iport: Int): Unit = {
    if (iport < 0 || iport > 0xffff) {
      throw new IllegalArgumentException("Port out of range:" + iport)
    }
    this.port = iport
  }

  def setSocketAddress(address: SocketAddress) = {
    if (address == null || !address.isInstanceOf[InetSocketAddress]) {
      throw new IllegalArgumentException("unsupported address type")
    }
    val addr = address.asInstanceOf[InetSocketAddress]
    if (addr.isUnresolved) {
      throw new IllegalArgumentException("unresolved address")
    }
    setAddress(addr.getAddress)
    setPort(addr.getPort)
  }

  def getSocketAddress(): SocketAddress = {
    new InetSocketAddress(getAddress(), getPort())
  }

  def setLength(length: Int): Unit = {
    if (length < 0 || (offset + length) > buf.length) {
      throw new IllegalArgumentException("illegal length")
    }
    this.length = length
    this.bufLength = length
  }

}
