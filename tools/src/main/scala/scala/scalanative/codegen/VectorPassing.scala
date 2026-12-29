package scala.scalanative
package codegen

/** Tells which signatures and calls pass vectors in a way that depends on the
 *  target features of the methods, see `PlatformInfo.baselineVectorSize`.
 */
private[scalanative] object VectorPassing {

  /** Whether functions compiled for different features of the CPU pass vectors
   *  of the signature in a different way.
   */
  def dependsOnFeatures(
      sig: nir.Type.Function
  )(implicit platform: PlatformInfo): Boolean =
    vectorsOf(sig).exists { vec =>
      val size = MemoryLayout.sizeOf(vec)
      // The first comparison avoids asking clang for features of the target
      size > platform.baselineVectorSize && size > platform.commonVectorSize
    }

  /** Types of vectors passed by value, also inside of structs and arrays. */
  def vectorsOf(ty: nir.Type): Seq[nir.Type.Vector] = ty match {
    case nir.Type.Function(args, ret) => (ret +: args).flatMap(vectorsOf)
    case nir.Type.StructValue(fields) => fields.flatMap(vectorsOf)
    case nir.Type.ArrayValue(elem, _) => vectorsOf(elem)
    case vec: nir.Type.Vector         => Seq(vec)
    case _                            => Seq.empty
  }

  /** Whether a call passes vectors in a way that depends on features of the
   *  caller. Intrinsics of LLVM are not called.
   */
  def dependsOnFeatures(
      call: nir.Op.Call
  )(implicit platform: PlatformInfo): Boolean =
    dependsOnFeatures(call.ty) && !isIntrinsic(call.ptr)

  private def isIntrinsic(callee: nir.Val): Boolean = callee match {
    case nir.Val.Global(nir.Global.Member(_, sig), _) => sig.isLLVMIntrinsic
    case _                                            => false
  }
}
