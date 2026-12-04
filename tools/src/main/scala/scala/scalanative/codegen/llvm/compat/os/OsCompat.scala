package scala.scalanative
package codegen
package llvm
package compat.os

import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.ShowBuilder

private[codegen] abstract class OsCompat(
    protected val codegen: AbstractCodeGen
) {

  protected def osPersonalityType: String

  def useOpaquePointers = codegen.meta.platform.useOpaquePointers

  def genPrelude()(implicit sb: ShowBuilder): Unit
  def genLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit

  /** Whether `genCleanupLandingPad` and `cleanupRethrow` are supported, see
   *  [[CleanupLandingPads]].
   */
  def supportsCleanupLandingPads: Boolean = false

  /** A landing pad that keeps the raise in progress: the search phase skips it,
   *  the unwind header is bound next to the exception.
   */
  def genCleanupLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit = util.unsupported("cleanup landing pads")

  /** `void(ptr exc, ptr unwindHeader)`: throws `exc` received by a cleanup
   *  landing pad again, resumes the raise if `unwindHeader` is not null.
   */
  def cleanupRethrow: String = util.unsupported("cleanup landing pads")

  def genBlockAlloca(block: nir.ControlFlow.Block)(implicit
      sb: ShowBuilder
  ): Unit

  final lazy val gxxPersonality =
    if (useOpaquePointers) s"personality ptr $osPersonalityType"
    else s"personality i8* bitcast (i32 (...)* $osPersonalityType to i8*)"

}
