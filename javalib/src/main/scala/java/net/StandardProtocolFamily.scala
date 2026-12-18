package java.net

import java.util.Objects

final class StandardProtocolFamily private (name: String, ordinal: Int)
    extends _Enum[StandardProtocolFamily](name, ordinal)
    with ProtocolFamily

object StandardProtocolFamily {
  final val INET = new StandardProtocolFamily("INET", 0)
  final val INET6 = new StandardProtocolFamily("INET6", 1)

  /** @since JDK 16 */
  final val UNIX = new StandardProtocolFamily("UNIX", 2)

  private val _values = Array(INET, INET6, UNIX)

  def values(): Array[StandardProtocolFamily] = _values.clone()

  def valueOf(name: String): StandardProtocolFamily = {
    Objects.requireNonNull(name, "Name is null")
    _values.find(_.name() == name).getOrElse {
      throw new IllegalArgumentException(
        "No enum constant java.net.StandardProtocolFamily." + name
      )
    }
  }
}
