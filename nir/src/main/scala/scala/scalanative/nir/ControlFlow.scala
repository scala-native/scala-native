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
    // Most blocks have one or two edges each way
    val inEdges = new mutable.ArrayBuffer[Edge](2)
    val outEdges = new mutable.ArrayBuffer[Edge](2)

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

    // A block is unique within its graph. Blocks are keys of maps and sets,
    // and a structural hash would hash every instruction of the block.
    override def equals(other: Any): Boolean =
      this eq other.asInstanceOf[AnyRef]
    override def hashCode(): Int = id.hashCode()
  }

  final class Graph(
      val entry: Block,
      val all: Seq[Block],
      blocks: LocalMap[Block]
  ) {

    /** The block labelled `id`. */
    def block(id: Local): Block = blocks(id)

    /** The block labelled `id` if it is reachable. */
    def blockOption(id: Local): Option[Block] = blocks.get(id)
  }

  object Graph {
    def apply(instructions: Seq[Inst]): Graph = {
      assert(instructions.nonEmpty)
      // Blocks are sliced out by index, which is linear in a list
      val insts = instructions.toIndexedSeq

      // For each label: its index, the end (exclusive) of its block, i.e.
      // the first control-flow instruction after it, and the label itself.
      // Computed in one backward pass: searching for the end of each block
      // with `indexWhere(_, from)` walks an iterator from the start of the
      // method in Scala 2.12, which made the graph quadratic in method size.
      val locations = {
        val entries = LocalMap.empty[(Int, Int, Inst.Label)]
        // 0 when no control-flow instruction follows, as `indexWhere + 1` gave
        var end = 0
        var i = insts.length - 1
        val it = insts.reverseIterator
        while (it.hasNext) {
          it.next() match {
            case inst: Inst.Label =>
              // The last definition of a label wins, as in a forward pass
              if (!entries.contains(inst.id)) entries(inst.id) = (i, end, inst)
            case _: Inst.Cf => end = i + 1
            case _          => ()
          }
          i -= 1
        }

        entries
      }

      val blocks = LocalMap.empty[Block]
      var todo = List.empty[Block]

      def edge(from: Block, to: Block, next: Next) = {
        val e = Edge(from, to, next)
        from.outEdges += e
        to.inEdges += e
      }

      def block(local: Local)(implicit pos: SourcePosition): Block =
        blocks.getOrElseUpdate(
          local, {
            // No `val (k, Inst.Label(n, params)) = ...` pattern: it builds a
            // tuple of the bound variables, boxing the Local `n`.
            val location = locations(local)
            val k = location._1
            val end = location._2
            val label = location._3

            // copy all instruction up until and including
            // first control-flow instruction after the label
            val body = insts.slice(k + 1, end)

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
        case Inst.Label(id, _) if blocks.contains(id) =>
          blocks(id)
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
