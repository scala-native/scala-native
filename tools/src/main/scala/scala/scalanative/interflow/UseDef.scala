package scala.scalanative
package interflow

import scala.collection.mutable

import scalanative.linker.Ref
import scalanative.util.unreachable

object UseDef {

  /** A definition: a block, a parameter or the result of an instruction. `deps`
   *  are the definitions it needs when it is alive.
   */
  private final class Def {
    private var deps: Array[Def] = Def.NoDeps
    private var size = 0
    var alive: Boolean = false

    def +=(dep: Def): Unit = {
      if (size == deps.length)
        deps = java.util.Arrays.copyOf(deps, if (size == 0) 4 else size * 2)
      deps(size) = dep
      size += 1
    }

    def markAlive(): Unit = if (!alive) {
      val todo = new java.util.ArrayDeque[Def]()
      todo.push(this)
      while (!todo.isEmpty()) {
        val ndef = todo.pop()
        if (!ndef.alive) {
          ndef.alive = true
          var idx = 0
          while (idx < ndef.size) {
            val dep = ndef.deps(idx)
            if (!dep.alive) todo.push(dep)
            idx += 1
          }
        }
      }
    }
  }
  private object Def {
    val NoDeps = new Array[Def](0)
  }

  /** Makes the definitions of the locals and of the labels that an instruction
   *  refers to dependencies of `of`.
   */
  private final class CollectDeps(defs: mutable.LongMap[Def])
      extends nir.Traverse {
    var of: Def = _

    private def dep(local: nir.Local): Unit = {
      val ddef = defs.getOrNull(local.id)
      if (ddef == null)
        throw new NoSuchElementException("key not found: " + local)
      of += ddef
    }

    override def onVal(value: nir.Val): Unit = {
      value match {
        case nir.Val.Local(n, _) => dep(n)
        case _                   => ()
      }
      super.onVal(value)
    }

    override def onNext(next: nir.Next): Unit = {
      if (next ne nir.Next.None) dep(next.id)
      super.onNext(next)
    }

    override def onType(ty: nir.Type): Unit = ()
  }

  private def isPure(inst: nir.Inst) = inst match {
    case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(name, _), _), _) =>
      Allowlist.pure.contains(name)
    case nir.Inst.Let(_, nir.Op.Module(name), _) =>
      Allowlist.pure.contains(name)
    case nir.Inst.Let(_, op, _) if op.isPure =>
      true
    case _ =>
      false
  }

  // Keyed by the id of the local: a `Local` key is boxed on every access
  private def apply(
      cfg: nir.ControlFlow.Graph,
      keep: nir.Inst.Let => Boolean
  ): mutable.LongMap[Def] = {
    val defs = mutable.LongMap.empty[Def]
    val blocks = cfg.all

    def enter(n: nir.Local, what: String): Def = {
      val ndef = new Def
      assert(!defs.contains(n.id), s"duplicate $what: $n")
      defs(n.id) = ndef
      ndef
    }
    def enterBlock(n: nir.Local, params: Seq[nir.Val.Local]) = {
      params.foreach(param => enterInst(param.id))
      enter(n, "label")
    }
    def enterInst(n: nir.Local) = enter(n, "local ids")

    // enter definitions
    blocks.foreach { block =>
      enterBlock(block.id, block.params)
      block.insts.foreach {
        case nir.Inst.Let(n, _, unwind) =>
          enterInst(n)
          unwind match {
            case nir.Next.None =>
              ()
            case nir.Next.Unwind(nir.Val.Local(exc, _), _) =>
              enterInst(exc)
            case _ =>
              util.unreachable
          }
        case nir.Inst.Throw(_, nir.Next.Unwind(nir.Val.Local(exc, _), _)) =>
          enterInst(exc)
        case nir.Inst.Unreachable(nir.Next.Unwind(nir.Val.Local(exc, _), _)) =>
          enterInst(exc)
        case _ => ()
      }
    }

    // enter deps
    val collect = new CollectDeps(defs)
    blocks.foreach { block =>
      val blockDef = defs(block.id.id)
      block.insts.foreach {
        case inst: nir.Inst.Let =>
          val instDef = defs(inst.id.id)
          collect.of = instDef
          collect.onInst(inst)
          if (!isPure(inst) || keep(inst)) blockDef += instDef
        case inst: nir.Inst.Cf =>
          collect.of = blockDef
          collect.onInst(inst)
        case inst =>
          unreachable
      }
    }

    defs(cfg.entry.id.id).markAlive()

    defs
  }

  /** Removes the instructions whose result is unused and that have no side
   *  effect, except the ones to `keep`.
   */
  def eliminateDeadCode(
      insts: Seq[nir.Inst],
      keep: nir.Inst.Let => Boolean = _ => false
  ): Seq[nir.Inst] = {
    val fresh = nir.Fresh(insts)
    val cfg = nir.ControlFlow.Graph(insts)
    val usedef = UseDef(cfg, keep)
    val buf = new nir.InstructionBuilder()(fresh)

    cfg.all.foreach { block =>
      if (usedef(block.id.id).alive) {
        buf += block.label
        block.insts.foreach {
          case inst @ nir.Inst.Let(n, _, _) =>
            if (usedef(n.id).alive) buf += inst
          case inst: nir.Inst.Cf =>
            buf += inst
          case _ =>
            ()
        }
      }
    }

    buf.toSeq
  }

}
