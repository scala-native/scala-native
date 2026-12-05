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

  /** See [[CleanupLandingPads]]. */
  def supportsCleanupLandingPads: Boolean

  /** A landing pad that binds the unwind header next to the exception. */
  def genCleanupLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit

  /** `void(ptr exc, ptr header)`: resumes the raise if still owned, else
   *  throws.
   */
  def cleanupRethrow: String

  def genBlockAlloca(block: nir.ControlFlow.Block)(implicit
      sb: ShowBuilder
  ): Unit

  final lazy val gxxPersonality =
    if (useOpaquePointers) s"personality ptr $osPersonalityType"
    else s"personality i8* bitcast (i32 (...)* $osPersonalityType to i8*)"

}
