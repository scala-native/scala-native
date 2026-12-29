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
    /** Size in bytes of the largest vector that all functions pass in the same
     *  way, whatever features of the CPU they are compiled for. A larger one is
     *  passed in registers only between functions compiled for a CPU that has
     *  them, so the features of a function are a part of its calling
     *  convention.
     */
    baselineVectorSize: Int
)(vectorSizeOfTarget: () => Int) {

  /** The same for the CPUs that this program is compiled for: on x86-64 it
   *  grows with the registers that all of them have. Runs clang to find out.
   */
  lazy val commonVectorSize: Int = vectorSizeOfTarget()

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
    baselineVectorSize = baselineVectorSize(config)
  )(() => vectorSizeOfTarget(config))

  private def vectorSizeOfTarget(config: Config): Int = {
    def guaranteed(feature: String) =
      config.guaranteedTargetFeatures.contains(feature)
    if (!config.targetsX86_64) baselineVectorSize(config)
    else if (guaranteed("avx512f")) 64
    else if (guaranteed("avx")) 32
    else baselineVectorSize(config)
  }

  private def baselineVectorSize(config: Config): Int =
    if (config.targetsX86_64) 16
    // LLVM always splits larger vectors to registers of NEON, also with SVE
    else if (config.targetsAarch64) Int.MaxValue
    else 0

  /** Only the i386 System V ABI aligns i64 and f64 to 4 bytes. */
  private def alignmentOf64BitPrimitives(triple: TargetTriple): Int = {
    import TargetTriple._
    if (triple.arch == Arch.x86 && triple.os != OS.Win32) 4 else 8
  }
}
