package scala.scalanative
package codegen.llvm
package compat.os

import scala.scalanative.codegen.llvm.AbstractCodeGen
import scala.scalanative.codegen.llvm.Metadata.DILocation
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.ShowBuilder

private[codegen] class UnixCompat(codegen: AbstractCodeGen)
    extends OsCompat(codegen) {

  import codegen.{pointerType => ptrT}

  val excRecTy = s"{ $ptrT, i32 }"

  final val scalanativeCatch = "@scalanative_catch"
  final val scalanativeEnterCleanup = "@scalanative_enter_cleanup"
  final val scalanativeRethrow = "@scalanative_rethrow"

  final val cppExceptionWrapperTy = "@_ZTIN11scalanative16ExceptionWrapperE"
  final val cxaBeginCatch = "@__cxa_begin_catch"
  final val cxaEndCatch = "@__cxa_end_catch"

  val usingCppExceptions = codegen.meta.buildConfig.usingCppExceptions

  protected val osPersonalityType: String =
    if (usingCppExceptions) "@__gxx_personality_v0"
    else "@scalanative_personality"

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

  def cleanupRethrow: String = scalanativeRethrow

  override def genBlockAlloca(block: nir.ControlFlow.Block)(implicit
      sb: ShowBuilder
  ): Unit =
    if (block.isEntry && codegen.hasCleanupPads) {
      sb.newline()
      sb.str(s"${codegen.cleanupFrameName} = alloca i8")
    }

  def genLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit =
    if (usingCppExceptions) genCppLandingPad(unwind)
    else // catch-all
      genUnixLandingPad(
        unwind,
        s"catch $ptrT null",
        "%_" + fresh().id,
        scalanativeCatch
      )

  private def genCppLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit = {
    import sb._
    val nir.Next.Unwind(nir.Val.Local(excname, _), next) = unwind: @unchecked

    val excpad = "_" + excname.id + ".landingpad"
    val excsucc = excpad + ".succ"
    val excfail = excpad + ".fail"

    val exc = "%_" + excname.id
    val rec, r0, r1, id, cmp = "%_" + fresh().id
    val w0, w1, w2 = "%_" + fresh().id
    val catchSig =
      if (useOpaquePointers) s"$ptrT $cppExceptionWrapperTy"
      else s"i8* bitcast ({ i8*, i8*, i8* }* $cppExceptionWrapperTy to i8*)"

    def line(s: String) = { newline(); str(s) }

    line(s"$excpad:")
    indent()
    line(s"$rec = landingpad $excRecTy catch $catchSig")
    line(s"$r0 = extractvalue $excRecTy $rec, 0")
    line(s"$r1 = extractvalue $excRecTy $rec, 1")
    line(s"$id = call i32 @llvm.eh.typeid.for($catchSig)")
    line(s"$cmp = icmp eq i32 $r1, $id")
    line(s"br i1 $cmp, label %$excsucc, label %$excfail")
    unindent()

    line(s"$excsucc:")
    indent()
    line(s"$w0 = call $ptrT $cxaBeginCatch($ptrT $r0)")
    if (useOpaquePointers) {
      line(s"$w2 = getelementptr ptr, ptr $w0, i32 1")
      line(s"$exc = load ptr, ptr $w2")
    } else {
      line(s"$w1 = bitcast i8* $w0 to i8**")
      line(s"$w2 = getelementptr i8*, i8** $w1, i32 1")
      line(s"$exc = load i8*, i8** $w2")
    }
    line(s"call void $cxaEndCatch()")
    str("br ")
    codegen.genNext(next)
    unindent()

    line(s"$excfail:")
    indent()
    line(s"resume $excRecTy $rec")
    unindent()
  }

  def genCleanupLandingPad(
      unwind: nir.Next.Unwind
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit = {
    val nir.Next.Unwind(nir.Val.Local(excname, _), _) = unwind: @unchecked
    genUnixLandingPad(
      unwind,
      "cleanup",
      codegen.unwindHeaderName(excname),
      scalanativeEnterCleanup,
      Seq(s"$ptrT ${codegen.cleanupFrameName}")
    )
  }

  /** Landing pad calling `enter` with the unwind header and `extraArgs`. */
  private def genUnixLandingPad(
      unwind: nir.Next.Unwind,
      clause: String,
      header: String,
      enter: String,
      extraArgs: Seq[String] = Nil
  )(implicit
      fresh: nir.Fresh,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      scopes: MetadataCodeGen.DefnScopes
  ): Unit = {
    import sb._
    val nir.Next.Unwind(nir.Val.Local(excname, _), next) = unwind: @unchecked
    val excpad = "_" + excname.id + ".landingpad"
    val excsucc = excpad + ".succ"
    val exc = "%_" + excname.id
    val rec = "%_" + fresh().id
    def line(s: String) = { newline(); str(s) }

    line(s"$excpad:")
    indent()
    line(s"$rec = landingpad $excRecTy $clause")
    line(s"$header = extractvalue $excRecTy $rec, 0")
    line(s"br label %$excsucc")
    unindent()

    line(s"$excsucc:")
    indent()
    val args = (s"$ptrT $header" +: extraArgs).mkString(", ")
    line(s"$exc = call $ptrT $enter($args)")
    codegen.dbg(",", codegen.toDILocation(pos, scopeId))
    line("br ")
    codegen.genNext(next)
    unindent()
  }

  def genPrelude()(implicit builder: ShowBuilder): Unit = {
    import builder._
    line(s"declare i32 $osPersonalityType(...)")
    if (usingCppExceptions) {
      line(s"declare i32 @llvm.eh.typeid.for($ptrT)")
      line(s"declare $ptrT $cxaBeginCatch($ptrT)")
      line(s"declare void $cxaEndCatch()")
      line(
        s"$cppExceptionWrapperTy = external constant { $ptrT, $ptrT, $ptrT }"
      )
    } else {
      line(s"declare $ptrT $scalanativeCatch($ptrT)")
      line(s"declare $ptrT $scalanativeEnterCleanup($ptrT, $ptrT)")
      line(s"declare void $scalanativeRethrow($ptrT, $ptrT, $ptrT) noreturn")
    }
  }

}
