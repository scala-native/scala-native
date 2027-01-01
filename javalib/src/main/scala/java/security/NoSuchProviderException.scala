package java.security

// Ported from Apache Harmony

class NoSuchProviderException(msg: String)
    extends GeneralSecurityException(msg) {
  def this() = this(null)
}
