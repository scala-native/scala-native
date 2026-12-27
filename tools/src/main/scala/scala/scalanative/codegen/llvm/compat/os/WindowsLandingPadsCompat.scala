package scala.scalanative
package codegen.llvm
package compat.os

import scala.scalanative.codegen.llvm.AbstractCodeGen

/** See `build.Config.usingWindowsLandingPads`. */
private[codegen] class WindowsLandingPadsCompat(codegen: AbstractCodeGen)
    extends OsCompat(codegen) {

  private var personalityFn: ir.GlobalId = _

  def personality: ir.Value = ir.Value.global(personalityFn)

  // The landing pads receive no unwind header to resume
  def supportsCleanupLandingPads: Boolean = false

  def genCleanupLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = util.unsupported("cleanup landing pads")

  def cleanupRethrow: ir.GlobalId = util.unsupported("cleanup landing pads")

  def genPrelude(): Unit =
    personalityFn =
      declare("scalanative_personality", types.i32, Nil, varargs = true)

  def genBlockAlloca(block: nir.ControlFlow.Block): Unit = ()

  /** Unlike on Unix, the landing pad receives the exception itself. */
  def genLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {
    val nir.Next.Unwind(nir.Val.Local(excname, _), next) = unwind: @unchecked
    // The predecessor named by the phis of the handler
    val excsucc = codegen.landingPadSuccOf(excname)
    startLandingPad(
      excname,
      cleanup = false,
      codegen.localOf(excname, types.ptr)
    )
    functionBuilder.br(excsucc)
    functionBuilder.startBlock(excsucc)
    functionBuilder.br(codegen.target(next))
  }
}
