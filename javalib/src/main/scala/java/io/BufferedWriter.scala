package java.io

class BufferedWriter(out: Writer, sz: Int) extends Writer {

  if (sz <= 0) throw new IllegalArgumentException("Buffer size <= 0")

  def this(out: Writer) = this(out, 4096)

  private val buffer: Array[Char] = new Array[Char](sz)
  private var pos: Int = 0
  private var closed: Boolean = false

  def close(): Unit = if (!closed) {
    flush()
    out.close()
    closed = true
  }

  def flush(): Unit = {
    flushBuffer()
    out.flush()
  }

  // Hands the buffered chars to `out` without flushing it
  private def flushBuffer(): Unit = {
    ensureOpen()
    if (pos > 0) {
      out.write(buffer, 0, pos)
      pos = 0
    }
  }

  def newLine(): Unit =
    write(System.lineSeparator(), 0, System.lineSeparator().length)

  override def write(c: Int): Unit = {
    ensureOpen()
    if (pos == sz) flushBuffer() // an earlier hand-off failed
    buffer(pos) = c.toChar
    pos += 1
    if (pos == sz) flushBuffer()
  }

  // A negative `len` writes nothing, as the JDK documents for this class
  override def write(s: String, off: Int, len: Int): Unit = {
    ensureOpen()
    if (len > 0) {
      java.util.Objects.checkFromIndexSize(off, len, s.length())
      var i = off
      val end = off + len
      while (i < end) {
        val n = Math.min(sz - pos, end - i)
        s.getChars(i, i + n, buffer, pos)
        pos += n
        i += n
        if (pos == sz) flushBuffer()
      }
    }
  }

  def write(cbuf: Array[Char], off: Int, len: Int): Unit = {
    ensureOpen()
    java.util.Objects.checkFromIndexSize(off, len, cbuf.length)
    if (len >= sz) {
      // Too large to buffer: write it through
      flushBuffer()
      out.write(cbuf, off, len)
    } else {
      var i = off
      val end = off + len
      while (i < end) {
        val n = Math.min(sz - pos, end - i)
        System.arraycopy(cbuf, i, buffer, pos, n)
        pos += n
        i += n
        if (pos == sz) flushBuffer()
      }
    }
  }

  private def ensureOpen(): Unit =
    if (closed) throw new IOException("Stream closed")
}
