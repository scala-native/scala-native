package scala.scalanative
package codegen.llvm
package compat.os

import scala.scalanative.codegen.llvm.AbstractCodeGen

private[codegen] class WindowsGnuCompat(codegen: AbstractCodeGen)
    extends OsCompat(codegen) {

  private var personalityFn, typeidFor, beginCatch, endCatch,
      exceptionWrapper: ir.GlobalId = _

  def personality: ir.Value = ir.Value.global(personalityFn)

  override def genBlockAlloca(block: nir.ControlFlow.Block): Unit = ()

  // Cleanup landing pads need the Scala Native personality
  def supportsCleanupLandingPads: Boolean = false

  def genCleanupLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = util.unsupported("cleanup landing pads")

  def cleanupRethrow: ir.GlobalId = util.unsupported("cleanup landing pads")

  def genLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit =
    genCxxLandingPad(unwind, exceptionWrapper, typeidFor, beginCatch, endCatch)

  def genPrelude(): Unit = {
    val ptr = types.ptr
    val dsoLocal = ir.GlobalAttrs(dsoLocal = true)
    typeidFor = declare("llvm.eh.typeid.for", types.i32, Seq(ptr))
    personalityFn = declare(
      if (codegen.meta.buildConfig.compilerConfig.is32BitPlatform)
        "__gxx_personality_v0"
      else "__gxx_personality_seh0",
      types.i32,
      Nil,
      varargs = true,
      attrs = dsoLocal
    )
    beginCatch = declare("__cxa_begin_catch", ptr, Seq(ptr), attrs = dsoLocal)
    endCatch = declare("__cxa_end_catch", types.void, Nil, attrs = dsoLocal)
    exceptionWrapper = declareExceptionWrapper()
  }
}
