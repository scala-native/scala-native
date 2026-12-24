package scala.scalanative
package posix

import scala.scalanative.posix.sys.types
import scala.scalanative.unsafe._

/** POSIX string.h for Scala
 *
 *  The Open Group Base Specifications
 *  [[https://pubs.opengroup.org/onlinepubs/9799919799 Issue 8, 2024]] edition.
 *
 *  A method with a CX comment indicates it is a POSIX extension to the ISO/IEEE
 *  C standard.
 *
 *  A method with an XSI comment indicates it is defined in extended POSIX
 *  X/Open System Interfaces, not base POSIX.
 */

@extern object string extends string

@extern trait string extends libc.string {
  /* NULL is required by the POSIX standard but is not directly implemented
   * here. It is implemented in posix/stddef.scala.
   */

  type size_t = types.size_t

  /** CX */
  type locale_t = locale.locale_t

  /** XSI */
  def memccpy(dest: CVoidPtr, src: CVoidPtr, c: CInt, n: size_t): CVoidPtr =
    extern

  /** CX - The Open Group Base Specifications Issue 8 */
  def memmem(
      haystack: CVoidPtr,
      haystacklen: size_t,
      needle: CVoidPtr,
      needlelen: size_t
  ): CVoidPtr = extern

  /** CX */
  def stpcpy(dest: CString, src: CString): CString = extern

  /** CX */
  def stpncpy(dest: CString, src: CString, n: size_t): CString = extern

  /** CX */
  def strcoll_l(s1: CString, s2: CString, locale: locale_t): CInt = extern

  /** CX */
  def strdup(s: CString): CString = extern

  /** CX */
  def strerror_l(errnum: CInt, locale: locale_t): CString = extern

  /* glibc exports the GNU strerror_r, which returns a char pointer and
   * need not fill buf, under the plain symbol name. Bridge through C to
   * reach the POSIX variant everywhere.
   */
  /** CX */
  @name("scalanative_strerror_r")
  @define("__SCALANATIVE_POSIX_STRING")
  def strerror_r(errnum: CInt, buf: CString, buflen: size_t): CInt = extern

  @deprecated(
    "Binary compatibility: code compiled against 0.5.14 links to this extern name.",
    "0.5.15"
  )
  @name("strerror_r")
  private[posix] def _strerror_r(
      errnum: CInt,
      buf: CString,
      buflen: size_t
  ): CInt =
    externRedirect(strerror_r(errnum, buf, buflen))

  /** CX - The Open Group Base Specifications Issue 8 */
  def strlcat(dst: CString, src: CString, dstsize: size_t): size_t = extern

  /** CX - The Open Group Base Specifications Issue 8 */
  def strlcpy(dst: CString, src: CString, dstsize: size_t): size_t = extern

  /** CX */
  def strndup(s: CString, n: size_t): CString = extern

  /** CX */
  def strnlen(s: CString, n: size_t): size_t = extern

  /** CX */
  def strsignal(signum: CInt): CString = extern

  /** CX */
  def strtok_r(str: CString, delim: CString, saveptr: Ptr[CString]): CString =
    extern

  /** CX */
  def strxfrm_l(
      dest: CString,
      src: CString,
      n: size_t,
      locale: locale_t
  ): size_t = extern

}
