package scala.scalanative
package codegen
package llvm
package compat.os

private[codegen] abstract class OsCompat(
    protected val codegen: AbstractCodeGen
) {
  protected def moduleBuilder: ir.ModuleBuilder = codegen.moduleBuilder
  protected def functionBuilder: ir.FunctionBuilder = codegen.functionBuilder
  protected def types: ir.TypeTable = codegen.moduleBuilder.types

  /** Declares what the generated code refers to, first in the module. */
  def genPrelude(): Unit

  /** The personality function of the definitions. */
  def personality: ir.Value

  def genLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit

  /** See [[CleanupLandingPads]]. */
  def supportsCleanupLandingPads: Boolean = false

  /** A landing pad that binds the unwind header next to the exception. */
  def genCleanupLandingPad(
      unwind: nir.Next.Unwind,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = util.unsupported("cleanup landing pads")

  /** `void(ptr exc, ptr header)`: resumes the raise if still owned, else
   *  throws.
   */
  def cleanupRethrow: ir.GlobalId = util.unsupported("cleanup landing pads")

  def genBlockAlloca(block: nir.ControlFlow.Block): Unit

  /** Forgets the state of the function generated. */
  def clearFunction(): Unit = ()

  /** The result of a landing pad: the exception and its selector. */
  protected lazy val landingPadType: ir.TypeId =
    types.struct(ir.TypeIds(types.ptr, types.i32), packed = false)

  /** Declares a function, placed. */
  protected def declare(
      name: String,
      ret: ir.TypeId,
      params: Seq[ir.TypeId],
      varargs: Boolean = false,
      attributeList: ir.AttributeListId = ir.AttributeListId.Empty,
      attrs: ir.GlobalAttrs = ir.GlobalAttrs.default
  ): ir.GlobalId = {
    val fnTy =
      types.function(ret, new ir.TypeIds(params.map(_.raw).toArray), varargs)
    val id = moduleBuilder.function(name, fnTy, attributeList, attrs)
    moduleBuilder.place(id)
    id
  }

  /** Declares the type information of the C++ exception wrapper, placed. */
  protected def declareExceptionWrapper(): ir.GlobalId = {
    val ptr = types.ptr
    val id = moduleBuilder.variable(
      "_ZTIN11scalanative16ExceptionWrapperE",
      types.struct(ptr, ptr, ptr),
      isConstant = true
    )
    moduleBuilder.place(id)
    id
  }

  /** Starts a landing pad for any exception, binds what the personality passed
   *  to `result`.
   */
  protected def startLandingPad(
      excname: nir.Local,
      cleanup: Boolean,
      result: ir.LocalId
  ): Unit = {
    val rec = codegen.freshLocal(landingPadType)
    functionBuilder.startBlock(codegen.landingPadOf(excname))
    if (cleanup)
      functionBuilder.landingPad(
        landingPadType,
        cleanup = true,
        ir.Values.empty,
        Array.empty,
        rec
      )
    else {
      val catchAll = ir.Value.const(moduleBuilder.constants.nullOf(types.ptr))
      functionBuilder.landingPad(
        landingPadType,
        cleanup = false,
        ir.Values(catchAll),
        Array(false),
        rec
      )
    }
    functionBuilder.extractValue(ir.Value.local(rec), Array(0), result)
  }

  /** The landing pad catching the C++ exceptions wrapping Scala ones. */
  protected def genCxxLandingPad(
      unwind: nir.Next.Unwind,
      wrapper: ir.GlobalId,
      typeidFor: ir.GlobalId,
      beginCatch: ir.GlobalId,
      endCatch: ir.GlobalId
  ): Unit = {
    val nir.Next.Unwind(nir.Val.Local(excname, _), next) = unwind: @unchecked
    val ptr = types.ptr
    val i32 = types.i32
    val recTy = landingPadType
    val excpad = codegen.landingPadOf(excname)
    val excsucc = codegen.landingPadSuccOf(excname)
    val excfail = functionBuilder.newBlock(
      codegen.nirName(excname.id, ".landingpad.fail")
    )
    val exc = codegen.localOf(excname, ptr)
    val rec = codegen.freshLocal(recTy)
    val r0 = codegen.freshLocal(ptr)
    val r1 = codegen.freshLocal(i32)
    val id = codegen.freshLocal(i32)
    val cmp = codegen.freshLocal(types.i1)
    val w0 = codegen.freshLocal(ptr)
    val w2 = codegen.freshLocal(ptr)
    val catchSig = ir.Value.global(wrapper)

    functionBuilder.startBlock(excpad)
    functionBuilder.landingPad(
      recTy,
      cleanup = false,
      ir.Values(catchSig),
      Array(false),
      rec
    )
    functionBuilder.extractValue(ir.Value.local(rec), Array(0), r0)
    functionBuilder.extractValue(ir.Value.local(rec), Array(1), r1)
    functionBuilder.call(typeidFor, ir.Values(catchSig), id)
    functionBuilder.icmp(
      ir.IntPredicate.Eq,
      ir.Value.local(r1),
      ir.Value.local(id),
      cmp
    )
    functionBuilder.condBr(ir.Value.local(cmp), excsucc, excfail)

    functionBuilder.startBlock(excsucc)
    functionBuilder.call(beginCatch, ir.Values(ir.Value.local(r0)), w0)
    functionBuilder.gep(
      ptr,
      ir.Value.local(w0),
      ir.Values(ir.Value.const(moduleBuilder.constants.int(i32, 1))),
      w2
    )
    functionBuilder.load(ptr, ir.Value.local(w2), exc)
    functionBuilder.call(endCatch, ir.Values.empty)
    functionBuilder.br(codegen.target(next))

    functionBuilder.startBlock(excfail)
    functionBuilder.resume(ir.Value.local(rec))
  }
}
