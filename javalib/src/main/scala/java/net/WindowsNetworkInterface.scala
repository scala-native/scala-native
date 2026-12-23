package java.net

import java.nio.charset.StandardCharsets.UTF_16LE
import java.{util => ju}

import scala.scalanative.posix.netinet.in._
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.sys.socket._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorCodes._
import scala.scalanative.windows.ErrorHandlingApiOps.errorMessage
import scala.scalanative.windows.NetIoApi._
import scala.scalanative.windows.NetIoApiExt._
import scala.scalanative.windows.NetIoApiOps._
import scala.scalanative.windows._

/* Uses the netioapi.h tables rather than GetAdaptersAddresses(): only these
 * report the access type, and their order, names and MTUs match the JDK.
 */
private[net] object WindowsNetworkInterface {

  def getByIndex(index: Int): NetworkInterface = {
    val row = stackalloc[MIB_IF_ROW2]()
    row.interfaceIndex = index.toUInt
    if (index != 0 && loadRow(row)) toNetworkInterface(row.interfaceLuid)
    else null
  }

  def getByName(name: String): NetworkInterface =
    withRow(name)(null: NetworkInterface)(row =>
      toNetworkInterface(row.interfaceLuid)
    )

  def getByInetAddress(addr: InetAddress): NetworkInterface = {
    val bytes = addr.getAddress()
    val scopeId = addr match {
      case addr: Inet6Address => addr.getScopeId()
      case _                  => 0
    }
    var result: NetworkInterface = null
    foreachAddress { row =>
      if (result == null && scopeIdOf(row) == scopeId &&
          ju.Arrays.equals(addressBytes(row), bytes))
        result = toNetworkInterface(row.interfaceLuid)
    }
    result
  }

  def getAll(): ju.List[NetworkInterface] = {
    val result = new ju.ArrayList[NetworkInterface]()
    val tableRef = stackalloc[Ptr[MIB_IF_TABLE2]]()
    check("GetIfTable2", GetIfTable2(tableRef))
    val table = !tableRef
    try {
      var i = 0
      while (i < table.numEntries.toInt) {
        result.add(toNetworkInterface((table.table + i).interfaceLuid))
        i += 1
      }
    } finally FreeMibTable(table)
    result
  }

  def getIndex(name: String): Int =
    withRow(name)(0)(_.interfaceIndex.toInt)

  def getDisplayName(name: String): String =
    withRow(name)(name)(row => fromCWideString(row.description, UTF_16LE))

  def getHardwareAddress(name: String): Array[Byte] =
    withRow(name)(null: Array[Byte]) { row =>
      val length = row.physicalAddressLength.toInt
      if (length == 0) null
      else Array.tabulate(length)(row.physicalAddress(_))
    }

  def getMTU(name: String): Int =
    withExistingRow(name)(_.mtu.toInt)

  def isUp(name: String): Boolean =
    withExistingRow(name) { row =>
      row.adminStatus == NET_IF_ADMIN_STATUS_UP &&
      row.operStatus == IfOperStatusUp
    }

  def isLoopback(name: String): Boolean =
    withExistingRow(name)(
      _.interfaceType.toInt == IF_TYPE_SOFTWARE_LOOPBACK
    )

  def isPointToPoint(name: String): Boolean =
    withExistingRow(name)(_.accessType == NET_IF_ACCESS_POINT_TO_POINT)

  // Windows has no such flag, the JDK reports true for every interface
  def supportsMulticast(name: String): Boolean =
    withExistingRow(name)(_ => true)

  def getInetAddresses(name: String): ju.List[InetAddress] = {
    val result = new ju.ArrayList[InetAddress]()
    getInterfaceAddresses(name).forEach(ia => result.add(ia.getAddress()))
    result
  }

  // IPv6 addresses go first, as in the JDK
  def getInterfaceAddresses(name: String): ju.List[InterfaceAddress] = {
    val result = new ju.ArrayList[InterfaceAddress]()
    val ipv4 = new ju.ArrayList[InterfaceAddress]()
    withRow(name)(()) { netIf =>
      foreachAddress { row =>
        if (!row.interfaceLuid == !netIf.interfaceLuid)
          (if (isIPv6(row)) result else ipv4).add(toInterfaceAddress(row, name))
      }
    }
    result.addAll(ipv4)
    result
  }

  private def toInterfaceAddress(
      row: Ptr[MIB_UNICASTIPADDRESS_ROW],
      name: String
  ): InterfaceAddress = {
    val bytes = addressBytes(row)
    val prefixLength = (row.onLinkPrefixLength & 0xff).toShort
    if (bytes.length == 4)
      new InterfaceAddress(
        InetAddress.getByAddress(bytes),
        Some(broadcastAddress(bytes, prefixLength)),
        prefixLength
      )
    else {
      val inetAddress =
        if (scopeIdOf(row) == 0) Inet6Address(bytes, null)
        else Inet6Address.getByAddress(null, bytes, new NetworkInterface(name))
      new InterfaceAddress(inetAddress, None, prefixLength)
    }
  }

  private def broadcastAddress(
      address: Array[Byte],
      prefixLength: Int
  ): Array[Byte] = {
    val hostMask = (0xffffffffL >>> prefixLength).toInt
    Array.tabulate(4) { i =>
      (address(i) | (hostMask >>> (24 - 8 * i))).toByte
    }
  }

  private def isIPv6(row: Ptr[MIB_UNICASTIPADDRESS_ROW]): Boolean =
    (!row.address.asInstanceOf[Ptr[sa_family_t]]).toInt == AF_INET6

  private def scopeIdOf(row: Ptr[MIB_UNICASTIPADDRESS_ROW]): Int =
    if (isIPv6(row))
      row.address.asInstanceOf[Ptr[sockaddr_in6]].sin6_scope_id.toInt
    else 0

  private def addressBytes(row: Ptr[MIB_UNICASTIPADDRESS_ROW]): Array[Byte] =
    SocketHelpers.sockaddrToByteArray(row.address.asInstanceOf[Ptr[sockaddr]])

  // Skips addresses which are not usable (yet), as the JDK does
  private def foreachAddress(
      f: Ptr[MIB_UNICASTIPADDRESS_ROW] => Unit
  ): Unit = {
    val tableRef = stackalloc[Ptr[MIB_UNICASTIPADDRESS_TABLE]]()
    val status = GetUnicastIpAddressTable(AF_UNSPEC.toUShort, tableRef)
    if (status != ERROR_NOT_FOUND) {
      check("GetUnicastIpAddressTable", status)
      val table = !tableRef
      try {
        var i = 0
        while (i < table.numEntries.toInt) {
          val row = table.table + i
          if (row.dadState == IpDadStatePreferred ||
              row.dadState == IpDadStateDeprecated) f(row)
          i += 1
        }
      } finally FreeMibTable(table)
    }
  }

  private def withRow[T](
      name: String
  )(ifMissing: => T)(f: Ptr[MIB_IF_ROW2] => T): T =
    if (name.isEmpty()) ifMissing // toCWideStringUTF16LE fails on ""
    else
      Zone.acquire { implicit z =>
        val row = stackalloc[MIB_IF_ROW2]()
        val status = ConvertInterfaceNameToLuidW(
          toCWideStringUTF16LE(name),
          row.interfaceLuid
        )
        if (status == ERROR_SUCCESS && loadRow(row)) f(row) else ifMissing
      }

  private def withExistingRow[T](
      name: String
  )(f: Ptr[MIB_IF_ROW2] => T): T =
    withRow(name)(
      throw new SocketException(s"No such network interface: $name")
    )(f)

  private def loadRow(row: Ptr[MIB_IF_ROW2]): Boolean = {
    val status = GetIfEntry2(row)
    if (status == ERROR_FILE_NOT_FOUND) false
    else {
      check("GetIfEntry2", status)
      true
    }
  }

  private def toNetworkInterface(luid: Ptr[NetLUID]): NetworkInterface = {
    val name = stackalloc[WChar](IF_MAX_STRING_SIZE + 1)
    check(
      "ConvertInterfaceLuidToNameW",
      ConvertInterfaceLuidToNameW(
        luid,
        name,
        (IF_MAX_STRING_SIZE + 1).toCSize
      )
    )
    new NetworkInterface(fromCWideString(name, UTF_16LE))
  }

  private def check(function: String, status: DWord): Unit =
    if (status != ERROR_SUCCESS)
      throw new SocketException(s"$function failed: ${errorMessage(status)}")
}
