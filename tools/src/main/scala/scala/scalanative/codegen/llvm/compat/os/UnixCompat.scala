package scala.scalanative
package codegen.llvm
package compat.os

import scala.scalanative.codegen.llvm.AbstractCodeGen

private[codegen] class UnixCompat(codegen: AbstractCodeGen)
    extends OsCompat(codegen) {

  val usingCppExceptions = codegen.meta.buildConfig.usingCppExceptions

  // ARM EHABI needs `_Unwind_Resume` called from the landing pad's own frame
  private val usingArmEHABI = {
    import scala.scalanative.build.TargetTriple.Arch
    val arch =
      codegen.meta.buildConfig.compilerConfig.configuredOrDetectedTriple.arch
    Seq(Arch.arm, Arch.armeb, Arch.thumb, Arch.thumbeb).contains(arch) &&
      !codegen.meta.buildConfig.targetsApple
  }

  def supportsCleanupLandingPads: Boolean =
    !usingCppExceptions && !usingArmEHABI

  private var personalityFn: ir.GlobalId = _
  // C++ exceptions
  private var typeidFor, beginCatch, endCatch, exceptionWrapper: ir.GlobalId = _
  private var frameAddress: ir.GlobalId = _
  // Scala Native exceptions
  private var scalanativeCatch, scalanativeEnterCleanup,
      scalanativeRethrow: ir.GlobalId = _

  def personality: ir.Value = ir.Value.global(personalityFn)
  def cleanupRethrow: ir.GlobalId = scalanativeRethrow

  def genPrelude(): Unit = {
    val ptr = types.ptr
    personalityFn = declare(
      if (usingCppExceptions) "__gxx_personality_v0"
      else "scalanative_personality",
      types.i32,
      Nil,
      varargs = true
    )
    if (usingCppExceptions) {
      typeidFor = declare("llvm.eh.typeid.for", types.i32, Seq(ptr))
      beginCatch = declare("__cxa_begin_catch", ptr, Seq(ptr))
      endCatch = declare("__cxa_end_catch", types.void, Nil)
      exceptionWrapper = declareExceptionWrapper()
    } else {
      if (codegen.meta.sanitizesAddress)
        frameAddress = declare("llvm.frameaddress.p0", ptr, Seq(types.i32))
      scalanativeCatch = declare("scalanative_catch", ptr, Seq(ptr))
      scalanativeEnterCleanup =
        declare("scalanative_enter_cleanup", ptr, Seq(ptr, ptr))
      scalanativeRethrow = declare(
        "scalanative_rethrow",
        types.void,
        Seq(ptr, ptr, ptr),
        attributeList = moduleBuilder.attributes.list(fn =
          moduleBuilder.attributes.set(
            ir.Attribute.Enum(ir.AttributeKind.NoReturn)
          )
        )
      )
    }
  }

  override def genBlockAlloca(block: nir.ControlFlow.Block): Unit =
    if (block.isEntry && codegen.hasCleanupPads) {
      // ASan would move the slot out of the frame, see
      // Metadata.sanitizesRelocatedFrames
      if (codegen.meta.sanitizesAddress)
        functionBuilder.call(
          frameAddress,
          ir.Values(
            ir.Value.const(moduleBuilder.constants.int(types.i32, 0))
          ),
          codegen.cleanupFrameLocal
        )
      else functionBuilder.alloca(types.i8, codegen.cleanupFrameLocal)
    }

  def genLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit =
    if (usingCppExceptions)
      genCxxLandingPad(
        unwind,
        exceptionWrapper,
        typeidFor,
        beginCatch,
        endCatch
      )
    else // catch-all
      genUnixLandingPad(
        unwind,
        cleanup = false,
        codegen.freshLocal(types.ptr),
        scalanativeCatch,
        Nil
      )(pos, scopeId)

  def genCleanupLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {
    val nir.Next.Unwind(nir.Val.Local(excname, _), _) = unwind: @unchecked
    genUnixLandingPad(
      unwind,
      cleanup = true,
      codegen.unwindHeaderOf(excname),
      scalanativeEnterCleanup,
      Seq(ir.Value.local(codegen.cleanupFrameLocal))
    )(pos, scopeId)
  }

  /** Landing pad calling `enter` with the unwind header and `extraArgs`. */
  private def genUnixLandingPad(
      unwind: nir.Next.Unwind,
      cleanup: Boolean,
      header: ir.LocalId,
      enter: ir.GlobalId,
      extraArgs: Seq[ir.Value]
  )(pos: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
    val nir.Next.Unwind(nir.Val.Local(excname, _), next) = unwind: @unchecked
    val ptr = types.ptr
    val recTy = landingPadType
    val excpad = codegen.landingPadOf(excname)
    val excsucc = codegen.landingPadSuccOf(excname)
    val exc = codegen.localOf(excname, ptr)
    val rec = codegen.freshLocal(recTy)

    functionBuilder.startBlock(excpad)
    if (cleanup)
      functionBuilder.landingPad(
        recTy,
        cleanup = true,
        ir.Values.empty,
        Array.empty,
        rec
      )
    else {
      val catchAll = ir.Value.const(moduleBuilder.constants.nullOf(ptr))
      functionBuilder.landingPad(
        recTy,
        cleanup = false,
        ir.Values(catchAll),
        Array(false),
        rec
      )
    }
    functionBuilder.extractValue(ir.Value.local(rec), Array(0), header)
    functionBuilder.br(excsucc)

    functionBuilder.startBlock(excsucc)
    val args = ir.Value.local(header) +: extraArgs
    functionBuilder.call(enter, new ir.Values(args.map(_.bits).toArray), exc)
    codegen.dbgLocation(pos, scopeId)
    functionBuilder.br(codegen.target(next))
  }
}
