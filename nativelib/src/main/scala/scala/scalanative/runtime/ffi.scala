package scala.scalanative
package runtime

import scalanative.unsafe._

// Minimal bindings for the subset of libc/Posix/WindowsAPI used by the nativelib.
// This is done purely to avoid circular dependency between clib
// and nativelib. The actual bindings should go to clib namespace.
@extern
object ffi {
  def malloc(size: CSize): RawPtr = extern
  def malloc(size: RawSize): RawPtr = extern
  def realloc(ptr: RawPtr, size: RawSize): RawPtr = extern
  def calloc(elems: RawSize, size: RawSize): RawPtr = extern
  def free(ptr: RawPtr): Unit = extern
  def free(ptr: CVoidPtr): Unit = extern
  def strlen(str: CString): CSize = extern
  def strchr(str: CString, ch: CInt): CString = extern
  def strrchr(str: CString, ch: CInt): CString = extern
  def wcslen(str: CWideString): CSize = extern
  def strncpy(dest: CString, src: CString, count: RawSize): CString = extern
  def strcpy(dest: CString, src: CString): CString = extern
  def strncmp(lhs: CString, rhs: CString, count: RawSize): CInt = extern
  def strcat(dest: CString, src: CString): CString = extern
  def memcpy(dst: CVoidPtr, src: CVoidPtr, count: CSize): RawPtr = extern
  def memcpy(dst: RawPtr, src: RawPtr, count: RawSize): RawPtr = extern
  def memcmp(lhs: RawPtr, rhs: RawPtr, count: RawSize): CInt = extern
  def memset(dest: RawPtr, ch: CInt, count: RawSize): RawPtr = extern
  def memset(dest: CVoidPtr, ch: CInt, count: CSize): RawPtr = extern
  def memmove(dest: RawPtr, src: RawPtr, count: RawSize): RawPtr = extern
  def remove(fname: CString): CInt = extern
  def atexit(func: CFuncPtr0[Unit]): CInt = extern
  @blocking def printf(format: CString, vargs: Any*): CInt = extern
}
