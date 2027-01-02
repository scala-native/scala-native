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
  def dependsOnFeatures(
      sig: nir.Type.Function,
      config: build.Config
  ): Boolean = {
    val size = largestVector(sig)
    // LLVM always splits larger vectors to registers of NEON, also with SVE
    size > 0 && !config.targetsAarch64 && !fitsRegister(size, config)
  }

  /** Whether a call passes vectors in a way that depends on features of the
   *  caller. Intrinsics of LLVM are not called.
   */
  def dependsOnFeatures(call: nir.Op.Call, config: build.Config): Boolean =
    dependsOnFeatures(call.ty, config) && !(call.ptr match {
      case nir.Val.Global(name, _) => isIntrinsic(name)
      case _                       => false
    })

  /** Size in bits of a vector that the C function takes or returns in a
   *  different way than LLVM. C compilers pass the ones larger than 128 bits in
   *  memory, except for x86-64 with registers of that size. On RISC-V they
   *  never use registers of vectors, smaller ones are passed as integers.
   */
  def sizePassedDifferentlyInC(
      name: nir.Global,
      sig: nir.Type.Function,
      config: build.Config
  ): Option[Int] =
    Some(largestVector(sig)).filter { size =>
      val differs =
        if (config.targetsRiscV) size > 0
        else
          size > 128 && !(config.targetsX86_64 && fitsRegister(size, config))
      differs && !isIntrinsic(name)
    }

  /** Whether the target is x86-64 or RISC-V and all CPUs that the program is
   *  compiled for have registers of this size in bits. Unlike for
   *  `TargetFeatures.vectorSize` they do not need to have all operations.
   */
  private def fitsRegister(size: Int, config: build.Config): Boolean = {
    def guaranteed(feature: String) =
      config.guaranteedTargetFeatures.contains(feature)
    if (config.targetsX86_64)
      // Every CPU has the smallest ones, there is no need to ask clang
      size <= 128 || guaranteed(if (size <= 256) "avx" else "avx512f")
    else
      config.targetsRiscV && guaranteed("v") &&
        (size <= 128 || guaranteed(if (size <= 256) "zvl256b" else "zvl512b"))
  }

  /** Size in bits of the largest vector passed by value, also inside of structs
   *  and arrays, 0 if there is none.
   */
  private def largestVector(ty: nir.Type): Int = ty match {
    case nir.Type.Function(args, ret) =>
      largestVector(args).max(largestVector(ret))
    case nir.Type.StructValue(fields) => largestVector(fields)
    case nir.Type.ArrayValue(elem, _) => largestVector(elem)
    case vec: nir.Type.Vector         => nir.Type.bitWidth(vec)
    case _                            => 0
  }

  private def largestVector(tys: Seq[nir.Type]): Int =
    tys.foldLeft(0)((size, ty) => size.max(largestVector(ty)))

  private def isIntrinsic(name: nir.Global): Boolean = name match {
    case nir.Global.Member(_, sig) => sig.isLLVMIntrinsic
    case _                         => false
  }
}
