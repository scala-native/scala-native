package scala.scalanative
package codegen

/** How the toolchain builds `java.lang.String` values: string literals in Lower
 *  and virtual strings in interflow must agree with javalib's String.
 */
private[scalanative] object JavaStrings {

  // Values of java.lang.String.coder
  final val Latin1: Byte = 0
  final val UTF16: Byte = 1

  /** Whether `s` is stored with one byte per char (all chars <= 0xFF). */
  def isLatin1(s: String): Boolean = {
    var i = 0
    while (i < s.length && s.charAt(i) <= 0xff) i += 1
    i == s.length
  }

  def coder(s: String): Byte = if (isLatin1(s)) Latin1 else UTF16

  /** java.lang.String.hashCode: update both together. */
  def hashCode(s: String): Int = {
    var hash = 0
    var i = 0
    while (i < s.length) {
      hash = s.charAt(i) + ((hash << 5) - hash)
      i += 1
    }
    hash
  }
}
