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
      blocks: mutable.LongMap[Block]
  ) {

    /** The block labelled `id`. */
    def block(id: Local): Block = {
      val block = blocks.getOrNull(id.id)
      if (block == null)
        throw new NoSuchElementException("key not found: " + id)
      block
    }

    /** The block labelled `id` if it is reachable. */
    def blockOption(id: Local): Option[Block] =
      Option(blocks.getOrNull(id.id))
  }

  /** The instructions of a block: a view of a range of the instructions of the
   *  method, which are not copied.
   */
  private final class InstSlice(insts: Array[Inst], from: Int, val length: Int)
      extends scala.collection.immutable.IndexedSeq[Inst] {
    def apply(idx: Int): Inst = {
      if (idx < 0 || idx >= length) throw new IndexOutOfBoundsException(s"$idx")
      insts(from + idx)
    }
    override def isEmpty: Boolean = length == 0
    override def head: Inst = apply(0)
    override def last: Inst = apply(length - 1)
    override def foreach[U](f: Inst => U): Unit = {
      var idx = from
      val end = from + length
      while (idx < end) {
        f(insts(idx))
        idx += 1
      }
    }
  }

  object Graph {
    def apply(instructions: Seq[Inst]): Graph = {
      assert(instructions.nonEmpty)
      val insts = instructions.toArray

      // The index of each label and the end (exclusive) of its block, i.e.
      // the first control-flow instruction after it. Computed in one
      // backward pass: searching for the end of each block with
      // `indexWhere(_, from)` walks an iterator from the start of the method
      // in Scala 2.12, which made the graph quadratic in method size.
      // Keyed by the id of the label: a `Local` key is boxed on every access.
      val starts = mutable.LongMap.empty[Int]
      val ends = new Array[Int](insts.length)
      locally {
        // 0 when no control-flow instruction follows, as `indexWhere + 1` gave
        var end = 0
        var i = insts.length - 1
        while (i >= 0) {
          insts(i) match {
            case inst: Inst.Label =>
              // The last definition of a label wins, as in a forward pass
              if (!starts.contains(inst.id.id)) starts(inst.id.id) = i
              ends(i) = end
            case _: Inst.Cf => end = i + 1
            case _          => ()
          }
          i -= 1
        }
      }

      val blocks = mutable.LongMap.empty[Block]
      var todo = List.empty[Block]

      def edge(from: Block, to: Block, next: Next) = {
        val e = Edge(from, to, next)
        from.outEdges += e
        to.inEdges += e
      }

      def block(local: Local)(implicit pos: SourcePosition): Block = {
        val known = blocks.getOrNull(local.id)
        if (known != null) known
        else {
          val k = starts.getOrElse(
            local.id,
            throw new NoSuchElementException("key not found: " + local)
          )
          // No `val Inst.Label(n, params) = ...` pattern: it builds a tuple of
          // the bound variables, boxing the Local `n`.
          val label = insts(k).asInstanceOf[Inst.Label]

          // all instructions up until and including
          // first control-flow instruction after the label
          val body = new InstSlice(insts, k + 1, math.max(ends(k) - k - 1, 0))

          val block = Block(label.id, label.params, body, isEntry = k == 0)
          blocks(local.id) = block
          todo ::= block
          block
        }
      }

      def visit(node: Block): Unit = {
        val insts = node.insts
        val last = insts.length - 1
        if (last < 0) throw new MatchError(insts)
        var idx = 0
        while (idx < last) {
          insts(idx) match {
            case inst @ Inst.Let(_, op, unwind) if unwind ne Next.None =>
              edge(node, block(unwind.id)(inst.pos), unwind)
            case _ =>
              ()
          }
          idx += 1
        }
        val cf = insts(last)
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

      // A block is queued once, when it is created
      while (todo.nonEmpty) {
        val block = todo.head
        todo = todo.tail
        visit(block)
      }

      val all = Vector.newBuilder[Block]
      insts.foreach {
        case Inst.Label(id, _) =>
          val block = blocks.getOrNull(id.id)
          if (block != null) all += block
        case _ => ()
      }

      new Graph(entry, all.result(), blocks)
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
