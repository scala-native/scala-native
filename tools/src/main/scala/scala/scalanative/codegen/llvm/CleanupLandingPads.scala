package scala.scalanative
package codegen
package llvm

import scala.collection.mutable

import scala.scalanative.nir.ControlFlow.{Block, Graph => CFG}

/** Finds the exception handlers that can be emitted as cleanup landing pads.
 *
 *  A `finally` is lowered to a handler that catches every exception, runs the
 *  finalizer and throws the exception again. Caught that way, each frame with a
 *  `finally` restarts the raise: a new search phase and a new cleanup phase
 *  over the rest of the stack. A cleanup landing pad is skipped by the search
 *  phase and entered only in the cleanup phase, then the raise continues with
 *  `_Unwind_Resume`.
 *
 *  A handler qualifies if the exception it receives, followed through copies
 *  and block arguments, is only thrown again to the caller, and no path from it
 *  returns. That rules out every handler that may keep the exception: catch
 *  cases test its type, and a finalizer that returns or jumps out never ends in
 *  a throw.
 *
 *  The exception reaching a rethrow site may also come from a throw in the same
 *  function, which jumps to the handler without raising: the code generator
 *  carries the unwind header next to the exception, null when there is none,
 *  and only resumes the raise when it is set.
 */
private[llvm] object CleanupLandingPads {

  /** Values that carry the unwind header of the exception in flight: the
   *  exceptions received by cleanup landing pads and the values derived from
   *  them.
   */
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

  /** The values derived from the exception received by `handler`, if it can be
   *  entered through a cleanup landing pad.
   */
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

    // Blocks reachable from the handler, by any edge. None of them may return:
    // that is how a catch case or a finalizer keeps the exception.
    val region = mutable.LinkedHashSet(handler)
    val worklist = mutable.Stack(handler)
    while (worklist.nonEmpty) {
      val block = worklist.pop()
      if (block.insts.exists(_.isInstanceOf[nir.Inst.Ret])) return None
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
    var rethrows = 0
    val qualifies = region.forall { block =>
      block.insts.forall {
        case nir.Inst.Let(_, nir.Op.Copy(_), _) => true
        case nir.Inst.Let(_, op @ nir.Op.Call(_, _, Seq(arg)), unwind)
            if isThrow(op) && isDerived(arg) =>
          rethrows += 1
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
    if (qualifies && rethrows > 0) Some(derived) else None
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
