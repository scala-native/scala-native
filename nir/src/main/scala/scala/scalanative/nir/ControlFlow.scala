package scala.scalanative
package nir

import scala.collection.mutable

import util.unsupported

/** Analysis that's used to answer following questions:
 *
 *  * What are the predecessors of given block?
 *
 *  * What are the successors of given block?
 */
private[scalanative] object ControlFlow {
  final case class Edge(from: Block, to: Block, next: Next)

  final case class Block(
      id: Local,
      params: Seq[Val.Local],
      insts: Seq[Inst],
      isEntry: Boolean
  )(implicit val pos: SourcePosition) {
    val inEdges = mutable.UnrolledBuffer.empty[Edge]
    val outEdges = mutable.UnrolledBuffer.empty[Edge]

    lazy val splitCount: Int = {
      var count = 0
      insts.foreach {
        case Inst.Let(_, _: Op.Call, unwind) if unwind ne Next.None =>
          count += 1
        case _ =>
          ()
      }
      count
    }

    def pred = inEdges.map(_.from)
    def succ = outEdges.map(_.to)
    def label = Inst.Label(id, params)
    def show = id.show
  }

  final class Graph(
      val entry: Block,
      val all: Seq[Block],
      blocksById: mutable.LongMap[Block]
  ) {

    /** Keyed by the raw Long id internally: a mutable.Map[Local, _] boxes every
     *  Local (an AnyVal wrapping a Long) on every insert and lookup. Built on
     *  first use, `block` and `blockOption` don't need it.
     */
    lazy val find: mutable.Map[Local, Block] = {
      val m = mutable.Map.empty[Local, Block]
      blocksById.foreach { case (id, b) => m(Local(id)) = b }
      m
    }

    /** The block labelled `id`, without boxing it (unlike `find(id)`). */
    def block(id: Local): Block = blocksById(id.id)

    /** The block labelled `id` if it is reachable, without boxing `id`. */
    def blockOption(id: Local): Option[Block] = blocksById.get(id.id)
  }

  object Graph {
    def apply(instructions: Seq[Inst]): Graph = {
      assert(instructions.nonEmpty)
      // Blocks are sliced out by index, which is linear in a list
      val insts = instructions.toIndexedSeq

      val locations = {
        val entries = mutable.LongMap.empty[(Int, Inst.Label)]
        var i = 0
        insts.foreach { inst =>
          inst match {
            case inst: Inst.Label => entries(inst.id.id) = (i, inst)
            case _                => ()
          }

          i += 1
        }

        entries
      }

      val blocks = mutable.LongMap.empty[Block]
      var todo = List.empty[Block]

      def edge(from: Block, to: Block, next: Next) = {
        val e = Edge(from, to, next)
        from.outEdges += e
        to.inEdges += e
      }

      def block(local: Local)(implicit pos: SourcePosition): Block =
        blocks.getOrElseUpdate(
          local.id, {
            // No `val (k, Inst.Label(n, params)) = ...` pattern: it builds a
            // tuple of the bound variables, boxing the Local `n`.
            val location = locations(local.id)
            val k = location._1
            val label = location._2

            // copy all instruction up until and including
            // first control-flow instruction after the label
            val firstInst = k + 1
            val body = insts.slice(
              firstInst,
              insts.indexWhere(_.isInstanceOf[Inst.Cf], from = firstInst) + 1
            )

            val block = Block(label.id, label.params, body, isEntry = k == 0)
            todo ::= block
            block
          }
        )

      def visit(node: Block): Unit = {
        val insts :+ cf = node.insts: @unchecked
        insts.foreach {
          case inst @ Inst.Let(_, op, unwind) if unwind ne Next.None =>
            edge(node, block(unwind.id)(inst.pos), unwind)
          case _ =>
            ()
        }
        implicit val pos: SourcePosition = cf.pos

        cf match {
          case _: Inst.Ret =>
            ()
          case Inst.Jump(next) =>
            edge(node, block(next.id), next)
          case Inst.If(_, next1, next2) =>
            edge(node, block(next1.id), next1)
            edge(node, block(next2.id), next2)
          case Inst.LinktimeIf(_, next1, next2) =>
            edge(node, block(next1.id), next1)
            edge(node, block(next2.id), next2)
          case Inst.Switch(_, default, cases) =>
            edge(node, block(default.id), default)
            cases.foreach { case_ => edge(node, block(case_.id), case_) }
          case Inst.Throw(_, next) =>
            if (next ne Next.None) {
              edge(node, block(next.id), next)
            }
          case Inst.Unreachable(next) =>
            if (next ne Next.None) {
              edge(node, block(next.id), next)
            }
          case inst =>
            unsupported(inst)
        }
      }

      val entryInst = insts.head.asInstanceOf[Inst.Label]
      val entry = block(entryInst.id)(entryInst.pos)

      // No separate "visited" set needed: `block()` only ever pushes a given
      // local onto `todo` the first time it's discovered (getOrElseUpdate),
      // so every element popped here is visited exactly once.
      while (todo.nonEmpty) {
        val block = todo.head
        todo = todo.tail
        visit(block)
      }

      val all = insts.collect {
        case Inst.Label(id, _) if blocks.contains(id.id) =>
          blocks(id.id)
      }

      new Graph(entry, all, blocks)
    }
  }

  def removeDeadBlocks(insts: Seq[Inst]): Seq[Inst] = {
    val cfg = ControlFlow.Graph(insts)
    val buf = new nir.InstructionBuilder()(Fresh(insts))

    cfg.all.foreach { b =>
      buf += b.label
      buf ++= b.insts
    }

    buf.toSeq
  }
}
