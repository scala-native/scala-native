/*                     __                                               *\
 **     ________ ___   / /  ___      __ ____  Scala.js API               **
 **    / __/ __// _ | / /  / _ | __ / // __/  (c) 2013, LAMP/EPFL        **
 **  __\ \/ /__/ __ |/ /__/ __ |/_// /_\ \    http://scala-lang.org/     **
 ** /____/\___/_/ |_/____/_/ | |__/ /____/                               **
 **                          |/____/                                     **
\*                                                                      */

package niocharset

import java.nio._
import java.nio.charset._

import scala.annotation.tailrec

import scala.scalanative.unsafe.{Ptr, UnsafeRichArray}

private[niocharset] object UTF_8
    extends Charset("UTF-8", Array("UTF8", "unicode-1-1-utf-8")) {

  import java.lang.Character._

  def contains(that: Charset): Boolean = true

  def newDecoder(): CharsetDecoder = new Decoder
  def newEncoder(): CharsetEncoder = new Encoder

  private class Decoder extends CharsetDecoder(UTF_8, 1.0f, 1.0f) {
    @inline private def decodeAscii(
        input: Ptr[Byte],
        output: Ptr[Char],
        limit: Int
    ): Int = {
      var i = 0
      if (ByteOrder.nativeOrder() eq ByteOrder.LITTLE_ENDIAN) {
        // Align input pointer to an 8-byte boundary for strictly-aligned Ptr[Long] loads.
        while (i < limit && ((input + i).toLong & 7L) != 0L) {
          val byte = input(i)
          if (byte < 0) return i
          output(i) = byte.toChar
          i += 1
        }
        val wordLimit = limit - 7
        while (i < wordLimit) {
          val word = !(input + i).asInstanceOf[Ptr[Long]]
          if ((word & 0x8080808080808080L) != 0L) {
            while (i < limit) {
              val byte = input(i)
              if (byte < 0) return i
              output(i) = byte.toChar
              i += 1
            }
            return i
          }
          output(i) = (word & 0xffL).toChar
          output(i + 1) = ((word >>> 8) & 0xffL).toChar
          output(i + 2) = ((word >>> 16) & 0xffL).toChar
          output(i + 3) = ((word >>> 24) & 0xffL).toChar
          output(i + 4) = ((word >>> 32) & 0xffL).toChar
          output(i + 5) = ((word >>> 40) & 0xffL).toChar
          output(i + 6) = ((word >>> 48) & 0xffL).toChar
          output(i + 7) = ((word >>> 56) & 0xffL).toChar
          i += 8
        }
      }
      while (i < limit) {
        val byte = input(i)
        if (byte < 0) return i
        output(i) = byte.toChar
        i += 1
      }
      i
    }

    def decodeLoop(in: ByteBuffer, out: CharBuffer): CoderResult = {
      val inPtr =
        if (in.hasPointer()) in.pointer()
        else if (in.hasArray() && in.arrayOffset() < in.array().size)
          in.array().at(in.arrayOffset())
        else null
      val inStart = in.position()
      val inEnd = in.limit()

      val outArray = if (out.hasArray()) out.array() else null
      val outOffset = if (out.hasArray()) out.arrayOffset() else 0
      val outStart = out.position() + outOffset
      val outEnd = out.limit() + outOffset

      @inline
      def readByte(pos: Int): Int =
        (if (inPtr != null) inPtr(pos) else in.get(pos)) & 0xff

      @inline
      def writeChar(pos: Int, value: Char): Unit = {
        if (outArray != null) outArray(pos) = value
        else out.put(pos, value)
      }

      @inline
      @tailrec
      def loop(inPos: Int, outPos: Int): CoderResult = {
        @inline
        def finish(result: CoderResult): CoderResult = {
          in.position(inPos)
          out.position(outPos - outOffset)
          result
        }

        if (inPos == inEnd) return finish(CoderResult.UNDERFLOW)

        val first = readByte(inPos)
        if (first < 0x80) {
          if (outPos == outEnd) finish(CoderResult.OVERFLOW)
          else {
            writeChar(outPos, first.toChar)
            loop(inPos + 1, outPos + 1)
          }
        } else {
          if (first < 0xc2 || first > 0xf4)
            return finish(CoderResult.malformedForLength(1))

          val remaining = inEnd - inPos
          if (remaining < 2) return finish(CoderResult.UNDERFLOW)
          val second = readByte(inPos + 1)
          if (isInvalidNextByte(second))
            return finish(CoderResult.malformedForLength(1))

          if (first < 0xe0) {
            if (outPos == outEnd) finish(CoderResult.OVERFLOW)
            else {
              writeChar(
                outPos,
                (((first & 0x1f) << 6) | (second & 0x3f)).toChar
              )
              loop(inPos + 2, outPos + 1)
            }
          } else {
            // Reject invalid prefixes even if the rest of the sequence is missing.
            if ((first == 0xe0 && second < 0xa0) ||
                (first == 0xf0 && second < 0x90) ||
                (first == 0xf4 && second > 0x8f))
              return finish(CoderResult.malformedForLength(1))

            if (remaining < 3) return finish(CoderResult.UNDERFLOW)
            val third = readByte(inPos + 2)
            if (isInvalidNextByte(third))
              return finish(CoderResult.malformedForLength(2))

            val suffix = ((second & 0x3f) << 6) | (third & 0x3f)
            if (first < 0xf0) {
              val codePoint = ((first & 0xf) << 12) | suffix
              if (codePoint >= MIN_SURROGATE && codePoint <= MAX_SURROGATE)
                finish(CoderResult.malformedForLength(3))
              else if (outPos == outEnd) finish(CoderResult.OVERFLOW)
              else {
                writeChar(outPos, codePoint.toChar)
                loop(inPos + 3, outPos + 1)
              }
            } else {
              if (remaining < 4) return finish(CoderResult.UNDERFLOW)
              val fourth = readByte(inPos + 3)
              if (isInvalidNextByte(fourth))
                return finish(CoderResult.malformedForLength(3))

              if (outEnd - outPos < 2) finish(CoderResult.OVERFLOW)
              else {
                val codePoint =
                  ((first & 0x7) << 18) | (suffix << 6) | (fourth & 0x3f)
                writeChar(outPos, highSurrogate(codePoint))
                writeChar(outPos + 1, lowSurrogate(codePoint))
                loop(inPos + 4, outPos + 2)
              }
            }
          }
        }
      }

      val limit = Math.min(inEnd - inStart, outEnd - outStart)
      // Check once per decodeLoop call. Short ASCII runs between multibyte
      // sequences would otherwise pay the setup cost on every run.
      val copied =
        if (inPtr != null && outArray != null && limit > 0)
          decodeAscii(inPtr + inStart, outArray.at(outStart), limit)
        else 0
      loop(inStart + copied, outStart + copied)
    }

    @inline private def isInvalidNextByte(b: Int): Boolean =
      (b & 0xc0) != 0x80
  }

  private class Encoder extends CharsetEncoder(UTF_8, 1.1f, 3.0f) {
    def encodeLoop(in: CharBuffer, out: ByteBuffer): CoderResult = {
      if (in.hasArray() && out.hasArray()) {
        encodeLoopArray(in, out)
      } else
        encodeLoopNoArray(in, out)
    }

    private def encodeLoopArray(
        in: CharBuffer,
        out: ByteBuffer
    ): CoderResult = {
      val inArray = in.array()
      val inOffset = in.arrayOffset()
      val inStart = in.position() + inOffset
      val inEnd = in.limit() + inOffset

      val outArray = out.array()
      val outOffset = out.arrayOffset()
      val outStart = out.position() + outOffset
      val outEnd = out.limit() + outOffset

      @inline
      @tailrec
      def loop(inPos: Int, outPos: Int): CoderResult = {
        @inline
        def finalize(result: CoderResult): CoderResult = {
          in.position(inPos - inOffset)
          out.position(outPos - outOffset)
          result
        }

        if (inPos == inEnd) {
          finalize(CoderResult.UNDERFLOW)
        } else {
          val c1 = inArray(inPos)

          if (c1 < 0x80) {
            // Encoding in one byte
            if (outPos == outEnd)
              finalize(CoderResult.OVERFLOW)
            else {
              outArray(outPos) = c1.toByte
              loop(inPos + 1, outPos + 1)
            }
          } else if (c1 < 0x800) {
            // Encoding in 2 bytes (by construction, not a surrogate)
            if (outPos + 2 > outEnd)
              finalize(CoderResult.OVERFLOW)
            else {
              outArray(outPos) = ((c1 >> 6) | 0xc0).toByte
              outArray(outPos + 1) = ((c1 & 0x3f) | 0x80).toByte
              loop(inPos + 1, outPos + 2)
            }
          } else if (!isSurrogate(c1)) {
            // Not a surrogate, encoding in 3 bytes
            if (outPos + 3 > outEnd)
              finalize(CoderResult.OVERFLOW)
            else {
              outArray(outPos) = ((c1 >> 12) | 0xe0).toByte
              outArray(outPos + 1) = (((c1 >> 6) & 0x3f) | 0x80).toByte
              outArray(outPos + 2) = ((c1 & 0x3f) | 0x80).toByte
              loop(inPos + 1, outPos + 3)
            }
          } else if (isHighSurrogate(c1)) {
            // Should have a low surrogate that follows
            if (inPos + 1 == inEnd)
              finalize(CoderResult.UNDERFLOW)
            else {
              val c2 = inArray(inPos + 1)
              if (!isLowSurrogate(c2)) {
                finalize(CoderResult.malformedForLength(1))
              } else {
                // Surrogate pair, encoding in 4 bytes
                if (outPos + 4 > outEnd)
                  finalize(CoderResult.OVERFLOW)
                else {
                  val cp = toCodePoint(c1, c2)
                  outArray(outPos) = ((cp >> 18) | 0xf0).toByte
                  outArray(outPos + 1) = (((cp >> 12) & 0x3f) | 0x80).toByte
                  outArray(outPos + 2) = (((cp >> 6) & 0x3f) | 0x80).toByte
                  outArray(outPos + 3) = ((cp & 0x3f) | 0x80).toByte
                  loop(inPos + 2, outPos + 4)
                }
              }
            }
          } else {
            finalize(CoderResult.malformedForLength(1))
          }
        }
      }

      loop(inStart, outStart)
    }

    private def encodeLoopNoArray(
        in: CharBuffer,
        out: ByteBuffer
    ): CoderResult = {
      @inline
      @tailrec
      def loop(): CoderResult = {
        @inline
        def finalize(read: Int, result: CoderResult): CoderResult = {
          in.position(in.position() - read)
          result
        }

        if (!in.hasRemaining()) {
          CoderResult.UNDERFLOW
        } else {
          val c1 = in.get()

          if (c1 < 0x80) {
            // Encoding in one byte
            if (!out.hasRemaining())
              finalize(1, CoderResult.OVERFLOW)
            else {
              out.put(c1.toByte)
              loop()
            }
          } else if (c1 < 0x800) {
            // Encoding in 2 bytes (by construction, not a surrogate)
            if (out.remaining() < 2)
              finalize(1, CoderResult.OVERFLOW)
            else {
              out.put(((c1 >> 6) | 0xc0).toByte)
              out.put(((c1 & 0x3f) | 0x80).toByte)
              loop()
            }
          } else if (!isSurrogate(c1)) {
            // Not a surrogate, encoding in 3 bytes
            if (out.remaining() < 3)
              finalize(1, CoderResult.OVERFLOW)
            else {
              out.put(((c1 >> 12) | 0xe0).toByte)
              out.put((((c1 >> 6) & 0x3f) | 0x80).toByte)
              out.put(((c1 & 0x3f) | 0x80).toByte)
              loop()
            }
          } else if (isHighSurrogate(c1)) {
            // Should have a low surrogate that follows
            if (!in.hasRemaining())
              finalize(1, CoderResult.UNDERFLOW)
            else {
              val c2 = in.get()
              if (!isLowSurrogate(c2)) {
                finalize(2, CoderResult.malformedForLength(1))
              } else {
                // Surrogate pair, encoding in 4 bytes
                if (out.remaining() < 4)
                  finalize(2, CoderResult.OVERFLOW)
                else {
                  val cp = toCodePoint(c1, c2)
                  out.put(((cp >> 18) | 0xf0).toByte)
                  out.put((((cp >> 12) & 0x3f) | 0x80).toByte)
                  out.put((((cp >> 6) & 0x3f) | 0x80).toByte)
                  out.put(((cp & 0x3f) | 0x80).toByte)
                  loop()
                }
              }
            }
          } else {
            finalize(1, CoderResult.malformedForLength(1))
          }
        }
      }

      loop()
    }
  }

  private final val SurrogateMask = 0xf800 // 11111 0 00  00000000
  private final val SurrogateID = 0xd800 // 11011 0 00  00000000

  @inline private def isSurrogate(c: Char): Boolean =
    (c & SurrogateMask) == SurrogateID
}
