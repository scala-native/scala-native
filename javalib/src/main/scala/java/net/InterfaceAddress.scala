package java.net

import java.util.Objects

class InterfaceAddress private[net] (
    inetAddr: InetAddress,
    broadcastAddr: Option[Array[Byte]],
    prefixLength: Short
) {

  override def equals(that: Any): Boolean = that match {
    case that: InterfaceAddress =>
      getAddress() == that.getAddress() &&
        getBroadcast() == that.getBroadcast() &&
        getNetworkPrefixLength() == that.getNetworkPrefixLength()
    case _ => false
  }

  def getAddress(): InetAddress = inetAddr

  lazy val bcAddress = {
    if (broadcastAddr.isEmpty) null
    else InetAddress.getByAddress(broadcastAddr.get)
  }

  def getBroadcast(): InetAddress = bcAddress

  def getNetworkPrefixLength(): Short = prefixLength

  /** This hashCode is not intended or guaranteed to match Java.
   */
  override def hashCode(): Int = {
    var res = 1
    res = 31 * res + inetAddr.hashCode()
    res = 31 * res + Objects.hashCode(getBroadcast())
    res = 31 * res + prefixLength
    res
  }

  override def toString(): String = {
    val iaPart = inetAddr.getHostAddress()

    val broadcastPart =
      if (broadcastAddr.isEmpty) "null"
      else {
        // Not the most runtime efficient algorithm, but easy to implement.
        InetAddress.getByAddress(broadcastAddr.get).toString()
      }

    s"/${iaPart}/${prefixLength} [${broadcastPart}]"
  }

}
