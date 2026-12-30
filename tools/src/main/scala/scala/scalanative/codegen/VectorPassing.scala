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
      sig: nir.Type
  )(implicit platform: PlatformInfo): Boolean = sig match {
    case nir.Type.Function(args, ret) =>
      dependsOnFeatures(ret) || args.exists(dependsOnFeatures(_))
    case nir.Type.StructValue(fields) => fields.exists(dependsOnFeatures(_))
    case nir.Type.ArrayValue(elem, _) => dependsOnFeatures(elem)
    case _: nir.Type.Vector           =>
      MemoryLayout.sizeOf(sig) > platform.baselineVectorSize
    case _ => false
  }

  /** Whether a call passes vectors in a way that depends on features of the
   *  caller. Intrinsics of LLVM are not called.
   */
  def dependsOnFeatures(
      call: nir.Op.Call
  )(implicit platform: PlatformInfo): Boolean =
    dependsOnFeatures(call.ty) && !isIntrinsic(call.ptr)

  private def isIntrinsic(callee: nir.Val): Boolean = callee match {
    case nir.Val.Global(nir.Global.Member(_, sig), _) =>
      sig.unmangled match {
        case nir.Sig.Extern(id) => id.startsWith("llvm.")
        case _                  => false
      }
    case _ => false
  }
}
