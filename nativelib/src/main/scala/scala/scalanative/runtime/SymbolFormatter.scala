package scala.scalanative.runtime

import scala.scalanative.runtime.ffi._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object SymbolFormatter {

  private final val EOF: Char = (-1).toChar

  /* Async-signal-safe stack trace symbol formatter function.
   * Uses only async-signal-safe methods to allow use in a signal handler.
   */
  def asyncSafeFromSymbol(
      sym: CString,
      classNameOut: CString,
      methodNameOut: CString,
      fileNameOut: CString, // unused, kept for binary compatibility
      lineOut: Ptr[Int] // unused, kept for binary compatibility
  ): Unit = fromSymbol(sym, classNameOut, methodNameOut, Int.MaxValue)

  /** Names longer than `nameCapacity - 1` bytes are truncated. */
  private[runtime] def fromSymbol(
      sym: CString,
      classNameOut: CString,
      methodNameOut: CString,
      nameCapacity: Int
  ): Unit = {

    val len = strlen(sym)
    var pos = 0
    classNameOut(0) = 0.toByte
    methodNameOut(0) = 0.toByte

    def readScalaNativeMangled(): Boolean = {
      val start = pos
      if (read() != '_') {
        pos = start
        return false
      }
      if (at(pos) == '_')
        read() // Additional underscore in decorated linkage names
      if (read() != 'S') {
        pos = start
        return false
      }
      readGlobal()
    }

    // Ordinary, decorated (__S) and legacy (S) Scala Native symbols
    def readSymbol(): Boolean =
      readScalaNativeMangled() || {
        pos = 0
        read() == 'S' && readGlobal()
      }

    def readGlobal(): Boolean = read() match {
      case 'M' => readIdent(classNameOut) && readSig()
      case _   => false
    }

    def readSig(): Boolean = read() match {
      case 'R' =>
        strcpy(methodNameOut, c"<init>")
        true
      case 'D' | 'P' | 'C' | 'G' =>
        readIdent(methodNameOut)
      case 'K' =>
        readSig()
      case _ =>
        false
    }

    def readIdent(output: CString): Boolean = {
      val n = readNumber()
      (n > 0 && inBounds(pos) && inBounds(pos + n)) && {
        val copied = n.min(nameCapacity - 1)
        strncpy(output, sym + pos, Intrinsics.castIntToRawSize(copied))
        output(copied) = 0.toByte
        pos += n
        true
      }
    }

    def readNumber(): Int = {
      val start = pos
      var number = 0
      while ('0' <= at(pos) && at(pos) <= '9') {
        number = number * 10 + (at(pos) - '0').toInt
        pos += 1
      }
      if (start == pos) {
        -1
      } else {
        number
      }
    }

    def read(): Char = {
      if (inBounds(pos)) {
        val res = sym(pos).toChar
        pos += 1
        res
      } else {
        EOF
      }
    }

    def at(pos: Int): Char = {
      if (inBounds(pos)) {
        sym(pos).toChar
      } else {
        EOF
      }
    }

    def inBounds(pos: Int) =
      pos >= 0 && pos < len.toLong

    if (!readSymbol()) {
      strcpy(classNameOut, c"<none>")
      val copied = len.toInt.min(nameCapacity - 1)
      strncpy(methodNameOut, sym, Intrinsics.castIntToRawSize(copied))
      methodNameOut(copied) = 0.toByte
    }
  }
}
