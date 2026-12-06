package java.lang

/** Orders environment variable names the way Windows compares them:
 *  char-by-char after upper-casing each UTF-16 unit, independent of the
 *  default locale.
 */
private[java] object WindowsEnvNameOrder
    extends java.util.Comparator[String] {
  def compare(a: String, b: String): Int = {
    val n = Math.min(a.length, b.length)
    var i = 0
    while (i < n) {
      val ca = Character.toUpperCase(a.charAt(i))
      val cb = Character.toUpperCase(b.charAt(i))
      if (ca != cb) return ca - cb
      i += 1
    }
    a.length - b.length
  }
}
