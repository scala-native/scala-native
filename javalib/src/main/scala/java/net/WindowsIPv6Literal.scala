package java.net

// On Windows getaddrinfo() accepts only numeric scope ids
private[net] object WindowsIPv6Literal {

  /** The address given by an IPv6 literal, or None if host is not one. */
  def parse(host: String): Option[InetAddress] = {
    val bracketed = host.startsWith("[")
    if (!bracketed && host.indexOf(':') < 0) None
    else {
      def invalid() =
        throw new UnknownHostException(s"$host: invalid IPv6 address literal")

      if (bracketed && !host.endsWith("]")) invalid()
      val literal = if (bracketed) host.substring(1, host.length - 1) else host
      if (!URL.isIPv6Literal(literal)) invalid()

      val scopeStart = literal.indexOf('%')
      val address =
        if (scopeStart < 0) literal else literal.substring(0, scopeStart)
      InetAddress.getByNumericName(address) match {
        case Some(addr) if scopeStart < 0 => Some(addr)
        case Some(addr: Inet6Address)     =>
          Some(withScope(addr, literal.substring(scopeStart + 1)))
        case _ => invalid() // IPv4-mapped addresses have no scope
      }
    }
  }

  private def withScope(addr: Inet6Address, scope: String): Inet6Address = {
    val scopeId =
      if (!scope.forall(c => c >= '0' && c <= '9')) -1
      else
        try Integer.parseInt(scope)
        catch { case _: NumberFormatException => -1 }

    if (scopeId >= 0)
      Inet6Address.getByAddress(null, addr.getAddress(), scopeId)
    else {
      val netIf = NetworkInterface.getByName(scope)
      if (netIf == null)
        throw new UnknownHostException(s"no such interface $scope")
      Inet6Address.getByAddress(null, addr.getAddress(), netIf)
    }
  }
}
