package scala.scalanative
package codegen
package llvm

import scala.collection.mutable

import scala.scalanative.nir.ControlFlow.{Block, Graph => CFG}

/** Finds `finally` handlers that can be emitted as cleanup landing pads.
 *
 *  A catch-all `finally` catches and throws anew, restarting the raise in every
 *  frame. A cleanup landing pad is skipped by the search phase and resumes the
 *  raise instead.
 *
 *  A handler qualifies if its exception, through copies and block arguments, is
 *  only rethrown to the caller and no path from it returns. A local throw
 *  reaches the handler without a raise, so the unwind header is carried next to
 *  the exception and is null in that case.
 */
private[llvm] object CleanupLandingPads {

  /** Exceptions of cleanup landing pads and the values derived from them. */
  type Tracked = collection.Set[nir.Local]

  val empty: Tracked = Set.empty

  def isThrow(op: nir.Op): Boolean = op match {
    case nir.Op.Call(_, nir.Val.Global(name, _), Seq(_)) =>
      name == Lower.throwName
    case _ => false
  }

  /** The block arguments passed by `next`. */
  def labelArgs(next: nir.Next): Seq[nir.Val] = next match {
    case nir.Next.Label(_, args)                     => args
    case nir.Next.Case(_, nir.Next.Label(_, args))   => args
    case nir.Next.Unwind(_, nir.Next.Label(_, args)) => args
    case _                                           => Nil
  }

  def apply(cfg: CFG): Tracked = {
    val handlers = mutable.LinkedHashMap.empty[Block, List[nir.Local]]
    cfg.all.foreach(_.outEdges.foreach {
      case nir.ControlFlow
            .Edge(_, to, nir.Next.Unwind(exc: nir.Val.Local, _)) =>
        handlers(to) = exc.id :: handlers.getOrElse(to, Nil)
      case _ => ()
    })
    if (handlers.isEmpty) return empty

    val tracked = mutable.Set.empty[nir.Local]
    handlers.foreach {
      case (handler, excs) =>
        analyze(handler).foreach { derived =>
          tracked ++= derived
          tracked ++= excs
        }
    }
    tracked
  }

  /** Values derived from the exception of `handler`, if it qualifies. */
  private def analyze(handler: Block): Option[collection.Set[nir.Local]] = {
    val onlyUnwindEdges = handler.inEdges.forall {
      case nir.ControlFlow.Edge(
            _,
            _,
            nir.Next.Unwind(exc, nir.Next.Label(_, Seq(arg)))
          ) =>
        arg == exc
      case _ => false
    }
    if (!onlyUnwindEdges) return None

    // No block reachable from the handler may return
    val region = mutable.LinkedHashSet(handler)
    val worklist = mutable.Stack(handler)
    while (worklist.nonEmpty) {
      val block = worklist.pop()
      if (block.insts.last.isInstanceOf[nir.Inst.Ret]) return None
      block.succ.foreach { b =>
        if (region.add(b)) worklist.push(b)
      }
    }

    // The exception, through copies and block arguments
    val derived = mutable.Set(handler.params.head.id)
    def isDerived(v: nir.Val) = v match {
      case nir.Val.Local(id, _) => derived.contains(id)
      case _                    => false
    }
    var changed = true
    while (changed) {
      changed = false
      region.foreach { block =>
        block.insts.foreach {
          case nir.Inst.Let(n, nir.Op.Copy(v), _) if isDerived(v) =>
            changed |= derived.add(n)
          case _ => ()
        }
        block.outEdges.foreach { edge =>
          labelArgs(edge.next).zip(edge.to.params).foreach {
            case (arg, param) if isDerived(arg) =>
              changed |= derived.add(param.id)
            case _ => ()
          }
        }
      }
    }

    val uses = new UsesOf(derived)
    var rethrown = false
    val qualifies = region.forall { block =>
      block.insts.forall {
        case nir.Inst.Let(_, nir.Op.Copy(_), _) => true
        case nir.Inst.Let(_, op @ nir.Op.Call(_, _, Seq(arg)), unwind)
            if isThrow(op) && isDerived(arg) =>
          rethrown = true
          unwind eq nir.Next.None
        // The null check before a throw
        case nir.Inst.Let(
              _,
              nir.Op.Comp(nir.Comp.Ieq | nir.Comp.Ine, _, l, r),
              _
            )
            if isDerived(l) && r == nir.Val.Null ||
              l == nir.Val.Null && isDerived(r) =>
          true
        case nir.Inst.Let(_, op, _)       => !uses(op)
        case nir.Inst.If(cond, _, _)      => !isDerived(cond)
        case nir.Inst.Switch(scrut, _, _) => !isDerived(scrut)
        case nir.Inst.Throw(v, _)         => !isDerived(v)
        case _                            => true
      }
    }
    if (qualifies && rethrown) Some(derived) else None
  }

  private final class UsesOf(locals: collection.Set[nir.Local])
      extends nir.Traverse {
    private var found = false
    def apply(op: nir.Op): Boolean = {
      found = false
      onOp(op)
      found
    }
    override def onVal(value: nir.Val): Unit = value match {
      case nir.Val.Local(id, _) if locals.contains(id) => found = true
      case _                                           => super.onVal(value)
    }
  }
}
