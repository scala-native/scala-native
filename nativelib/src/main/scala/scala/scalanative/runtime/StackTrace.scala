package scala.scalanative.runtime

import java.util.Arrays

import scala.collection.mutable

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

private[runtime] object StackTrace {

  /** The frames of the calling thread, innermost first, each described when it
   *  is asked for: finding the names of a frame is the expensive part.
   *
   *  The stack is walked here, not as the iterator advances: by then this
   *  method has returned, and a walk that starts in its frame reads the
   *  registers saved there from memory that later calls have reused.
   */
  @noinline def stackTraceIterator(): Iterator[StackTraceElement] = {
    val raw = currentRawStackTrace()
    new Iterator[StackTraceElement] {
      private var idx = 0
      override def hasNext: Boolean = idx < raw.length
      override def next(): StackTraceElement = {
        if (!hasNext) throw new NoSuchElementException("no more stack frames")
        val addr = raw(idx)
        idx += 1
        implicit val tlContext: Context = ThreadLocalContext.get()
        tlContext.cache.getOrElseUpdate(addr, makeStackTraceElement(addr))
      }
    }
      .dropWhile { elem =>
        elem.getClassName.startsWith("scala.scalanative.runtime.") ||
        elem.getClassName.contains("scala.collection.")
      }
  }

  private[runtime] type InstructionPointer = Long

  // The JVM limit, also MAX_FRAMES in framePointerWalk.c
  private[runtime] final val MaxFrames = 1024

  @extern private[runtime] object framePointers {

    /** See framePointerWalk.c, -1 where frame pointers are not kept */
    @name("scalanative_frame_pointer_walk")
    def walk(out: RawPtr): CInt = extern
  }

  @noinline private[runtime] def currentRawStackTrace()
      : scala.Array[InstructionPointer] = {
    def emptyStackTrace = scala.Array.emptyLongArray

    if (LinktimeInfo.asanEnabled)
      return emptyStackTrace

    val thread = NativeThread.currentNativeThread
    if ((thread ne null) && thread.isFillingStackTrace)
      return emptyStackTrace

    // Like the first unwind.step below, the walk skips this frame
    val frames = Intrinsics.stackalloc[RawPtr]()
    val count = framePointers.walk(frames)
    if (count >= 0) {
      // The walk fills a buffer of the thread, which a capture during the
      // allocation of the copy, e.g. by a Cleaner action, would overwrite
      if (thread ne null) thread.isFillingStackTrace = true
      try {
        return LongArray
          .snapshot(count, Intrinsics.loadRawPtr(frames))
          .asInstanceOf[scala.Array[Long]]
      } finally {
        if (thread ne null) thread.isFillingStackTrace = false
      }
    }

    if (null eq thread)
      return emptyStackTrace

    implicit val tlContext: Context = ThreadLocalContext.get()
    val context = tlContext.unwindContext
    if (unwind.get_context(context) < 0)
      return emptyStackTrace

    val cursor = tlContext.unwindCursor
    if (unwind.init_local(cursor, context) < 0)
      return emptyStackTrace
    val ip = tlContext.ip
    try {
      thread.isFillingStackTrace = true

      var buffer = new scala.Array[Long](32)
      var count = 0
      var frames = 0
      while (unwind.step(cursor) > 0 && frames < MaxFrames) {
        frames += 1
        if (unwind.get_reg(cursor, unwind.UNW_REG_IP, ip) == 0) {
          if (count == buffer.length)
            buffer = Arrays.copyOf(buffer, count * 2)
          buffer(count) = Intrinsics.castRawSizeToLongUnsigned(
            Intrinsics.loadRawSize(ip)
          )
          count += 1
        }
      }
      Arrays.copyOf(buffer, count)
    } finally {
      thread.isFillingStackTrace = false
    }

  }
  private[runtime] def materializeStackTrace(
      raw: scala.Array[Long],
      throwableClass: Class[_]
  ): scala.Array[StackTraceElement] = {
    if (raw.isEmpty) return new scala.Array[StackTraceElement](0)

    implicit val tlContext: Context = ThreadLocalContext.get()
    // Finding a name of the symbol for current function is expensive, so we
    // cache stack trace elements based on current instruction pointer.
    def frameAt(idx: Int): StackTraceElement =
      tlContext.cache.getOrElseUpdate(raw(idx), makeStackTraceElement(raw(idx)))

    val first = firstCallerFrame(raw.length, frameAt(_), throwableClass)
    val trace = new scala.Array[StackTraceElement](raw.length - first)
    var idx = 0
    while (idx < trace.length) {
      trace(idx) = frameAt(first + idx)
      idx += 1
    }
    trace
  }

  /** Index of the frame that created a throwable or refilled its stack trace,
   *  below the capture, `fillInStackTrace` and constructors of the throwable.
   */
  private def firstCallerFrame(
      count: Int,
      frameAt: Int => StackTraceElement,
      throwableClass: Class[_]
  ): Int = {
    var first = 0
    // The unwinder on Windows does not skip the frames of the capture
    var idx = 0
    while (first == 0 && idx < count && idx < 4) {
      val frame = frameAt(idx)
      idx += 1
      if (frame.getMethodName == "currentRawStackTrace" &&
          frame.getClassName == "scala.scalanative.runtime.StackTrace$")
        first = idx
    }

    // The superclass closest to Object with this name, not above `last`
    def superclassNamed(name: String, last: Class[_]): Class[_] = {
      var found: Class[_] = null
      var cls: Class[_] = throwableClass
      while (cls != null) {
        if (cls.getName() == name) found = cls
        cls = if (cls eq last) null else cls.getSuperclass()
      }
      found
    }

    while (first < count && {
          val frame = frameAt(first)
          frame.getMethodName == "fillInStackTrace" &&
            superclassNamed(frame.getClassName, last = null) != null
        }) first += 1

    // The frames of constructors go from the base class to the class of the
    // throwable. One out of this order belongs to another object, whose
    // constructor created the throwable.
    var constructed: Class[_] = null
    while (first < count && {
          val frame = frameAt(first)
          frame.getMethodName == "<init>" && {
            constructed = superclassNamed(frame.getClassName, constructed)
            constructed != null
          }
        }) first += 1

    first
  }

  // Used only on Windows where we are forced to use the exactly the same context/cursor
  @noinline def currentStackTrace(): scala.Array[StackTraceElement] = {
    def emptyStackTrace = new scala.Array[StackTraceElement](0)
    // Used to prevent filling stacktraces inside `currentStackTrace` which might lead to infinite loop
    val thread = NativeThread.currentNativeThread
    if (null eq thread)
      return emptyStackTrace
    if (thread.isFillingStackTrace)
      return emptyStackTrace
    if (LinktimeInfo.asanEnabled)
      return emptyStackTrace

    implicit val tlContext: Context = ThreadLocalContext.get()
    val cursor = tlContext.unwindCursor
    val context = tlContext.unwindContext
    val ip = tlContext.ip
    try {
      thread.isFillingStackTrace = true
      val buffer = scala.Array.newBuilder[StackTraceElement]
      if (unwind.get_context(context) < 0)
        return emptyStackTrace
      if (unwind.init_local(cursor, context) < 0)
        return emptyStackTrace
      var frames = 0
      while (unwind.step(cursor) > 0 && frames < MaxFrames) {
        frames += 1
        if (unwind.get_reg(cursor, unwind.UNW_REG_IP, ip) == 0) {
          val addr =
            Intrinsics.castRawSizeToLongUnsigned(Intrinsics.loadRawSize(ip))
          /* Creates a stack trace element. Finding a name of the symbol for
           * current function is expensive, so we cache stack trace elements
           * based on current instruction pointer.
           */
          val elem = tlContext.cache.getOrElseUpdate(
            addr,
            makeStackTraceElement(addr)
          )
          buffer += elem

          if (frames < 4) {
            if (elem.getClassName.startsWith("scala.scalanative.runtime.")) {
              val shouldClear =
                (elem.getClassName == "scala.scalanative.runtime.StackTrace$" && elem.getMethodName == "currentStackTrace") ||
                  (elem.getClassName == "scala.scalanative.runtime.Throwable" && {
                    elem.getMethodName == "fillInStackTrace" || elem.getMethodName == "<init>"
                  })
              if (shouldClear) buffer.clear()
            }
          }
        }
      }

      buffer.result()
    } finally {
      thread.isFillingStackTrace = false
    }
  }

  @resolvedAtLinktime
  private def hasDebugInfo: Boolean =
    (LinktimeInfo.isApple || LinktimeInfo.isLinux || LinktimeInfo.isWindows) &&
      !LinktimeInfo.is32BitPlatform &&
      LinktimeInfo.sourceLevelDebuging.generateFunctionSourcePositions

  private def makeStackTraceElement(
      ip: Long
  )(implicit tlContext: Context): StackTraceElement = {

    val position =
      if (hasDebugInfo) Backtrace.decodePosition(ip)
      else Backtrace.Position.empty

    def withNameFromDWARF() = {
      // SymbolFormatter accepts both ordinary and decorated linkage names.
      parseStackTraceElement(position.linkageName, position)
    }

    def withNameFromUnwind() = {
      import Context._
      val symbol = tlContext.freshSymbolBuffer
      val offset = Intrinsics.stackalloc[Long]()
      // Use address-based lookup instead of cursor-based.
      // This is required for materializeStackTrace where the cursor
      // is not at the correct stack frame position.
      unwind.get_proc_name_by_ip(
        Intrinsics.castLongToRawSize(ip),
        symbol,
        Intrinsics.castIntToRawSize(SymbolMaxLength),
        offset
      )
      // Make sure the name is definitely 0-terminated.
      // Unmangler is going to use strlen on this name and its
      // behavior is not defined for non-zero-terminated strings.
      symbol(SymbolMaxLength - 1) = 0.toByte

      parseStackTraceElement(symbol, position)
    }

    if (hasDebugInfo) {
      if (position.linkageName != null) withNameFromDWARF()
      else withNameFromUnwind()
    } else withNameFromUnwind()
  }

  private def parseStackTraceElement(
      sym: CString,
      position: Backtrace.Position
  )(implicit tlContext: Context): StackTraceElement = {
    val className: Ptr[CChar] = tlContext.freshClassNameBuffer
    val methodName: Ptr[CChar] = tlContext.freshMethodNameBuffer
    SymbolFormatter.fromSymbol(
      sym = sym,
      classNameOut = className,
      methodNameOut = methodName,
      nameCapacity = Context.NameMaxLength
    )
    new StackTraceElement(
      fromCString(className),
      fromCString(methodName),
      position.filename,
      position.line
    )
  }

  private object ThreadLocalContext extends InheritableThreadLocal[Context] {
    override protected def initialValue(): Context =
      new Context(mutable.LongMap.empty, ByteArray.alloc(Context.DataSize))

    override def childValue(fromParent: Context): Context = {
      val cache = mutable.LongMap.empty[StackTraceElement]
      cache ++= fromParent.cache
      new Context(cache, ByteArray.alloc(Context.DataSize))
    }
  }
  private object Context {
    final val SymbolMaxLength = 512
    final val NameMaxLength = 256
    final val ClassNameMaxLength = NameMaxLength
    final val MethodNameMaxLength = NameMaxLength

    final val SymbolBufferOffset = 0
    final val ClassNameBufferOffset = SymbolBufferOffset + SymbolMaxLength
    final val MethodNameBufferOffset =
      ClassNameBufferOffset + ClassNameMaxLength
    final val UnwindCursorOffset = MethodNameBufferOffset + MethodNameMaxLength
    final val UnwindContextOffset = UnwindCursorOffset + unwind.sizeOfCursor
    final val IPOffset = UnwindContextOffset + unwind.sizeOfContext
    final val DataSize = IPOffset + 8
  }
  private class Context(
      val cache: mutable.LongMap[StackTraceElement],
      val data: ByteArray
  ) {
    def freshAt(offset: Int, size: Int): Ptr[Byte] = {
      ffi.memset(
        data.atRawUnsafe(offset),
        0,
        Intrinsics.castIntToRawSizeUnsigned(size)
      )
      data.atUnsafe(offset)
    }
    import Context._
    def freshSymbolBuffer = freshAt(SymbolBufferOffset, SymbolMaxLength)
    def freshClassNameBuffer =
      freshAt(ClassNameBufferOffset, ClassNameMaxLength)
    def freshMethodNameBuffer =
      freshAt(MethodNameBufferOffset, MethodNameMaxLength)
    def unwindCursor = data.atUnsafe(UnwindCursorOffset)
    def unwindContext = data.atUnsafe(UnwindContextOffset)
    def ip = data.atUnsafe(IPOffset).rawptr
  }
}
