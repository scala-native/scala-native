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

  // JVM limit stack trace to 1024 entries, so does MAX_FRAMES in
  // framePointerWalk.c
  private[runtime] final val MaxFrames = 1024

  @extern private[runtime] object framePointers {

    /** framePointerWalk.c: the number of return addresses above the caller
     *  stored in a buffer of the current thread, or -1 when frame records
     *  cannot be trusted.
     */
    @name("scalanative_frame_pointer_walk")
    def walk(out: RawPtr): CInt = extern
  }

  // Stack fragments of multi-shot continuations are copied back to another
  // address, but the frame records in them are not rebased.
  @volatile private var framePointerWalkDisabled = false
  private[runtime] def disableFramePointerWalk(): Unit =
    framePointerWalkDisabled = true

  @noinline private[runtime] def currentRawStackTrace()
      : scala.Array[InstructionPointer] = {
    def emptyStackTrace = scala.Array.emptyLongArray

    if (LinktimeInfo.asanEnabled)
      return emptyStackTrace

    // Must be called from this frame: it skips the frame of its caller, like
    // the first unwind.step below.
    if (LinktimeInfo.keepsFramePointers) {
      if (!framePointerWalkDisabled) {
        val frames = Intrinsics.stackalloc[RawPtr]()
        val count = framePointers.walk(frames)
        if (count >= 0)
          return LongArray
            .snapshot(count, Intrinsics.loadRawPtr(frames))
            .asInstanceOf[scala.Array[Long]]
      }
    }

    val thread = NativeThread.currentNativeThread
    if (null eq thread)
      return emptyStackTrace

    // libunwind might throw while filling the stack trace
    if (thread.isFillingStackTrace)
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

      // Grown by hand: ArrayBuilder.ofLong += boxes every address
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
      raw: scala.Array[Long]
  ): scala.Array[StackTraceElement] = {
    def emptyStackTrace = scala.Array.emptyObjectArray
      .asInstanceOf[scala.Array[StackTraceElement]]
    if (raw.isEmpty)
      return emptyStackTrace

    implicit val tlContext: Context = ThreadLocalContext.get()
    val buffer = scala.Array.newBuilder[StackTraceElement]
    buffer.sizeHint(raw.length)

    var ipIdx = 0
    while (ipIdx < raw.length) {
      val addr = raw(ipIdx)

      /* Creates a stack trace element. Finding a name of the symbol for
       * current function is expensive, so we cache stack trace elements
       * based on current instruction pointer.
       */
      val elem = tlContext.cache.getOrElseUpdate(
        addr,
        makeStackTraceElement(addr)
      )
      buffer += elem

      // Stack trace cleanup
      if (ipIdx < 4) {
        if (elem.getClassName.startsWith("scala.scalanative.runtime.")) {
          val shouldClear =
            (elem.getClassName == "scala.scalanative.runtime.Throwable" && {
              elem.getMethodName == "fillInStackTrace" || elem.getMethodName == "<init>"
            })
          if (shouldClear) buffer.clear()
        }
      }
      ipIdx += 1
    }

    buffer.result()
  }

  // Used only on Windows where we are forced to use the exactly the same context/cursor
  @noinline def currentStackTrace(): scala.Array[StackTraceElement] = {
    def emptyStackTrace = scala.Array.emptyObjectArray
      .asInstanceOf[scala.Array[StackTraceElement]]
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
      // JVM limit stack trace to 1024 entries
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
    val fileName: Ptr[CChar] =
      if (LinktimeInfo.isWindows) tlContext.freshFileNameBuffer
      else null
    val lineOut: Ptr[Int] = fromRawPtr(Intrinsics.stackalloc[Int]())
    SymbolFormatter.asyncSafeFromSymbol(
      sym = sym,
      classNameOut = className,
      methodNameOut = methodName,
      fileNameOut = fileName,
      lineOut = lineOut
    )
    val filename =
      if (position.filename != null || fileName == null) position.filename
      else fromCString(fileName).trim()
    val line =
      if (position.line > 0 || filename == null) position.line
      else !lineOut

    new StackTraceElement(
      fromCString(className),
      fromCString(methodName),
      filename,
      line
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
    final val ClassNameMaxLength = 256
    final val MethodNameMaxLength = 256
    final val FileNameMaxLength = 512

    final val SymbolBufferOffset = 0
    final val ClassNameBufferOffset = SymbolBufferOffset + SymbolMaxLength
    final val MethodNameBufferOffset =
      ClassNameBufferOffset + ClassNameMaxLength
    final val FileNameBufferOffset =
      MethodNameBufferOffset + MethodNameMaxLength
    final val UnwindCursorOffset = FileNameBufferOffset + FileNameMaxLength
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
    def freshFileNameBuffer = freshAt(FileNameBufferOffset, FileNameMaxLength)
    def unwindCursor = data.atUnsafe(UnwindCursorOffset)
    def unwindContext = data.atUnsafe(UnwindContextOffset)
    def ip = data.atUnsafe(IPOffset).rawptr
  }
}
