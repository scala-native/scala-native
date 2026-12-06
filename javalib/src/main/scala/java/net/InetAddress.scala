package java.net

/* Originally ported from Apache Harmony.
 * Extensively re-written for Scala Native.
 * Some code ported under license from or influenced by Arman Bilge. See:
 *   https://github.com/armanbilge/epollcat (and other repositories).
 */

import java.io.IOException
import java.{util => ju}

import scala.annotation.tailrec

import scala.scalanative.libc.LibcExt
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.meta.LinktimeInfo.{isApple, isLinux}
import scala.scalanative.posix.arpa.inet._
import scala.scalanative.posix.netdb._
import scala.scalanative.posix.netdbOps._
import scala.scalanative.posix.netinet.in._
import scala.scalanative.posix.netinet.inOps._
import scala.scalanative.posix.string.memcpy
import scala.scalanative.posix.sys.socket._
import scala.scalanative.posix.unistd
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.WinSocketApiOps

/* Design note:
 *    Much of java.net, both in JVM and Scala Native defines or assumes
 *    the ipAddress field to have either 4 or 16 bytes.
 *
 *    One might guess from the output of 'toString() that the
 *    the IPv6 scope_id/zone_id/interface_id (e.g. "%en0") is handled
 *    by extending this ipAddress field beyond 16. That is not the case.
 *    That information is handled separately.
 */

class InetAddress protected (ipAddress: Array[Byte], originalHost: String)
    extends Serializable {
  import InetAddress._

  private def this(ipAddress: Array[Byte]) = this(ipAddress, null)

  private var hostLastUpdated: Long = 0L // System.currentTimeMillis()
  private var cachedHost: String = null
  private var lastLookupFailed = true

  override def equals(obj: Any): Boolean = {
    if (obj == null || obj.getClass != this.getClass) {
      false
    } else {
      /* Both address bytes and hostname must be the same.
       * This is stricter Java/Scala concept of equality.
       *
       * Scala Native has historically used a looser sense of
       * comparing only address bytes and letting hostname differ.
       *
       * This is analogous to the difference between a case-sensitive and
       * insensitive test of strings. Each has its use case.
       *
       * Currently the looser comparison of InetAddress instances must be done
       * manually.
       */
      val that = obj.asInstanceOf[InetAddress]
      // Equal hash codes alone are not enough: distinct addresses collide.
      ju.Arrays.equals(this.ipAddress, that.rawAddress) &&
        this.hashCode() == that.hashCode()
    }
  }

  def getAddress() = ipAddress.clone // Disallow outside change to arg contents

  /** The address bytes without a copy; callers must not change them. */
  private[java] def rawAddress: Array[Byte] = ipAddress

  def getCanonicalHostName(): String = {
    // reverse name lookup with cache

    def hostTimeoutExpired(timeNow: Long): Boolean = {
      val timeout = if (lastLookupFailed) NegativeHostTimeout else HostTimeout
      timeNow - hostLastUpdated > timeout * 1000L
    }

    val timeNow = System.currentTimeMillis()
    if (cachedHost == null || hostTimeoutExpired(timeNow)) {
      hostLastUpdated = timeNow

      getFullyQualifiedDomainName(ipAddress) match {
        case None =>
          lastLookupFailed = true
          cachedHost = getHostAddress()
        case Some(hostName) =>
          lastLookupFailed = false
          cachedHost = hostName
      }
    }
    cachedHost
  }

  def getHostAddress(): String = {
    val bytes = ipAddress.at(0)
    if (ipAddress.length == 4) {
      formatIn4Addr(bytes)
    } else if (ipAddress.length == 16) {
      Inet6Address.formatInet6Address(this.asInstanceOf[Inet6Address])
    } else {
      "<unknown>"
    }
  }

  def getHostName(): String = {
    if (originalHost != null) {
      // remember the host given to the constructor
      originalHost
    } else {
      getCanonicalHostName()
    }
  }

  // Method used historically by Scala Native for IPv4 addresses.
  protected def bytesToInt(bytes: Array[Byte], start: Int): Int = {
    // First mask the byte with 255, as when a negative
    // signed byte converts to an integer, it has bits
    // on in the first 3 bytes, we are only concerned
    // about the right-most 8 bits.
    // Then shift the rightmost byte to align with its
    // position in the integer.
    return (((bytes(start + 3) & 255)) | ((bytes(start + 2) & 255) << 8)
      | ((bytes(start + 1) & 255) << 16)
      | ((bytes(start) & 255) << 24))
  }

  override def hashCode(): Int = {
    ju.Arrays.hashCode(ipAddress)
    var res = 1
    res = 31 * res + ju.Arrays.hashCode(ipAddress)
    if (originalHost != null)
      res = 31 * res + originalHost.hashCode()
    res
  }

  def isLinkLocalAddress(): Boolean = false

  def isAnyLocalAddress(): Boolean = false

  def isLoopbackAddress(): Boolean = false

  def isMCGlobal(): Boolean = false

  def isMCLinkLocal(): Boolean = false

  def isMCNodeLocal(): Boolean = false

  def isMCOrgLocal(): Boolean = false

  def isMCSiteLocal(): Boolean = false

  def isMulticastAddress(): Boolean = false

  /* Editorial Comment: isReachable() is in the Java 8 specification and
   * must be implemented for completeness. It has severely limited utility
   * in the 21st century.  Many, if not most, systems now block the
   * echo port (7). ICMP is not used here because it requires elevated
   * privileges and is also often blocked.
   */

  def isReachable(timeout: Int): Boolean = {
    if (timeout < 0) {
      throw new IllegalArgumentException(
        "Argument 'timeout' in method 'isReachable' is negative"
      )
    } else {
      val s = new Socket()
      val echoPort = 7 // Port from Java spec, almost _always_ disbled.
      val isReachable =
        try {
          s.connect(new InetSocketAddress(this, echoPort), timeout)
          /* Most likely outcome: java.net.ConnectException: Connection refused
           * Could also be a TimeoutException. Let them bubble up.
           */
          true
        } finally {
          s.close()
        }
      isReachable
    }
  }

  // Not implemented: isReachable(NetworkInterface netif, int ttl, int timeout)

  def isSiteLocalAddress(): Boolean = false

  override def toString(): String = {
    val hostName =
      if (originalHost != null) originalHost
      else if (!lastLookupFailed) cachedHost
      else ""

    hostName + "/" + getHostAddress()
  }

}

