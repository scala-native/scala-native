package runtime

import java.lang.StringBuilder
import java.nio.charset.StandardCharsets.{ISO_8859_1, UTF_8}
import java.util.concurrent.TimeUnit
import java.util as ju

import scala.compiletime.uninitialized

import microbench.*

/** Operations of strings, builders and arrays that go over many elements at
 *  once: conversions between encodings, searches of a char and comparisons.
 *  Searches differ by where the match is: `Near` is the fourth element in the
 *  direction of the search, `Miss` reads all of them.
 */
@State(Scope.Thread)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
class StringBulk:
  @Param(Array("4", "8", "16", "32", "64", "256", "4096", "65536"))
  var length: Int = 0

  private var ascii, latin1, utf16, cjk: String = uninitialized
  private var asciiCopy, utf16Copy, asciiAsUtf16: String = uninitialized
  private var asciiNear, utf16Near, utf16End: String = uninitialized
  private var asciiLastNear, utf16LastNear: String = uninitialized
  private var asciiUtf8, latin1Utf8, utf16Utf8: Array[Byte] = uninitialized
  private var asciiChars, utf16Chars, utf16CharsCopy, mostlyAsciiChars,
      buffer: Array[Char] = uninitialized
  private var asciiBuilder, utf16Builder: StringBuilder = uninitialized
  private var ints, intsCopy, intsNear: Array[Int] = uninitialized
  private var asciiUtf8Copy: Array[Byte] = uninitialized

  private def string(f: Int => Int): String =
    String(Array.tabulate(length)(f(_).toChar))

  private def changed(s: String, index: Int): String =
    val chars = s.toCharArray
    chars(index) = 'X'
    String(chars)

  @Setup(Level.Trial) def prepare(): Unit =
    val last = length - 1
    def letter(i: Int) = 'a' + i % 25
    ascii = string(letter)
    latin1 = string(i => if i % 8 == 3 then 0xe9 else letter(i))
    utf16 = string(0x430 + _ % 30)
    cjk = string(i => if i % 5 == 4 then ' ' else 0x4e00 + i % 100)
    asciiCopy = String(ascii.toCharArray)
    utf16Copy = String(utf16.toCharArray)
    asciiAsUtf16 = ("\u0430" + ascii).substring(1)
    asciiNear = changed(ascii, 3)
    utf16Near = changed(utf16, 3)
    utf16End = changed(utf16, last)
    asciiLastNear = changed(ascii, last - 3)
    utf16LastNear = changed(utf16, last - 3)
    asciiUtf8 = ascii.getBytes(UTF_8)
    asciiUtf8Copy = asciiUtf8.clone()
    latin1Utf8 = latin1.getBytes(UTF_8)
    utf16Utf8 = utf16.getBytes(UTF_8)
    asciiChars = ascii.toCharArray
    utf16Chars = utf16.toCharArray
    utf16CharsCopy = utf16Chars.clone()
    mostlyAsciiChars =
      string(i => if i == last then 0x430 else letter(i)).toCharArray
    buffer = new Array[Char](length)
    asciiBuilder = StringBuilder(ascii)
    utf16Builder = StringBuilder(utf16)
    ints = Array.tabulate(length)(_ * 7)
    intsCopy = ints.clone()
    intsNear = ints.clone()
    intsNear(3) = -1

  @Benchmark def encodeAscii(): Array[Byte] = ascii.getBytes(UTF_8)
  @Benchmark def encodeLatin1(): Array[Byte] = latin1.getBytes(UTF_8)
  @Benchmark def encodeUtf16(): Array[Byte] = utf16.getBytes(UTF_8)
  @Benchmark def encodeCjk(): Array[Byte] = cjk.getBytes(UTF_8)
  @Benchmark def decodeAscii(): String = String(asciiUtf8, UTF_8)
  @Benchmark def decodeLatin1(): String = String(latin1Utf8, UTF_8)
  @Benchmark def decodeUtf16(): String = String(utf16Utf8, UTF_8)

  /** Checks that chars are Latin1 and narrows them. */
  @Benchmark def compress(): String = String(asciiChars)

  /** The last char is not Latin1, so chars are checked and copied. */
  @Benchmark def compressFails(): String = String(mostlyAsciiChars)

  @Benchmark def inflate(): Array[Char] =
    ascii.getChars(0, length, buffer, 0); buffer

  @Benchmark def indexOfLatin1Miss(): Int = ascii.indexOf('X')
  @Benchmark def indexOfUtf16Near(): Int = utf16Near.indexOf('X')
  @Benchmark def indexOfUtf16End(): Int = utf16End.indexOf('X')
  @Benchmark def indexOfUtf16Miss(): Int = utf16.indexOf('X')
  @Benchmark def lastIndexOfLatin1Near(): Int = asciiLastNear.lastIndexOf('X')
  @Benchmark def lastIndexOfLatin1Miss(): Int = ascii.lastIndexOf('X')
  @Benchmark def lastIndexOfUtf16Near(): Int = utf16LastNear.lastIndexOf('X')
  @Benchmark def lastIndexOfUtf16Miss(): Int = utf16.lastIndexOf('X')

  @Benchmark def builderIndexOfLatin1Miss(): Int = asciiBuilder.indexOf("X")
  @Benchmark def builderIndexOfUtf16Miss(): Int = utf16Builder.indexOf("X")
  @Benchmark def builderLastIndexOfLatin1Miss(): Int =
    asciiBuilder.lastIndexOf("X")
  @Benchmark def builderLastIndexOfUtf16Miss(): Int =
    utf16Builder.lastIndexOf("X")

  @Benchmark def compareLatin1Equal(): Int = ascii.compareTo(asciiCopy)
  @Benchmark def compareLatin1Near(): Int = ascii.compareTo(asciiNear)
  @Benchmark def compareUtf16Equal(): Int = utf16.compareTo(utf16Copy)
  @Benchmark def compareUtf16Near(): Int = utf16.compareTo(utf16Near)
  @Benchmark def compareMixedEqual(): Int = ascii.compareTo(asciiAsUtf16)
  @Benchmark def equalsMixed(): Boolean = ascii == asciiAsUtf16

  @Benchmark def mismatchBytes(): Int =
    ju.Arrays.mismatch(asciiUtf8, asciiUtf8Copy)
  @Benchmark def mismatchChars(): Int =
    ju.Arrays.mismatch(utf16Chars, utf16CharsCopy)
  @Benchmark def mismatchInts(): Int = ju.Arrays.mismatch(ints, intsCopy)
  @Benchmark def mismatchIntsNear(): Int = ju.Arrays.mismatch(ints, intsNear)
  @Benchmark def compareInts(): Int = ju.Arrays.compare(ints, intsCopy)
