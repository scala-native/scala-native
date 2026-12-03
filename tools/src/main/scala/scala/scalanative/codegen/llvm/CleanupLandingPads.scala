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

  final class Result(
      /** Handlers entered through cleanup landing pads. */
      val handlers: Set[nir.Local],
      /** Values that carry the unwind header of the exception in flight. */
      val tracked: Set[nir.Local]
  ) {
    def isEmpty: Boolean = handlers.isEmpty
  }

  val empty = new Result(Set.empty, Set.empty)

  def isThrow(op: nir.Op): Boolean = op match {
    case nir.Op.Call(_, nir.Val.Global(name, _), Seq(_)) =>
      name == Lower.throwName
    case _ => false
  }

  def apply(cfg: CFG): Result = {
    val unwindEdges = cfg.all.flatMap(_.outEdges).collect {
      case nir.ControlFlow.Edge(
            _,
            to,
            nir.Next.Unwind(exc: nir.Val.Local, _)
          ) =>
        to -> exc
    }
    if (unwindEdges.isEmpty) return empty

    val handlers = mutable.Set.empty[nir.Local]
    val tracked = mutable.Set.empty[nir.Local]
    unwindEdges.groupBy(_._1).foreach {
      case (handler, edges) =>
        analyze(handler).foreach { derived =>
          handlers += handler.id
          tracked ++= derived
          edges.foreach { case (_, exc) => tracked += exc.id }
        }
    }
    new Result(handlers.toSet, tracked.toSet)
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
    if (!onlyUnwindEdges || handler.params.size != 1) return None

    // Blocks reachable from the handler, by any edge
    val region = mutable.LinkedHashSet(handler)
    val worklist = mutable.Stack(handler)
    while (worklist.nonEmpty) {
      worklist.pop().succ.foreach { b =>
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
        block.outEdges.foreach {
          case nir.ControlFlow.Edge(_, to, next) =>
            val args = next match {
              case nir.Next.Label(_, args)                   => args
              case nir.Next.Case(_, nir.Next.Label(_, args)) => args
              case _                                         => Nil
            }
            args.zip(to.params).foreach {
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
        case _: nir.Inst.Ret                    => false
        case nir.Inst.Let(_, nir.Op.Copy(_), _) => true
        case nir.Inst.Let(_, op @ nir.Op.Call(_, _, Seq(arg)), unwind)
            if isThrow(op) && isDerived(arg) =>
          rethrows += 1
          unwind eq nir.Next.None
        // The null check before a throw
        case nir.Inst.Let(_, nir.Op.Comp(_, _, l, r), _) =>
          (isDerived(l) || l == nir.Val.Null) &&
            (isDerived(r) || r == nir.Val.Null) ||
            !isDerived(l) && !isDerived(r)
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