object InetAddress {
  if (LinktimeInfo.isWindows) WinSocketApiOps.init()

  // cached host values are discarded after this amount of time (seconds)
  private val HostTimeout: Int =
    sys.props
      .get("networkaddress.cache.ttl")
      .map(_.toInt)
      .getOrElse(30)

  // failed lookups are retried after this amount of time (seconds)
  private val NegativeHostTimeout: Int =
    sys.props
      .get("networkaddress.cache.negative.ttl")
      .map(_.toInt)
      .getOrElse(10)

  private def apply(
      addrinfoP: Ptr[addrinfo],
      host: String,
      isNumeric: Boolean
  ): InetAddress = {
    /* if an address parses as numeric, some JVM implementations are said
     * to fill the host field in the resultant InetAddress with the
     * numeric representation.
     * The Scastie JVM and those used for Linux/macOS manual testing seem
     * to leave the host field blank/empty.
     */
    val effectiveHost = if (isNumeric) null else host
    SocketHelpers.sockaddrToInetAddress(addrinfoP.ai_addr, effectiveHost)

  }

  private def formatIn4Addr(pb: Ptr[Byte]): String = {
    // By contract, pb isInstanceOf[Ptr[in_addr]]
    val dstSize = INET_ADDRSTRLEN
    val dst = stackalloc[Byte](dstSize)

    val result = inet_ntop(AF_INET, pb, dst, dstSize.toUInt)

    if (result == null)
      throw new IOException(
        s"inet_ntop IPv4 failed,${LibcExt.strError()}"
      )

    fromCString(dst)
  }

