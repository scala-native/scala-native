// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.io.Writer

/** Buffered text for a [[java.io.Writer]]: strings, characters, numbers and quoted names, appended without allocating.
 *  The writer gets the text in chunks, and on [[flush]].
 */
private[ir] final class TextOutput(writer: Writer) extends Appendable {
  import TextOutput._

  private val buffer = new java.lang.StringBuilder(BufferSize + 1024)
  private val chunk = new Array[Char](BufferSize)

  def char(c: Char): this.type = { buffer.append(c); drainIfFull() }
  def str(s: String): this.type = { buffer.append(s); drainIfFull() }
  def int(v: Int): this.type = { buffer.append(v); drainIfFull() }
  def long(v: Long): this.type = { buffer.append(v); drainIfFull() }

  /** The string quoted, `"` and `\` escaped. */
  def quoted(s: String): this.type = { appendQuoted(s, buffer); drainIfFull() }

  /** The name, quoted if it must be. */
  def name(s: String): this.type = { appendName(s, buffer); drainIfFull() }

  def append(csq: CharSequence): this.type = { buffer.append(csq); drainIfFull() }
  def append(csq: CharSequence, start: Int, end: Int): this.type = { buffer.append(csq, start, end); drainIfFull() }
  def append(c: Char): this.type = char(c)

  def flush(): this.type = {
    drain()
    writer.flush()
    this
  }

  @inline private def drainIfFull(): this.type = {
    if (buffer.length >= BufferSize) drain()
    this
  }

  private def drain(): Unit = {
    val length = buffer.length
    var start = 0
    while (start < length) {
      val n = math.min(chunk.length, length - start)
      buffer.getChars(start, start + n, chunk, 0)
      writer.write(chunk, 0, n)
      start += n
    }
    buffer.setLength(0)
  }
}

private[ir] object TextOutput {
  private final val BufferSize = 1 << 16

  def isIdentChar(c: Char): Boolean =
    (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
      c == '-' || c == '$' || c == '.' || c == '_'

  def allIdentChars(s: String): Boolean = {
    var i = 0
    while (i < s.length && isIdentChar(s.charAt(i))) i += 1
    i == s.length
  }

  /** Whether the name must be quoted. */
  def needsQuotes(name: String): Boolean =
    name.isEmpty || (name.charAt(0) >= '0' && name.charAt(0) <= '9') || !allIdentChars(name)

  /** The string quoted, `"` and `\` escaped. */
  def appendQuoted(s: String, out: Appendable): Unit = {
    out.append('"')
    if (s.indexOf('"') < 0 && s.indexOf('\\') < 0) out.append(s)
    else {
      var i = 0
      while (i < s.length) {
        s.charAt(i) match {
          case '"'  => out.append("\\22")
          case '\\' => out.append("\\5C")
          case c    => out.append(c)
        }
        i += 1
      }
    }
    out.append('"')
  }

  /** The name, quoted if it must be. */
  def appendName(name: String, out: Appendable): Unit =
    if (needsQuotes(name)) appendQuoted(name, out) else out.append(name)
}
