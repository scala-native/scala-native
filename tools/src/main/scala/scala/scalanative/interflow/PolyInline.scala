package scala.scalanative
package interflow

import scala.collection.mutable

import scalanative.codegen.Lower
import scalanative.linker._

private[interflow] trait PolyInline { self: Interflow =>

  object PolyInlined {
    def unapply(input: (nir.Val, Seq[nir.Val]))(implicit
        state: State,
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Option[nir.Val] = {
      val (value, eargs) = input
      value match {
        case DelayedRef(op: nir.Op.Method) =>
          mode match {
            case build.Mode.Debug =>
              None

            case _: build.Mode.Release =>
              val targets = polyTargets(op)
              val classes = targets.map(_._1)
              val classesCount = classes.size
              val impls = targets.map(_._2).distinct
              val implsCount = impls.size

              val shallPolyInline =
                if (mode == build.Mode.ReleaseFast || mode == build.Mode.ReleaseSize) {
                  classesCount <= 8 && implsCount == 2
                } else {
                  classesCount <= 16 && implsCount >= 2 && implsCount <= 4
                }

              if (shallPolyInline) {
                in(s"polyinline ${op.obj.ty.show} ${op.sig.show}") {
                  Some(
                    polyInline(op, eargs.toIndexedSeq, targets, classes, impls)
                  )
                }
              } else {
                log(
                  s"no reason to polyinline ${op.obj.ty.show} ${op.sig.show}}"
                )
                None
              }
          }
        case _ => None
      }
    }
  }

  private def polyTargets(
      op: nir.Op.Method
  )(implicit state: State): IndexedSeq[(Class, nir.Global.Member)] = {
    val nir.Op.Method(obj, sig) = op

    val objty = obj match {
      case InstanceRef(ty) =>
        ty
      case _ =>
        obj.ty
    }

    val res = objty match {
      case ExactClassRef(cls, _) =>
        cls.resolve(sig).map(g => (cls, g)).toIndexedSeq
      case ClassRef(cls) if !sig.isVirtual =>
        cls.resolve(sig).map(g => (cls, g)).toIndexedSeq
      case ScopeRef(scope) =>
        // Arrays of references share ObjectArray's methods
        analysis.implementations(scope, sig).filterNot(_._1.isSyntheticArray)
      case _ =>
        IndexedSeq.empty
    }

    // the only case when result won't be empty or one element seq is reading from `scop.implementors`
    // scop.implementors are prestorted by the same way => I don't need sort here.
    // The last target is unguarded, the only one any array of references
    // reaches: ObjectArray
    res.indexWhere(_._1.hasRuntimeSubclasses) match {
      case -1  => res
      case idx => res.patch(idx, Nil, 1) :+ res(idx)
    }
  }

  private def polyInline(
      op: nir.Op.Method,
      args: IndexedSeq[nir.Val],
      targets: IndexedSeq[(Class, nir.Global.Member)],
      classes: IndexedSeq[Class],
      impls: IndexedSeq[nir.Global.Member]
  )(implicit
      state: State,
      analysis: ReachabilityAnalysis.Result,
      srcPosition: nir.SourcePosition,
      scopeIdId: nir.ScopeId
  ): nir.Val = {
    import state.{emit, fresh, materialize}

    val obj = materialize(op.obj)
    val margs = args.map(materialize(_))

    val checkLabels = IndexedSeq.fill(targets.size - 1)(fresh())
    val callLabels = IndexedSeq.fill(impls.size)(fresh())
    val callLabelIndex =
      (0 until targets.size).map(i => impls.indexOf(targets(i)._2)).toIndexedSeq
    val mergeLabel = fresh()

    for (idx <- 0.until(checkLabels.length)) {
      val checkLabel = checkLabels(idx)
      if (idx > 0) {
        emit.label(checkLabel)
      }
      val cls = classes(idx)
      // A test of the class header, lowered with the null guard of `obj`
      def test() = state.emit(
        nir.Op.Call(
          Lower.ObjectHasRttiRefSig,
          Lower.ObjectHasRtti,
          Seq(obj, nir.Val.Global(cls.name, nir.Rt.Class))
        )
      )
      // Only the first test dominates the code after the type switch
      val key = (obj, cls.name)
      val isCls =
        if (idx > 0) test()
        else
          state.classTests.getOrElse(
            key, {
              val first = test()
              state.classTests += key -> first
              first
            }
          )
      if (idx < targets.size - 2) {
        emit.branch(
          isCls,
          nir.Next(callLabels(callLabelIndex(idx))),
          nir.Next(checkLabels(idx + 1))
        )
      } else {
        emit.branch(
          isCls,
          nir.Next(callLabels(callLabelIndex(idx))),
          nir.Next(callLabels(callLabelIndex(idx + 1)))
        )
      }
    }

    val rettys = mutable.UnrolledBuffer.empty[nir.Type]

    for (i <- 0.until(callLabels.length)) {
      val callLabel = callLabels(i)
      val m = impls(i)

      emit.label(callLabel, Seq.empty)
      val ty = originalFunctionType(m)
      val nir.Type.Function(argtys, retty) = ty
      rettys += retty

      val cargs = margs.zip(argtys).map {
        case (value, argty) =>
          if (Sub.is(value.ty, argty)) value
          else emit.conv(nir.Conv.Bitcast, argty, value, nir.Next.None)
      }
      // Keep each target's virtual heap and cached expressions branch-local.
      // Arguments are materialized above; materializing the result before the
      // join means no branch-local allocation needs to escape into State.
      // Follow the direct-call path so an unvisited target is optimized before
      // shallInline examines it, including argument-type specialization.
      val (target, targetType) = visitDuplicate(m, cargs.map(_.ty))
        .map(defn => (defn.name, defn.ty))
        .getOrElse {
          visitRoot(m)
          (m, ty)
        }
      val callState = state.fullClone(callLabel)
      // Each target is called in place of the instruction being evaluated
      callState.handler = state.handler
      callState.fresh = fresh
      callState.emit = new nir.InstructionBuilder()(fresh)
      val value =
        if (shallInline(target, cargs)(callState, analysis))
          `inline`(target, cargs)(callState, analysis, scopeIdId)
        else
          callState.emit(
            nir.Op.Call(targetType, nir.Val.Global(target, nir.Type.Ptr), cargs)
          )
      val res = callState.materialize(value)
      emit ++= callState.emit
      callState.sites.foreach(state.addSite)
      if (preserveDebugInfo) {
        state.localNames.addMissing(callState.localNames)
        state.virtualNames.addMissing(callState.virtualNames)
      }
      emit.jump(nir.Next.Label(mergeLabel, Seq(res)))
    }

    val result = nir.Val.Local(fresh(), Sub.lub(rettys.toSeq, Some(op.resty)))
    emit.label(mergeLabel, Seq(result))

    result
  }

}
