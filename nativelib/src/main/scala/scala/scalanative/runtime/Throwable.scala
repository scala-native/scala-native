package scala.scalanative.runtime

import java.nio.charset.{Charset, StandardCharsets}

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._

abstract class Throwable @noinline protected (
    writableStackTrace: scala.Boolean
) {
  self: java.lang.Throwable =>

  // Volatile: `getStackTrace` reads it without the lock, and must see the
  // elements of an array published by `setStackTrace` on another thread (on
  // weakly ordered CPUs a plain read can see the array before its contents).
  @volatile protected var stackTrace: scala.Array[StackTraceElement] = _
  private var rawStackTrace: scala.Array[Long] = _
  private[runtime] var onCatchHandler: CFuncPtr1[Throwable, Unit] = null
  private val exceptionWrapper: BlobArray =
    Throwable.exceptionWrapperFfi.sizeOfExceptionWrapper match {
      case 0    => null // unused
      case size =>
        // Not null only when we use custom exception handling without C++.
        // Room for an aligned struct ExceptionWrapper, see eh.c: the throw
        // sets its fields
        BlobArray.alloc(size)
    }

  if (writableStackTrace)
    fillInStackTrace()

  def fillInStackTrace(): Throwable = {
    // currentRawStackTrace should be handling exclusion in its own
    // critical section, but does not. So do
    if (writableStackTrace) this.synchronized {
      // Collect stack trace lazilly (only IP addresses), materialize StackTraceElements on demand
      this.rawStackTrace = StackTrace.currentRawStackTrace()
      this.stackTrace = null
    }
    this
  }

  private[runtime] def clearStackTrace(): Unit = {
    stackTrace = null
    rawStackTrace = null
  }

  def setStackTrace(stackTrace: scala.Array[StackTraceElement]): Unit = {
    if (writableStackTrace) this.synchronized {
      var i = 0
      while (i < stackTrace.length) {
        if (stackTrace(i) eq null)
          throw new NullPointerException()
        i += 1
      }
      this.stackTrace = stackTrace.clone()
    }
  }

  def getStackTrace(): scala.Array[StackTraceElement] = {
    // Be robust! Test this.stackTrace against null rather than relying upon
    // the value of writableStackTrace.
    //
    // subclass scala.util.control.NoStackTrace overrides fillInStackTrace()
    // so that it never touches this.stackTrace. This creates the situation
    // where writeableStackTrace is true and this.stackTrace is null.
    //
    // If scala code creates this situation, then by the Gell-Mann principle
    // user code in the wild is bound to do so.
    //
    // If stackTrace is null, no profit to calling fillInStackTrace().
    // If writableStackTrace is true, then fillInStackTrace has already
    // been called in the constructor. If the stack is not writable, then
    // it can not be filled in.
    //
    // Only a published `stackTrace` is read without the lock: deciding there is
    // no stack trace takes the lock, as another thread may be between setting
    // `stackTrace` and clearing `rawStackTrace`.
    val published = stackTrace
    if (published != null) published.clone()
    else
      this.synchronized {
        if (stackTrace == null && rawStackTrace != null) {
          stackTrace =
            StackTrace.materializeStackTrace(rawStackTrace, getClass())
          rawStackTrace = null
        }
        val st = stackTrace
        if (st != null) st.clone()
        else new scala.Array[StackTraceElement](0) // as specified by Java 8.
      }
  }

  // Variation of Throwable.printStackTrace that prints using printf (System.out requires synchronization)
  def showStackTrace(): Unit = {
    var lines = 0
    foreachStackTraceLine { line =>
      usingCString(line)(ffi.printf(c"%s\n", _))
      lines += 1
    }
    if (lines == 1) ffi.printf(c"\n")
  }

  /** `toString()`, optionally followed by the stack trace as printed by
   *  [[showStackTrace]]
   */
  private[runtime] def describe(withStackTrace: scala.Boolean): String =
    if (!withStackTrace) String.valueOf(this.toString())
    else {
      val sb = new java.lang.StringBuilder()
      foreachStackTraceLine(sb.append(_).append('\n'))
      sb.setLength(sb.length() - 1)
      sb.toString()
    }

  private def foreachStackTraceLine(f: String => Unit): Unit = {
    val stacktrace = this.getStackTrace()
    f(String.valueOf(this.toString()))
    var i = 0
    var duplicates = 0
    while (i < stacktrace.length) {
      val trace = stacktrace(i)
      if (i > 0 && (trace eq stacktrace(i - 1))) duplicates += 1
      else {
        if (duplicates > 0)
          f(s"\tat ${stacktrace(i - 1)} (called recursively $duplicates times)")
        duplicates = 0
        f(s"\tat $trace")
      }
      i += 1
    }
  }

  // Candidate for being included in unsafe package
  // Can be implemented more efficently using Scala 3 inlines
  private def usingCString[T](
      str: String,
      charset: Charset = Charset.defaultCharset()
  )(
      usage: CString => T
  ): T = usage {
    if (str == null) null
    else {
      val bytes = str.getBytes(charset)
      if (bytes.length == 0) c""
      else {
        val len = bytes.length
        val rawSize = Intrinsics.castIntToRawSizeUnsigned(len + 1)
        val cstr: CString = fromRawPtr(Intrinsics.stackalloc[CChar](rawSize))
        ffi.memcpy(toRawPtr(cstr), toRawPtr(bytes.at(0)), rawSize)
        cstr(len) = 0.toByte
        cstr
      }
    }
  }
}

private object Throwable {
  @resolvedAtLinktime
  private def usingCxxExceptions: Boolean = LinktimeInfo.isWindows

  @extern private object exceptionWrapperFfi {
    @name("scalanative_Throwable_sizeOfExceptionWrapper")
    def sizeOfExceptionWrapper: Int = extern
  }

  @exported("scalanative_Throwable_showStackTrace")
  def showStackTrace(self: Throwable): Unit = self.showStackTrace()

  /** Describes `self` as a NUL-terminated UTF-8 string allocated with `malloc`,
   *  or null on failure. Never throws, must be called in managed state.
   */
  @exported("scalanative_Throwable_describe")
  def describe(self: Throwable, withStackTrace: CInt): RawPtr =
    try toMallocCString(self.describe(withStackTrace != 0))
    catch { case _: java.lang.Throwable => null }

  private def toMallocCString(str: String): RawPtr = {
    val bytes = str.getBytes(StandardCharsets.UTF_8)
    val len = bytes.length
    val cstr = ffi.malloc(Intrinsics.castIntToRawSizeUnsigned(len + 1))
    if (Intrinsics.castRawPtrToLong(cstr) != 0L) {
      ffi.memcpy(
        cstr,
        bytes.asInstanceOf[ByteArray].atRawUnsafe(0),
        Intrinsics.castIntToRawSizeUnsigned(len)
      )
      Intrinsics.storeByte(Intrinsics.elemRawPtr(cstr, len), 0.toByte)
    }
    cstr
  }

  @exported("scalanative_Throwable_exceptionWrapper")
  def exceptionWrapper(self: Throwable): RawPtr =
    if (OutOfMemory.isFallback(self)) null
    else self.exceptionWrapper.atRawUnsafe(0)

  @exported("scalanative_Throwable_onCatchHandler")
  def onCatchHandler(self: Throwable): CFuncPtr1[Throwable, Unit] /* | Null*/ =
    self.onCatchHandler
}
