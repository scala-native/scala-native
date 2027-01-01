package java.security

// Ported from Apache Harmony

class DigestException(msg: String, cause: Throwable)
    extends GeneralSecurityException(msg, cause) {
  def this() = this(null, null)
  def this(msg: String) = this(msg, null)
  def this(cause: Throwable) =
    this(if (cause == null) null else cause.toString(), cause)
}
