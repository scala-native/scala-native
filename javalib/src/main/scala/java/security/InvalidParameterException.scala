package java.security

// Ported from Apache Harmony

class InvalidParameterException(msg: String)
    extends IllegalArgumentException(msg) {
  def this() = this(null)
}