  // Bionic's getaddrinfo accepts only four-part IPv4 literals. Java also
  // accepts one to three decimal parts, with the last filling the remaining
  // bytes (for example, 127.1 denotes 127.0.0.1).
  private def getByLegacyIPv4Name(host: String): Option[InetAddress] = {
    val parts = host.split("\\.", -1)
    if (parts.exists(_.exists(c => c < '0' || c > '9'))) None
    else {
      // Invalid numeric literals must not fall through to a DNS lookup.
      if (parts.length > 4 || parts.exists(p => p.isEmpty || p.length > 10))
        throw new UnknownHostException(host)
      var address = 0L
      var i = 0
      while (i < parts.length) {
        val value = parts(i).toLong
        val remainingBytes = if (i == parts.length - 1) 4 - i else 1
        if (value >= (1L << (remainingBytes * 8)))
          throw new UnknownHostException(host)
        address = (address << (remainingBytes * 8)) | value
        i += 1
      }
      Some(new Inet4Address(Array.tabulate(4) { i =>
        (address >>> ((3 - i) * 8)).toByte
      }))
    }
  }

  private[net] def getByNumericName(host: String): Option[InetAddress] =
    Zone.acquire { implicit z =>
      val hints = stackalloc[addrinfo]() // stackalloc clears its memory
      val addrinfo = stackalloc[Ptr[addrinfo]]()

      hints.ai_family = AF_UNSPEC
      hints.ai_socktype = SOCK_STREAM
      hints.ai_protocol = IPPROTO_TCP
      hints.ai_flags = AI_NUMERICHOST

      val gaiStatus = getaddrinfo(toCString(host), null, hints, addrinfo)

      if (gaiStatus != 0) {
        val mappedStatus = mapGaiStatus(gaiStatus)
        if (mappedStatus == EAI_NONAME) {
          val ifIndex = host.indexOf('%')
          val hasInterface = (ifIndex >= 0)
          if (!hasInterface) {
            if (LinktimeInfo.isAndroid) getByLegacyIPv4Name(host)
            else None
          } else {
            /* If execution gets here, we know that we are dealing with one
             * of a large number of corner cases where interface/scope
             * id suppplied us not valid for host supplied.
             * ScalaJVM reports some cases early, such as an unknown
             * non-numeric interface name, and some later, probably at the
             * point of use, such as an invalid numeric interface id.
             *
             * It is simply not economic to try to match the timing and
             * mesage of all those cases. They all boil down to the
             * interface being invalid.
             */
            throw new UnknownHostException(
              s"something rotten with host and/or interface: '${host}'"
            )
          }
        } else {
          val gaiMsg = SocketHelpers.getGaiErrorMessage(mappedStatus)
          throw new UnknownHostException(host + ": " + gaiMsg)
        }
      } else
        try {
          // should never happen, but check anyways
          java.util.Objects.requireNonNull(!addrinfo)

          /* At this point, there is at least one addrinfo. Use the first
           * one unconditionally because here is a vanishingly small chance
           * it will have an af_family other than AF_INET or AF_INET6. Other
           * protocols should caused getaddrinfo() to return EAI_NONAME.
           *
           * InetAddress() will catch the case of an af_family which is
           * neither IPv4 nor IPv6.
           */

          Some(InetAddress(!addrinfo, host, isNumeric = true))
        } finally {
          freeaddrinfo(!addrinfo)
        }
    }

  private def getByIPv6Literal(host: String): Option[InetAddress] =
    if (LinktimeInfo.isWindows) {
      if (host.indexOf('\u0000') >= 0)
        throw new UnknownHostException("NUL character not allowed in hostname")
      WindowsIPv6Literal.parse(host)
    } else None

  private def vetScopeText(host: String): Unit = { // callers have handled null
    // Fail on either numeric %-2 and non-numeric (text) %-abc
    val idx = host.indexOf("%-")
    if (idx >= 0) {
      val invalidIf = host.substring(idx + 1)
      throw new UnknownHostException(s"no such interface: ${invalidIf}")
    }
  }

