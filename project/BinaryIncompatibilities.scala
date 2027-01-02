// format: off
package build

import com.typesafe.tools.mima.core._
import com.typesafe.tools.mima.core.ProblemFilters._

object BinaryIncompatibilities {
  type Filters = Seq[ProblemFilter]
  final val Util: Filters = Seq(
    // JDK distribution dependent methods, derived from java.lang.Throwable
    exclude[DirectMissingMethodProblem](
      "scala.scalanative.util.UnreachableException.getStackTraceDepth"
    ),
    exclude[DirectMissingMethodProblem](
      "scala.scalanative.util.UnreachableException.getStackTraceElement"
    )
  )
  final val Nir: Filters = Seq(
    exclude[DirectMissingMethodProblem]("scala.scalanative.nir.Rt.*"),
    // Conversion case-class -> class
    exclude[DirectMissingMethodProblem]("scala.scalanative.nir.Attrs._*"),
    exclude[DirectMissingMethodProblem]("scala.scalanative.nir.Attrs.fromProduct"),
    exclude[IncompatibleResultTypeProblem]("scala.scalanative.nir.Attrs.unapply"),
    exclude[MissingTypesProblem]("scala.scalanative.nir.Attrs$"),
    // since 0.4.10 - incorrectlly defined 
    exclude[DirectMissingMethodProblem]("scala.scalanative.nir.Global#None.member"),
    // Internal state of the NIR writer, not meant for subclasses
    exclude[DirectMissingMethodProblem]("scala.scalanative.nir.serialization.InternedBinarySectionWriter.entries"),
    // Val.ClassOf has an explicit companion with an additional apply
    exclude[MissingTypesProblem]("scala.scalanative.nir.Val$ClassOf$"),
  )

  final val Tools: Filters = Seq(
    exclude[Problem]("scala.scalanative.codegen.*"),
    exclude[Problem]("scala.scalanative.checker.*"),
    exclude[Problem]("scala.scalanative.interflow.*"),
    exclude[Problem]("scala.scalanative.linker.*"),
    exclude[Problem]("scala.scalanative.build.NativeLib.*"),
    exclude[Problem]("scala.scalanative.build.LLVM.*"),
    exclude[Problem]("scala.scalanative.build.Config*Impl*"),
    exclude[Problem]("scala.scalanative.build.NativeConfig*Impl*"),
    exclude[Problem]("scala.scalanative.build.GC.this"),
    exclude[ReversedMissingMethodProblem](
      "scala.scalanative.build.NativeConfig*"
    ),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.build.Config*"),
    exclude[Problem]("scala.scalanative.build.Config*Impl*"),
    // Sealed trait, stackAllocateLambdas added
    exclude[ReversedMissingMethodProblem]("scala.scalanative.build.OptimizerConfig.*"),
    exclude[Problem]("scala.scalanative.build.OptimizerConfig*Impl*"),
    // Should have never been public in the first place - contains local classpaths
    exclude[MissingClassProblem]("scala.scalanative.buildinfo.ScalaNativeBuildInfo*"),
    // Package private
    exclude[DirectMissingMethodProblem]("scala.scalanative.build.Discover.checkClangVersion"),
    exclude[DirectMissingMethodProblem]("scala.scalanative.build.Discover.clangMinVersion"),
  )

