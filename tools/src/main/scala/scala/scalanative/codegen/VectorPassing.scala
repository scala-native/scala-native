package scala.scalanative
package codegen

/** Tells which signatures and calls pass vectors by value in a way that differs
 *  between functions.
 */
private[scalanative] object VectorPassing {

  /** Whether functions compiled for different features of the CPU pass vectors
   *  of the signature in a different way.
   *
   *  LLVM passes a vector in registers only between functions compiled for a
   *  CPU that has them, so the features of a function are a part of its calling
   *  convention.
   */
  def dependsOnFeatures(sig: nir.Type.Function, config: build.Config)(implicit
      platform: PlatformInfo
  ): Boolean = {
    val size = largestVector(sig)
    // LLVM always splits larger vectors to registers of NEON, also with SVE
    size > 0 && !config.targetsAarch64 && !fitsRegisterOfX86_64(size, config)
  }

  /** Whether a call passes vectors in a way that depends on features of the
   *  caller. Intrinsics of LLVM are not called.
   */
  def dependsOnFeatures(call: nir.Op.Call, config: build.Config)(implicit
      platform: PlatformInfo
  ): Boolean =
    dependsOnFeatures(call.ty, config) && !isIntrinsic(call.ptr)

  /** Size in bytes of a vector that C functions take or return in a different
   *  way than LLVM. C compilers pass the ones larger than 128 bits in memory,
   *  except for x86-64 with registers of that size.
   */
  def sizePassedDifferentlyInC(sig: nir.Type.Function, config: build.Config)(
      implicit platform: PlatformInfo
  ): Option[Long] =
    Some(largestVector(sig)).filter { size =>
      size > 16 && !fitsRegisterOfX86_64(size, config)
    }

  /** Whether the target is x86-64 and all CPUs that the program is compiled for
   *  have registers of this size in bytes.
   */
  private def fitsRegisterOfX86_64(size: Long, config: build.Config): Boolean =
    config.targetsX86_64 && {
      // Every CPU has the smallest ones, there is no need to ask clang
      size <= 16 || config.guaranteedTargetFeatures.contains(
        if (size <= 32) "avx"
        else "avx512f"
      )
    }

  /** Size in bytes of the largest vector passed by value, also inside of
   *  structs and arrays, 0 if there is none.
   */
  private def largestVector(ty: nir.Type)(implicit
      platform: PlatformInfo
  ): Long = ty match {
    case nir.Type.Function(args, ret) =>
      largestVector(args).max(largestVector(ret))
    case nir.Type.StructValue(fields) => largestVector(fields)
    case nir.Type.ArrayValue(elem, _) => largestVector(elem)
    case vec: nir.Type.Vector         => MemoryLayout.sizeOf(vec)
    case _                            => 0L
  }

  private def largestVector(tys: Seq[nir.Type])(implicit
      platform: PlatformInfo
  ): Long = tys.foldLeft(0L)((size, ty) => size.max(largestVector(ty)))

  private def isIntrinsic(callee: nir.Val): Boolean = callee match {
    case nir.Val.Global(nir.Global.Member(_, sig), _) => sig.isLLVMIntrinsic
    case _                                            => false
  }
}
