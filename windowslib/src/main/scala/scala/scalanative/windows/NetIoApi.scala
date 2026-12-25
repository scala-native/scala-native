package scala.scalanative.windows

import scala.scalanative.unsafe.{Word => _, _}

@link("iphlpapi")
@extern
object NetIoApi {
  type NetLUID = ULargeInteger

  // 257 = IF_MAX_STRING_SIZE + 1
  private[windows] type _257 = Nat.Digit3[Nat._2, Nat._5, Nat._7]
  private[windows] type _32 = Nat.Digit2[Nat._3, Nat._2]
  private[windows] type _20 = Nat.Digit2[Nat._2, Nat._0]
  private[windows] type _16 = Nat.Digit2[Nat._1, Nat._6]

  type MIB_IF_ROW2 = CStruct21[
    NetLUID, // InterfaceLuid
    DWord, // InterfaceIndex
    CArray[Byte, _16], // InterfaceGuid
    CArray[WChar, _257], // Alias
    CArray[WChar, _257], // Description
    DWord, // PhysicalAddressLength
    CArray[Byte, _32], // PhysicalAddress
    CArray[Byte, _32], // PermanentPhysicalAddress
    DWord, // Mtu
    DWord, // Type
    CInt, // TunnelType
    CInt, // MediaType
    CInt, // PhysicalMediumType
    CInt, // AccessType
    CInt, // DirectionType
    Byte, // InterfaceAndOperStatusFlags
    CInt, // OperStatus
    CInt, // AdminStatus
    CInt, // MediaConnectState
    CArray[DWord, Nat._5], // NetworkGuid, ConnectionType
    CArray[ULargeInteger, _20] // link speeds and traffic counters
  ]

  type MIB_IF_TABLE2 = CStruct2[
    DWord, // NumEntries
    MIB_IF_ROW2 // Table, variable length
  ]

  type MIB_UNICASTIPADDRESS_ROW = CStruct12[
    CArray[DWord, Nat._7], // Address, union of sockaddr_in and sockaddr_in6
    NetLUID, // InterfaceLuid
    DWord, // InterfaceIndex
    CInt, // PrefixOrigin
    CInt, // SuffixOrigin
    DWord, // ValidLifetime
    DWord, // PreferredLifetime
    Byte, // OnLinkPrefixLength
    Byte, // SkipAsSource
    CInt, // DadState
    DWord, // ScopeId
    LargeInteger // CreationTimeStamp
  ]

  type MIB_UNICASTIPADDRESS_TABLE = CStruct2[
    DWord, // NumEntries
    MIB_UNICASTIPADDRESS_ROW // Table, variable length
  ]

  def GetIfEntry2(row: Ptr[MIB_IF_ROW2]): DWord = extern
  def GetIfTable2(table: Ptr[Ptr[MIB_IF_TABLE2]]): DWord = extern
  def GetUnicastIpAddressTable(
      family: Word,
      table: Ptr[Ptr[MIB_UNICASTIPADDRESS_TABLE]]
  ): DWord = extern
  def FreeMibTable(memory: CVoidPtr): Unit = extern

  def ConvertInterfaceLuidToNameW(
      interfaceLuid: Ptr[NetLUID],
      interfaceName: CWString,
      length: CSize
  ): DWord = extern
  def ConvertInterfaceNameToLuidW(
      interfaceName: CWString,
      interfaceLuid: Ptr[NetLUID]
  ): DWord = extern
}

object NetIoApiExt {
  final val IF_MAX_STRING_SIZE = 256

  final val IF_TYPE_SOFTWARE_LOOPBACK = 24

  final val NET_IF_ACCESS_POINT_TO_POINT = 3

  final val IfOperStatusUp = 1
  final val NET_IF_ADMIN_STATUS_UP = 1

  final val IpDadStateDeprecated = 3
  final val IpDadStatePreferred = 4
}

object NetIoApiOps {
  import NetIoApi._

  implicit class MIB_IF_ROW2Ops(val ref: Ptr[MIB_IF_ROW2]) extends AnyVal {
    def interfaceLuid: Ptr[NetLUID] = ref.at1
    def interfaceIndex: DWord = ref._2
    def description: CWString = ref.at5.asInstanceOf[CWString]
    def physicalAddressLength: DWord = ref._6
    def physicalAddress: Ptr[Byte] = ref.at7.asInstanceOf[Ptr[Byte]]
    def mtu: DWord = ref._9
    def interfaceType: DWord = ref._10
    def accessType: CInt = ref._14
    def operStatus: CInt = ref._17
    def adminStatus: CInt = ref._18

    def interfaceIndex_=(v: DWord): Unit = ref._2 = v
  }

  implicit class MIB_IF_TABLE2Ops(val ref: Ptr[MIB_IF_TABLE2]) extends AnyVal {
    def numEntries: DWord = ref._1
    def table: Ptr[MIB_IF_ROW2] = ref.at2
  }

  implicit class MIB_UNICASTIPADDRESS_ROWOps(
      val ref: Ptr[MIB_UNICASTIPADDRESS_ROW]
  ) extends AnyVal {
    def address: Ptr[Byte] = ref.at1.asInstanceOf[Ptr[Byte]]
    def interfaceLuid: Ptr[NetLUID] = ref.at2
    def onLinkPrefixLength: Byte = ref._8
    def dadState: CInt = ref._10
  }

  implicit class MIB_UNICASTIPADDRESS_TABLEOps(
      val ref: Ptr[MIB_UNICASTIPADDRESS_TABLE]
  ) extends AnyVal {
    def numEntries: DWord = ref._1
    def table: Ptr[MIB_UNICASTIPADDRESS_ROW] = ref.at2
  }
}