  final val NativeLib = Seq(
    // Internal error-prefix constants were inlined to avoid Windows LTO symbols.
    exclude[MissingClassProblem]("scala.scalanative.runtime.StringConstants"),
    exclude[MissingClassProblem]("scala.scalanative.runtime.StringConstants$"),
    exclude[MissingClassProblem]("scala.scalanative.runtime.rtti*"),
    // Private runtime atomics, now atomic intrinsics
    exclude[MissingClassProblem]("scala.scalanative.runtime.ffi$stdatomic*"),
    // Experimental API
    exclude[Problem]("scala.scalanative.memory.SafeZone*"),
    exclude[Problem]("scala.scalanative.runtime.SafeZoneAllocator*"),
    exclude[Problem]("scala.scalanative.runtime.Backtrace*"),
    exclude[Problem]("scala.scalanative.runtime.dwarf.BinaryFile*"),
    exclude[Problem]("scala.scalanative.runtime.dwarf.SeekableBufferedInputStream*"),
    exclude[Problem]("scala.scalanative.runtime.dwarf.CommonParsers*"),
    exclude[Problem]("scala.scalanative.runtime.dwarf.DWARF*"),
    exclude[Problem]("scala.scalanative.runtime.dwarf.ELF*"),
    exclude[Problem]("scala.scalanative.runtime.StackTraceElement*"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.companion"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.stackSize"),
    // Internal carrier state.
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.carrierCompensationSuppressed()Boolean"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.carrierCompensationSuppressed_=(Boolean)Unit"),
    // Internal: the OS thread a debugger knows the thread by.
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.osThreadId()Long"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.osThreadId_=(Long)Unit"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread#Companion.defaultOSStackSize"),
    // GC handle for the allocated bytes of the thread
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.scala$scalanative$runtime$NativeThread$$_gcThreadHandle*"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.VirtualThread.doParkCarrierForMonitorWait"),
    // Internal: lightweight locks held by a virtual thread
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.VirtualThread.doLockStack"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.lockStack"),
    exclude[ReversedMissingMethodProblem]("scala.scalanative.runtime.NativeThread.scala$scalanative$runtime$NativeThread$_setter_$lockStack_="),
    // Internal: the lock word is read as an Int
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.runtime.monitor.package.LockWord"),
    exclude[Problem]("scala.scalanative.runtime._Class.*"),
    exclude[Problem]("scala.scalanative.runtime.unwind.*"),
    exclude[DirectMissingMethodProblem]("scala.scalanative.unsafe.package.toCWideStringImpl"),
    exclude[DirectMissingMethodProblem]("scala.scalanative.runtime.Continuations.continuationExceptionToFailure"),
    // Thread start now passes NativeThread instead of a raw Ptr.
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.runtime.GC.pthread_create(scala.scalanative.unsafe.Ptr,scala.scalanative.unsafe.Ptr,scala.scalanative.unsafe.CFuncPtr1,scala.scalanative.unsafe.Ptr)Int"),
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.runtime.GC.CreateThread(scala.scalanative.unsafe.Ptr,scala.scalanative.unsigned.USize,scala.scalanative.unsafe.CFuncPtr1,scala.scalanative.unsafe.Ptr,scala.scalanative.unsigned.UInt,scala.scalanative.unsafe.Ptr)scala.scalanative.unsafe.Ptr"),
    exclude[IncompatibleResultTypeProblem]("scala.scalanative.runtime.NativeThread.threadRoutineArgs(scala.scalanative.runtime.NativeThread)scala.scalanative.unsafe.Ptr"),
  )
  final val CLib: Filters = Nil

  final val PosixLib: Filters = Seq(
    exclude[DirectMissingMethodProblem]("scala.scalanative.posix.spawn.posix_spawn_file_actions_open"), // wrong name
    exclude[Problem]("scala.scalanative.posix.string.stroll"), // remove typo 
    exclude[Problem]("scala.scalanative.posix.string.stroll_l"), // remove typo
    exclude[Problem]("scala.scalanative.posix.string.strcpy"), // libc not CX
    exclude[Problem]("scala.scalanative.posix.termios*"), // maybe can be more specific
    exclude[Problem]("scala.scalanative.posix.pollEvents"), // not Open Group
    exclude[Problem]("scala.scalanative.posix.pollEvents$"), // not Open Group
    // size_t arguments and results were declared as CInt
    exclude[Problem]("scala.scalanative.posix.string.memmem"),
    exclude[Problem]("scala.scalanative.posix.string.strlcat"),
    exclude[Problem]("scala.scalanative.posix.string.strlcpy")
  )

  final val WindowsLib: Filters = Seq(
    // BOOL arguments were passed as i1 (Boolean), now as Bool (CInt)
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.windows.HandleApi.DuplicateHandle"),
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.windows.ProcessThreadsApi.CreateProcessW"),
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.windows.ProcessThreadsApi.OpenThreadToken"),
    exclude[IncompatibleMethTypeProblem]("scala.scalanative.windows.SynchApi.CreateEvent*"),
  )

  final val TestRunner: Filters = Nil
  final val TestInterface: Filters = Nil
  final val TestInterfaceSbtDefs: Filters = Nil
  final val JUnitRuntime: Filters = Seq.empty

  val moduleFilters = Map(
    "util" -> Util,
    "nir" -> Nir,
    "tools" -> Tools,
    "clib" -> CLib,
    "posixlib" -> PosixLib,
    "windowslib" -> WindowsLib,
    "nativelib" -> NativeLib,
    "test-runner" -> TestRunner,
    "test-interface" -> TestInterface,
    "test-interface-sbt-defs" -> TestInterfaceSbtDefs,
    "junit-runtime" -> JUnitRuntime
  )
}