  private def getByNonNumericName(host: String): InetAddress = Zone.acquire {
    implicit z =>
      /* Design Note:
       *   Host-to-ip-address translation is known to be fraught with
       *   complexity. The java.net API reflects the simplicity of 1995 or so.
       *
       *   This method makes the following simplifying assumptions.
       *   Viewed from a different light, one can also say that it has the
       *   following defects/bugs.
       *
       *   1) The hardware may have more than one interface, each having
       *      the same name but a different ip address. This method
       *      assumes that getaddrinfo() will sort out any address preference.
       *      That is probably a bad assumption. Successive calls to this
       *      method may return different addresses. InetAddress.getLocalHost()
       *      calls this method. In complex configurations, it may return
       *      astonishing results.
       *
       *   2) This method assumes that tcp and udp protocols resolve to
       *      the same address. This is the normal/usual case, but not
       *      required. By the Gell-Mann principle, it is bound to occur in
       *      the wild.
       */

      @tailrec
      def findFirstAcceptableAddrinfo(
          preference: Option[Boolean],
          ai: Ptr[addrinfo],
          fallback: Option[Ptr[addrinfo]]
      ): Option[Ptr[addrinfo]] = {
        /* To prevent circular dependencies, javalib is not supposed to use
         * the quite powerful Scala Collections library.
         *
         * Use tail recursion to avoid an even nastier while loop. Let
         * the Scala compiler do the work.
         */

        if (ai == null) {
          fallback
        } else {
          val aiNext = ai.ai_next.asInstanceOf[Ptr[addrinfo]]

          if (ai.ai_family == AF_INET) {
            if ((preference == None) || (preference.get == false)) {
              Some(ai)
            } else {
              findFirstAcceptableAddrinfo(
                preference,
                aiNext,
                if (fallback.isEmpty) Some(ai) else fallback
              )
            }
          } else if (ai.ai_family == AF_INET6) {
            if ((preference == None) || (preference.get == true)) {
              Some(ai)
            } else {
              findFirstAcceptableAddrinfo(
                preference,
                aiNext,
                if (fallback.isEmpty) Some(ai) else fallback
              )
            }
          } else { // skip AF_UNSPEC & other unknown families
            findFirstAcceptableAddrinfo(preference, aiNext, fallback)
          }
        }
      }

      vetScopeText(host)

      val hints = stackalloc[addrinfo]() // stackalloc clears its memory
      val addrinfo = stackalloc[Ptr[addrinfo]]()

      val preferIPv6Ai = SocketHelpers.getPreferIPv6Addresses()

      // Let hints.ai_socktype & hints.ai_protocol remain 0, indicating any.
      hints.ai_family = AF_UNSPEC
      if (preferIPv6Ai.getOrElse(false)) {
        hints.ai_flags |= (AI_V4MAPPED | AI_ADDRCONFIG)
      }

      val gaiStatus = getaddrinfo(toCString(host), null, hints, addrinfo)

      if (gaiStatus != 0) {
        val gaiMsg = SocketHelpers.getGaiErrorMessage(gaiStatus)
        throw new UnknownHostException(host + ": " + gaiMsg)
      } else
        try {
          findFirstAcceptableAddrinfo(preferIPv6Ai, !addrinfo, None) match {
            case None =>
              throw new UnknownHostException(s"${host}: Name does not resolve")
            case Some(ai) => InetAddress(ai, host, isNumeric = false)
          }
        } finally {
          freeaddrinfo(!addrinfo)
        }
  }

