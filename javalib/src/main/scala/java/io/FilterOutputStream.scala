package java.io

class FilterOutputStream(protected var out: OutputStream) extends OutputStream {
  def write(b: Int): Unit =
    out.write(b)

  override def write(b: Array[Byte]): Unit =
    write(b, 0, b.length) // this is spec! it must not call out.write(b)

  override def flush(): Unit = out.flush()

  private var closed = false

  /* Only the first call flushes and closes `out`. A flush failure does not
   * keep `out` open: it is thrown, or suppressed by a failure to close.
   */
  override def close(): Unit = if (!closed) {
    closed = true
    var flushError: Throwable = null
    try flush()
    catch { case t: Throwable => flushError = t }
    try out.close()
    catch {
      case t: Throwable =>
        if (flushError != null && (flushError ne t)) t.addSuppressed(flushError)
        throw t
    }
    if (flushError != null) throw flushError
  }
}
