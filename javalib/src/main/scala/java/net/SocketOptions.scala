package java.net

trait SocketOptions {

  def getOption(optID: Int): Object
  def setOption(optID: Int, value: Object): Unit

}

/* Values from the Java SE "Constant Field Values" page: code compiled against
 * the JDK inlines them, so they must match.
 */
object SocketOptions {
  final val IP_MULTICAST_IF = 16
  final val IP_MULTICAST_IF2 = 31
  final val IP_MULTICAST_LOOP = 18
  final val IP_TOS = 3
  final val SO_BINDADDR = 15
  final val SO_BROADCAST = 32
  final val SO_KEEPALIVE = 8
  final val SO_LINGER = 128
  final val SO_OOBINLINE = 4099
  final val SO_RCVBUF = 4098
  final val SO_REUSEADDR = 4
  final val SO_REUSEPORT = 14
  final val SO_SNDBUF = 4097
  final val SO_TIMEOUT = 4102
  final val TCP_NODELAY = 1
}