  /* Fully Qualified Domain Name which may or may not be the same as the
   * canonical name.
   */
  private def getFullyQualifiedDomainName(
      ipByteArray: Array[Byte]
  ): Option[String] = {
    /* MAXDNAME is the largest size of a Fully Qualified Domain Name.
     * It is defined in:
     *   https://github.com/openbsd/src/blob/master/include/arpa/nameser.h
     *
     * That URL says: "Define constants based on rfc883".
     * These are direct name (bind) server definitions.
     *
     * This is larger than the length of individual segments because there
     * can be multiple segments of 256. Two56.Two56.Two56.com
     *
     * On many BSD derived systems, this value is defined as (non-POSIX)
     * NI_MAXHOST.
     *   https://man7.org/linux/man-pages/man3/getnameinfo.3.html
     *
     * RFC 2181, section "Name syntax" states:
     *   The length of any one label is limited to between 1 and 63 octets.
     *   A full domain name is limited to 255 octets (including the
     *   separators).
     *
     * A CString needs one more space for its terminal NUL.
     *
     * Use the larger MAXDNAME here, the extra space is not _all_ that
     * expensive, and it is not used for long.
     */

    val MAXDNAME = 1025.toUInt /* maximum presentation domain name */

    def tailorSockaddr(ipBA: Array[Byte], addr: Ptr[sockaddr]): Unit = {
      val from = ipBA.at(0)

      // By contract the 'sockaddr' argument passed in is cleared/all_zeros.
      if (ipBA.length == 16) {
        val v6addr = addr.asInstanceOf[Ptr[sockaddr_in6]]
        /* No need to set other sin6 fields, particularly sin6_scope_id
         * and sin6_flowinfo. v6addr is later passed to getnameinfo() which
         * is likely to ignore, reject, or get confused by non-zero values
         * in those fields.
         */
        v6addr.sin6_family = AF_INET6.toUShort
        val dst = v6addr.sin6_addr.at1.at(0).asInstanceOf[Ptr[Byte]]
        memcpy(dst, from, 16.toUInt)
      } else if (ipBA.length == 4) {
        val v4addr = addr.asInstanceOf[Ptr[sockaddr_in]]
        v4addr.sin_family = AF_INET.toUShort
        v4addr.sin_addr = !(from.asInstanceOf[Ptr[in_addr]]) // Structure copy
      } else {
        throw new IOException(s"Invalid ipAddress length: ${ipBA.length}")
      }
    }

    def ipToHost(ipBA: Array[Byte]): Option[String] =
      Zone.acquire { implicit z =>
        // Reserve extra space for NUL terminator.
        val hostSize = MAXDNAME + 1.toUInt
        val host: Ptr[CChar] = alloc[CChar](hostSize)
        // will clear/zero all memory
        val addr = stackalloc[sockaddr_in6]().asInstanceOf[Ptr[sockaddr]]

        // By contract 'sockaddr' passed into tailor method is all zeros.
        tailorSockaddr(ipBA, addr)
        val status =
          getnameinfo(
            addr,
            if (ipBA.length == 16) sizeof[sockaddr_in6].toUInt
            else sizeof[sockaddr_in].toUInt,
            host,
            hostSize,
            null, // 'service' is not used; do not retrieve
            0.toUInt,
            0
          )

        if (status != 0) None
        else Some(fromCString(host))
      }

    ipToHost(ipByteArray)
  }

