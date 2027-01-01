package scala.scalanative.codegen

import scala.scalanative.build.{Config, GC, TargetTriple}

private[scalanative] case class PlatformInfo(
    targetTriple: Option[String],
    targetsWindows: Boolean,
    targetsAppleArm64: Boolean,
    is32Bit: Boolean,
    isMultithreadingEnabled: Boolean,
    useGCYieldPointTraps: Boolean,
    useStackOverflowPollTraps: Boolean,
    // Otherwise the runtime runs the hook on entry to a landing pad
    handlersCallOnCatch: Boolean,
    alignmentOf64BitPrimitives: Int,
    alignmentOf128BitVectors: Int,
    /** Size in bytes of vector registers that every CPU of the architecture
     *  has. A larger vector is passed in registers only between functions
     *  compiled for a CPU that has them, so the features of a function are a
     *  part of its calling convention.
     */
    baselineVectorSize: Int
) {
  val sizeOfPtr = if (is32Bit) 4 else 8
  val sizeOfPtrBits = sizeOfPtr * 8
}
private[scalanative] object PlatformInfo {
  def apply(config: Config): PlatformInfo = PlatformInfo(
    targetTriple = config.compilerConfig.targetTriple,
    targetsWindows = config.targetsWindows,
    targetsAppleArm64 = config.targetsApple && config.targetsAarch64,
    is32Bit = config.compilerConfig.is32BitPlatform,
    isMultithreadingEnabled = config.compilerConfig.multithreadingSupport,
    useGCYieldPointTraps = config.useTrapBasedGCYieldPoints,
    // Where the GC's trap handler can throw at the poll (Lower.StackOverflowPoll);
    // the Experimental GC has the GC trap but no stack overflow trap
    useStackOverflowPollTraps =
      config.useTrapBasedGCYieldPoints && config.gc != GC.Experimental &&
        !config.usingCppExceptions &&
        (config.targetsLinux || config.targetsApple) &&
        (config.targetsAarch64 || config.targetsX86_64),
    handlersCallOnCatch = config.targetsWindows || config.usingCppExceptions,
    alignmentOf64BitPrimitives = alignmentOf64BitPrimitives(
      config.compilerConfig.configuredOrDetectedTriple
    ),
    // Of members of a struct in LLVM, AAPCS32 aligns them to 8 bytes
    alignmentOf128BitVectors =
      if (config.targetsArm32) 8
      else 16,
    baselineVectorSize =
      if (config.targetsX86_64 || config.targetsAarch64) 16
      else 0
  )

  /** Only the i386 System V ABI aligns i64 and f64 to 4 bytes. */
  private def alignmentOf64BitPrimitives(triple: TargetTriple): Int = {
    import TargetTriple._
    if (triple.arch == Arch.x86 && triple.os != OS.Win32) 4 else 8
  }
}