  private def hostToInetAddressArray(host: String): Array[InetAddress] =
    Zone.acquire { implicit z =>
      /* The JVM implementations in both the manual testing &
       * Continuous Integration environments have the "feature" of
       * not filling in the host field of an InetAddress if the name
       * is strictly numeric.
       *
       * See the getByName() method and those it calls for a discussion
       * about difficulties determining if a given string is a numeric
       * hostname or not.
       *
       * The "double getadderfo" here is unfortunate (expensive) but
       * handles corner cases. Room for improvement here.
       *
       * Host name should already be in name server cache, since the
       * caller of this code just looked it up and found it.
       */

      lazy val hostIsNumeric: Boolean = {
        val leadingCh = Character.toUpperCase(host(0))

        val lookupRequired =
          Character.isDigit(leadingCh) || "ABCDEF".contains(leadingCh)

        if (host.contains(":")) {
          true
        } else if (!lookupRequired) {
          false
        } else {
          InetAddress.getByNumericName(host).isDefined
        }
      }

      @tailrec
      def addAddresses(
          addIPv4: Boolean,
          addIPv6: Boolean,
          ai: Ptr[addrinfo],
          host: String,
          iaBuf: scala.collection.mutable.ArrayBuffer[InetAddress]
      ): Unit = {
        if (ai != null) {
          if ((ai.ai_family == AF_INET) && addIPv4) {
            iaBuf += InetAddress(ai, host, hostIsNumeric)
          } else if ((ai.ai_family == AF_INET6) && addIPv6) {
            iaBuf += InetAddress(ai, host, hostIsNumeric)
          }
          // else skip AF_UNSPEC & other unknown families

          val aiNext = ai.ai_next.asInstanceOf[Ptr[addrinfo]]
          addAddresses(addIPv4, addIPv6, aiNext, host, iaBuf)
        }
      }

      def fillAddressBuffer(
          preference: Option[Boolean],
          ai: Ptr[addrinfo],
          host: String,
          iaBuf: scala.collection.mutable.ArrayBuffer[InetAddress]
      ): Unit = {

        preference match {
          case None =>
            addAddresses(addIPv4 = true, addIPv6 = true, ai, host, iaBuf)

          case Some(preferIPv6) if (preferIPv6) => // AddIPv6 first, then IPv4
            addAddresses(addIPv4 = false, addIPv6 = true, ai, host, iaBuf)
            addAddresses(addIPv4 = true, addIPv6 = false, ai, host, iaBuf)

          case Some(_) => // AddIPv4 first, then IPv6
            addAddresses(addIPv4 = true, addIPv6 = false, ai, host, iaBuf)
            addAddresses(addIPv4 = false, addIPv6 = true, ai, host, iaBuf)
        }
      } // def fillAddressBuffer

      val retArray = scala.collection.mutable.ArrayBuffer[InetAddress]()

      val hints = stackalloc[addrinfo]()
      val ret = stackalloc[Ptr[addrinfo]]()

      hints.ai_family = AF_UNSPEC
      hints.ai_socktype = SOCK_STREAM // ignore SOCK_DGRAM only
      hints.ai_protocol = IPPROTO_TCP

      val gaiStatus = getaddrinfo(toCString(host), null, hints, ret)

      if (gaiStatus != 0) {
        val mappedStatus = mapGaiStatus(gaiStatus)
        if (mappedStatus != EAI_NONAME) {
          val gaiMsg = SocketHelpers.getGaiErrorMessage(mappedStatus)
          throw new UnknownHostException(host + ": " + gaiMsg)
        } else if (LinktimeInfo.isAndroid) {
          getByNumericName(host).foreach(retArray += _)
        }
      } else
        try {
          val preferIPv6 = SocketHelpers.getPreferIPv6Addresses()
          fillAddressBuffer(preferIPv6, !ret, host, retArray)
        } finally {
          freeaddrinfo(!ret)
        }

      retArray.toArray
    }

  private def isIPv4MappedAddress(pb: Ptr[Byte]): Boolean = {
    val ptrInt = pb.asInstanceOf[Ptr[Int]]
    val ptrLong = pb.asInstanceOf[Ptr[Long]]
    (ptrInt(2) == 0xffff0000) && (ptrLong(0) == 0x0L)
  }

  private def mapGaiStatus(gaiStatus: Int): Int = {
    /* This is where some arcane Operating System specific behavior
     * comes to puddle and pool. This method is not for small children
     * or maintainers with good taste & practice.
     *
     * EAI_NODATA was removed from RFC3493 "Basic Socket Interface Extensions
     * for IPv6" in February 2003. EAI_NONAME was introduced and is the
     * contemporary idiom. Although it is remove (i.e. well past deprecated),
     * EAI_NODATA can be returned by Linux & macOS in some poorly defined
     * circumstances.
     *
     * The magic integer values for glibc, Bionic & macOS are hardcoded
     * because they are extremely unlikely to change after all this time.
     *
     * For consistency of the reported message, map EAI_NODATA to EAI_NONAME.
     * Both will return "UnknownHostException".
     */

    // EAI_NODATA was removed from FreeBSD a decade or more ago.
    val EAI_NODATA =
      if (LinktimeInfo.isAndroid || isApple) 7
      else if (isLinux) -5
      else Integer.MAX_VALUE // placeholder, will never match

    if (gaiStatus == EAI_NONAME) gaiStatus
    else if (gaiStatus == EAI_NODATA) EAI_NONAME
    else gaiStatus
  }

  def getAllByName(host: String): Array[InetAddress] = {
    if ((host == null) || (host.length == 0)) {
      /* The obvious recursive call to getAllByName("localhost") does not
       * work here.
       *
       * ScalaJVM, on both Linux & macOS, returns a 1 element array
       * with the host field filled in. The InetAddress type and address
       * field are controlled by the System property
       * "java.net.preferIPv6Addresses"
       */

      val lbBytes = SocketHelpers.getLoopbackAddress().getAddress()

      // use a subclass so that isLoopback method is effective & truthful.
      val ia = if (lbBytes.length == 4) {
        new Inet4Address(lbBytes, "localhost")
      } else {
        Inet6Address(lbBytes, "localhost")
      }
      Array[InetAddress](ia)
    } else {
      vetScopeText(host)

      val ips = getByIPv6Literal(host) match {
        case Some(addr) => Array[InetAddress](addr)
        case None       => InetAddress.hostToInetAddressArray(host)
      }
      if (ips.isEmpty) {
        throw new UnknownHostException(host + ": Name or service not known")
      }
      ips
    }
  }

  def getByAddress(addr: Array[Byte]): InetAddress =
    getByAddress(null, addr)

  def getByAddress(host: String, addr: Array[Byte]): InetAddress = {
    /* Java 8 spec say adddress must be 4 or 16 bytes long, so no IPv6
     * scope_id complexity required here.
     */
    if (addr.length == 4) {
      new Inet4Address(addr.clone, host)
    } else if (addr.length == 16) {
      Inet6Address(addr.clone, host)
    } else {
      throw new UnknownHostException(
        s"addr is of illegal length: ${addr.length}"
      )
    }
  }

  def getByName(host: String): InetAddress = {
    /* Design Note:
     *     A long comment because someone is going to have to maintain this
     * and will appreciate the clues. 18 lines of comments for 3 lines of code.
     *
     * The double lookup below, first to check if the host is a numeric
     * IPv4 or IPv6 address and then to look the host up as a non-numeric
     * name, may look somewhere between passing strange and straight out
     * dumb.
     *
     * It is because ScalaJVM creates the InetAddress with a null host name
     * if the host resolves as numeric.  If the host resolves to non-numeric
     * then the InetAddress is created using that String.
     *
     * There is no good way to test after a single omnibus lookup to tell
     * if the host resolved as numeric or non-numeric.  inet_pton() for
     * IPv4 addresses requires full dotted decimal: ddd.ddd.ddd.ddd.
     * ScalaJVM parses and passes some more obscure but valid IPv4 addresses.
     * There have long been test cases in InetAddressTest.scala for such.
     *
     * The less preferred inet_aton() handles these obscure cases but
     * misses more modern usages. inet_aton() is not POSIX, so it's portability
     * is an issue.
     *
     * Hence, the double lookup. Better solutions are welcome.
     */

    if (host == null || host.length == 0) {
      getLoopbackAddress()
    } else {
      InetAddress
        .getByIPv6Literal(host)
        .orElse(InetAddress.getByNumericName(host))
        .getOrElse(InetAddress.getByNonNumericName(host))
    }
  }

  def getLocalHost(): InetAddress = {
    val MAXHOSTNAMELEN = 256.toUInt // SUSv2 255 + 1 for terminal NUL
    val hostName = stackalloc[Byte](MAXHOSTNAMELEN)

    val ghnStatus = unistd.gethostname(hostName, MAXHOSTNAMELEN);
    if (ghnStatus != 0) {
      throw new UnknownHostException(LibcExt.strError())
    } else {
      try {
        /* OS library routine should have NUL terminated 'hostName'.
         * If not, hostName(MAXHOSTNAMELEN) should be NUL from stackalloc.
         */
        InetAddress.getByName(fromCString(hostName))
      } catch {
        /* Issue 2530:
         *   At this point, no translation from hostName to an IP address
         *   has been found by searching the 4 combinations of the 2x2 matrix:
         *   IPv4/IPv6 by TCP/UDP.
         *
         *   Java 8 does not throw in this situation, it appears to fall back
         *   to creating an InetAddress using the hostname and the IPv4
         *   loopback address 127.0.0.1.  Be robust and do the same here.
         */
        case e: UnknownHostException => SocketHelpers.loopbackIPv4
      }
    }
  }

  def getLoopbackAddress(): InetAddress = SocketHelpers.getLoopbackAddress()

}
