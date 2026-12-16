package scala.scalanative
package regex

import java.util.{Arrays, HashMap}

import Inst.{Op => IOP}

// Partition of all runes into classes whose members no instruction of a
// program tells apart, the alphabet of its DFA.
private[regex] final class RuneClasses(prog: Prog) {
  import RuneClasses._

  // Class of each ASCII rune.
  private[regex] val ascii = new Array[Int](128)
  // Sorted starts of the intervals of non-ASCII runes and their classes.
  private var starts: Array[Int] = _
  private var classes: Array[Int] = _
  // A rune of each class.
  private[regex] var reps: Array[Int] = _
  // Number of classes, 0 if the partition takes too much work to find or
  // has too many classes for a DFA.
  private[regex] var count: Int = _

  build()

  @inline def classOf(r: Int): Int =
    if (r < 128) ascii(r) else nonAsciiClassOf(r)

  private def nonAsciiClassOf(r: Int): Int = {
    var lo = 0
    var hi = starts.length - 1
    // starts(0) == 128, the last start <= r.
    while (lo < hi) {
      val m = (lo + hi + 1) >>> 1
      if (starts(m) <= r) lo = m else hi = m - 1
    }
    classes(lo)
  }

  private def build(): Unit = {
    val insts = prog.insts()
    val ranges = new java.util.ArrayList[Array[Int]]()
    var i = 0
    while (i < insts.length) {
      val r = rangesOf(insts(i))
      if (r != null) ranges.add(r)
      i += 1
    }
    if (prog.hasEmptyWidth()) {
      i = 0
      while (i < DFA.KindRanges.length) {
        ranges.add(DFA.KindRanges(i))
        i += 1
      }
    }

    // Cut points: the first rune of every interval.
    var ncuts = 2
    i = 0
    while (i < ranges.size()) { ncuts += ranges.get(i).length; i += 1 }
    var cuts = new Array[Int](ncuts)
    cuts(0) = 0
    cuts(1) = 128
    var n = 2
    i = 0
    while (i < ranges.size()) {
      val r = ranges.get(i)
      var j = 0
      while (j < r.length) {
        cuts(n) = r(j)
        n += 1
        if (r(j + 1) < Unicode.MAX_RUNE) {
          cuts(n) = r(j + 1) + 1
          n += 1
        }
        j += 2
      }
      i += 1
    }
    Arrays.sort(cuts, 0, n)
    var m = 1
    i = 1
    while (i < n) {
      if (cuts(i) != cuts(m - 1)) { cuts(m) = cuts(i); m += 1 }
      i += 1
    }
    cuts = Arrays.copyOf(cuts, m)

    // Refine the partition by each range set: the intervals of a class in
    // the set split from those which are not. That takes work for the
    // intervals in the set only, up to a bound past which there is no
    // alphabet, as there is none with too many classes.
    val cls = new Array[Int](m)
    // Number of intervals of each class.
    val size = new Array[Int](m)
    size(0) = m
    // Number of intervals of each class in the set, and the class they move
    // to.
    val inSet = new Array[Int](m)
    val moveTo = new Array[Int](m)
    val member = new Array[Boolean](m)
    val touched = new Array[Int](m)
    var ncls = 1
    var work = 0L
    i = 0
    while (i < ranges.size()) {
      val r = ranges.get(i)
      var nt = 0
      var j = 0
      while (j < r.length) {
        var k = Arrays.binarySearch(cuts, r(j))
        while (k < m && cuts(k) <= r(j + 1)) {
          if (!member(k)) { member(k) = true; touched(nt) = k; nt += 1 }
          k += 1
        }
        j += 2
      }
      work += nt
      if (work > MaxWork) return
      var t = 0
      while (t < nt) { inSet(cls(touched(t))) += 1; t += 1 }
      t = 0
      while (t < nt) {
        val k = touched(t)
        val c = cls(k)
        if (inSet(c) > 0) {
          // The first interval of the class in the set.
          if (inSet(c) == size(c)) moveTo(c) = c
          else {
            moveTo(c) = ncls
            size(ncls) = inSet(c)
            size(c) -= inSet(c)
            ncls += 1
          }
          inSet(c) = 0
        }
        cls(k) = moveTo(c)
        member(k) = false
        t += 1
      }
      if (ncls > DFA.MaxClasses) return
      i += 1
    }
    count = ncls

    reps = new Array[Int](ncls)
    Arrays.fill(reps, -1)
    var k = 0
    while (k < m) {
      if (reps(cls(k)) < 0) reps(cls(k)) = cuts(k)
      k += 1
    }

    // ASCII lookup table, then the non-ASCII intervals with adjacent ones of
    // the same class merged.
    k = 0
    while (k < m && cuts(k) < 128) {
      val end = if (k + 1 < m) cuts(k + 1) min 128 else 128
      var r = cuts(k)
      while (r < end) { ascii(r) = cls(k); r += 1 }
      k += 1
    }
    val s = new Array[Int](m - k)
    val c = new Array[Int](m - k)
    var ns = 0
    while (k < m) {
      if (ns == 0 || c(ns - 1) != cls(k)) {
        s(ns) = cuts(k)
        c(ns) = cls(k)
        ns += 1
      }
      k += 1
    }
    starts = Arrays.copyOf(s, ns)
    classes = Arrays.copyOf(c, ns)
  }
}

private[regex] object RuneClasses {
  private final val MAX = Unicode.MAX_RUNE // for brevity below

  // Bound of the number of intervals in all range sets, as the partition is
  // refined by each of them.
  private final val MaxWork = 1 << 22

  // The runes matched by a rune instruction as [lo, hi] pairs, null for
  // other instructions and for those matching any rune.
  private def rangesOf(i: Inst): Array[Int] =
    (i.op: @scala.annotation.switch) match {
      case IOP.RUNE1 => Array(i.rune0, i.rune0)
      case IOP.RUNE  =>
        if (i.runes.length == 1)
          new CharClass()
            .appendLiteral(i.runes(0), i.arg)
            .cleanClass()
            .toArray()
        else i.runes
      case IOP.RUNE_ANY_NOT_NL => Array(0, '\n' - 1, '\n' + 1, MAX)
      case IOP.RUNE_ANY_NOT_LT =>
        Array(
          0,
          '\n' - 1,
          '\n' + 1,
          '\r' - 1,
          '\r' + 1,
          0x84,
          0x86,
          0x2027,
          0x202a,
          MAX
        )
      case _ => null
    }
}

// A lazily built DFA finding where the leftmost-first match ends.
//
// A state is the ordered list of the threads of the NFA, cut after the first
// match, whether a match was found already and the kind of the rune before
// it. A thread is the rune or match instruction it waits at, or, if the
// program has empty-width assertions, the instruction it continues at: which
// instructions it reaches from there depends on the next rune, so the
// transition on it follows them, in the order the NFA does. A match is then
// found by a transition, which tells whether a match ends where it starts.
//
// Not thread-safe: each Machine has its own.
private[regex] final class DFA(re2: RE2, kind: Int) {
  import DFA._

  private val prog = re2.prog
  private val insts = prog.insts()
  private val alphabet = re2.runeClasses
  private val ascii = alphabet.ascii
  private val nc = alphabet.count
  // A row of the transition table: one column per class, then the flags.
  private val stride = nc + 1
  private val unanchored = kind == RE2.UNANCHORED
  private val anchorBoth = kind == RE2.ANCHOR_BOTH
  private val beginText = (re2.cond & Utils.EMPTY_BEGIN_TEXT) != 0
  private val hasEmptyWidth = prog.hasEmptyWidth()
  // Where a match can start, used when no thread runs.
  private val first = if (unanchored) re2.firstSet else null
  private val hasPrefix = unanchored && !re2.prefix.isEmpty()
  // At least MinStates, as the alphabet is bounded.
  private val maxStates = CacheCells / stride

  // Whether $ or \Z can hold before a line terminator, if it is the last one
  // of the input: that depends on the runes after it, so the transitions
  // from the last few positions of the input are not cached.
  private val finalTerminators =
    (prog.emptyWidthOps() &
      (Utils.EMPTY_END_TEXT_JAVA | Utils.EMPTY_END_TEXT_UNIX)) != 0

  // Rows of the transition table, -1 for a transition not computed yet.
  private var trans = new Array[Int](stride * 16)
  // The states, by row / stride.
  private var states = new Array[Key](16)
  private var numStates = 0
  private val index = new HashMap[Key, Integer]()
  // Row of the initial state by the kind of the rune before it, -1 if none.
  private val initialRows = Array.fill(Kinds)(-1)

  // Scratch space for computing states.
  private val cur = new Work(insts.length)
  private val next = new Work(insts.length)
  private val stack = new Array[Int](2 * insts.length + 2)
  private val probe = new Key(null, 0, false, 0)

  // Where the search restarted from an initial state for the last time
  // before the match ended: the match starts there or later.
  private[regex] var restart = 0

  // Returns the row of the initial state for a search from |pos|, -1 if the
  // rune before it is unknown.
  private def initialRow(in: MachineInput, pos: Int): Int = {
    val k =
      if (!hasEmptyWidth) 0
      else if (pos == 0) Bot
      else {
        val r = in.runeBefore(pos)
        if (r == MachineInput.Unknown) return -1
        kindOf(r)
      }
    var row = initialRows(k)
    if (row < 0) {
      // No other state is in use when a search starts from an initial one:
      // a full cache can be emptied.
      if (numStates >= maxStates) clear()
      next.clear()
      if (!unanchored) {
        if (hasEmptyWidth) next.addLeaf(prog.start)
        else closure(next, prog.start, 0)
      }
      row = intern(next, false, k)
      initialRows(k) = row
    }
    row
  }

  // Returns where the leftmost-first match from |pos| ends, -1 if there is
  // none and GiveUp if the DFA cannot run. With |earliest|, returns where the
  // first match found ends instead, among those ending by |limit|.
  def search(
      in: MachineInput,
      pos: Int,
      earliest: Boolean = false,
      limit: Int = Int.MaxValue
  ): Int = {
    val str = MachineInput.asString(in)
    val endPos = in.endPos()
    // Transitions are taken from positions before |stop|, and cached ones
    // before |cachedStop|.
    val stop = if (limit < endPos) limit + 1 else endPos
    val cachedStop =
      if (finalTerminators) (endPos - FinalTerminatorsSpan).min(stop)
      else stop
    val text = if (str != null) str.text else null
    val base = if (str != null) str.base else 0
    var checked = checkAhead(in, pos, endPos)
    if (checked < 0) return GiveUp
    var s = initialRow(in, pos)
    if (s < 0) return GiveUp
    var p = pos
    var lastEnd = -1
    var z = pos
    var resetsLeft = MaxResets
    var progressMark = pos
    val usePrefix = hasPrefix && in.canCheckPrefix()
    // Whether to look for where a match can start when no thread runs, until
    // that stops skipping enough input.
    var skip = usePrefix || first != null
    var shortSkips = 0
    while (true) {
      val f = trans(s + nc)
      if ((f & (Dead | Start)) != 0) {
        if ((f & Dead) != 0) {
          restart = z
          return lastEnd
        }
        // No thread is running and no match was found.
        if (beginText && p != 0) return -1
        if (skip) {
          // Jump to where a match can start.
          val from = p
          if (usePrefix) {
            val adv = in.index(re2, p)
            if (adv < 0) return -1
            p += adv
          } else if (p < endPos &&
              !first.contains(MachineInput.stepAt(in, str, p) >> 3)) {
            p = in.skipToFirst(p, first)
            if (p < 0) return -1
          }
          if (p - from >= MinSkip) shortSkips = 0
          else {
            shortSkips += 1
            if (shortSkips == MaxShortSkips) skip = false
          }
          if (p > checked - MachineInput.ContextSpan) {
            checked = checkAhead(in, p, endPos)
            if (checked < 0) return GiveUp
          }
          if (p != from && hasEmptyWidth) {
            s = initialRow(in, p)
            if (s < 0) return GiveUp
          }
        }
        z = p
      }
      if (text != null) {
        // Runs of ASCII characters between states without flags, the
        // common case, read straight from the string.
        var t = 0
        while (p < cachedStop && {
              val ch = text.charAt(base + p)
              ch < 128 && {
                t = trans(s + ascii(ch))
                t >= 0 && t < Special && (!skip || (t & StartTag) == 0)
              }
            }) {
          if ((t & MatchTag) != 0) {
            if (earliest) return p
            lastEnd = p
          }
          s = t & RowMask
          p += 1
          if ((t & StartTag) != 0) z = p
        }
      }
      if (p >= stop) {
        restart = z
        return if (p >= endPos && (trans(s + nc) & EofMatch) != 0) p
        else lastEnd
      }
      if (p > checked - MachineInput.ContextSpan) {
        checked = checkAhead(in, p, endPos)
        if (checked < 0) return GiveUp
      }
      val r = MachineInput.stepAt(in, str, p)
      val rune = r >> 3
      val c = alphabet.classOf(rune)
      val extra =
        if (p < cachedStop) 0
        else
          in.finalLineTerminatorContext(
            p,
            KindRunes(states(s / stride).kind),
            rune,
            r & 7
          )
      var t = if (extra != 0) -1 else trans(s + c)
      if (t < 0) {
        if (numStates >= maxStates) {
          // Start over with an empty cache, unless that happens too often
          // for the progress made.
          if (resetsLeft == 0 || p - progressMark < 10 * numStates)
            return GiveUp
          resetsLeft -= 1
          progressMark = p
          s = reset(s)
        }
        t = compute(s, c, extra)
        if (extra == 0) trans(s + c) = t
      }
      if ((t & MatchTag) != 0) {
        if (earliest) return p
        lastEnd = p
      }
      s = t & RowMask
      p += r & 7
    }
    -1 // unreachable
  }

  // Empties the cache, keeping the state at row |s|, returns its new row.
  private def reset(s: Int): Int = {
    val key = states(s / stride)
    clear()
    add(key)
  }

  private def clear(): Unit = {
    index.clear()
    numStates = 0
    Arrays.fill(initialRows, -1)
  }

  // Returns up to where |in| is known to be well-formed, for reading at |p|:
  // a bounded share of the input ahead, -1 if it is not.
  private def checkAhead(in: MachineInput, p: Int, endPos: Int): Int = {
    val to = if (endPos - p > CheckSpan) p + CheckSpan else endPos
    if (in.wellFormedTo(to)) to else -1
  }

  // Computes the transition from the state at row |s| on a rune of class
  // |c|, where the empty-width assertions |extra| hold too: the row of the
  // state reached, tagged.
  private def compute(s: Int, c: Int, extra: Int): Int = {
    val state = states(s / stride)
    val rune = alphabet.reps(c)
    val ctx =
      if (hasEmptyWidth)
        Utils.emptyOpContext(KindRunes(state.kind), rune) | extra
      else 0
    resolve(state, ctx)
    next.clear()
    var matchHere = false
    var i = 0
    while (!matchHere && i < cur.nleaves) {
      val inst = insts(cur.leaves(i))
      if (inst.op == IOP.MATCH) {
        // A match cuts off the threads of lower priority.
        matchHere = !anchorBoth
      } else if (inst.matches(rune)) {
        if (!hasEmptyWidth) closure(next, inst.out, 0)
        else if (inst.out != 0 && next.visit(inst.out)) next.addLeaf(inst.out)
      }
      i += 1
    }
    val row = intern(
      next,
      state.matched || matchHere,
      if (hasEmptyWidth) kindOf(rune) else 0
    )
    val f = trans(row + nc)
    val tag =
      if ((f & Dead) != 0) Special
      else if ((f & Start) != 0) { if (beginText) Special else StartTag }
      else 0
    row | tag | (if (matchHere) MatchTag else 0)
  }

  // Puts into |cur| the rune and match instructions the threads of |state|
  // are at, where the empty-width assertions |ctx| hold: those of its list,
  // then those of a thread starting there.
  private def resolve(state: Key, ctx: Int): Unit = {
    cur.clear()
    val list = state.list
    var i = 0
    while (i < state.len) {
      closure(cur, list(i), ctx)
      i += 1
    }
    if (unanchored && !state.matched) closure(cur, prog.start, ctx)
  }

  // Adds to the leaves of |w| the instructions reachable from |pc0| by empty
  // transitions, in priority order, following the empty-width assertions
  // which |ctx| holds.
  private def closure(w: Work, pc0: Int, ctx: Int): Unit = {
    var sp = 0
    stack(sp) = pc0
    sp += 1
    while (sp > 0) {
      sp -= 1
      val pc = stack(sp)
      if (pc != 0 && w.visit(pc)) {
        val i = insts(pc)
        (i.op: @scala.annotation.switch) match {
          case IOP.ALT | IOP.ALT_MATCH =>
            stack(sp) = i.arg
            stack(sp + 1) = i.out
            sp += 2
          case IOP.NOP | IOP.CAPTURE =>
            stack(sp) = i.out
            sp += 1
          case IOP.FAIL        => ()
          case IOP.EMPTY_WIDTH =>
            if ((i.arg & ~ctx) == 0) {
              stack(sp) = i.out
              sp += 1
            }
          case _ =>
            w.addLeaf(pc)
        }
      }
    }
  }

  // Returns the row of the state with the leaves of |w|, adding it if it is
  // new.
  private def intern(w: Work, matched: Boolean, k: Int): Int = {
    probe.set(w.leaves, w.nleaves, matched, k)
    val known = index.get(probe)
    if (known != null) known.intValue()
    else add(new Key(Arrays.copyOf(w.leaves, w.nleaves), w.nleaves, matched, k))
  }

  // Adds the state |key|, returns its row.
  private def add(key: Key): Int = {
    val id = numStates
    numStates += 1
    if (id == states.length) states = Arrays.copyOf(states, id * 2)
    states(id) = key
    val row = id * stride
    if (row + stride > trans.length)
      trans = Arrays.copyOf(
        trans,
        (trans.length * 2).min(maxStates * stride).max(row + stride)
      )
    Arrays.fill(trans, row, row + nc, -1)
    trans(row + nc) = flags(key)
    index.put(key, Integer.valueOf(row))
    row
  }

  private def flags(state: Key): Int = {
    var f = 0
    if (state.len == 0) {
      if (state.matched || !unanchored) f |= Dead
      else f |= Start
    }
    resolve(
      state,
      if (hasEmptyWidth) Utils.emptyOpContext(KindRunes(state.kind), -1)
      else 0
    )
    var i = 0
    while (i < cur.nleaves) {
      if (insts(cur.leaves(i)).op == IOP.MATCH) f |= EofMatch
      i += 1
    }
    f
  }
}

private[regex] object DFA {
  final val GiveUp = -2

  // Flags of a state.
  private final val Dead = 1 // no match can be found any more
  private final val Start = 2 // no thread is running, no match was found
  private final val EofMatch = 4 // a match ends here at the end of the input

  // Tags of the transitions: those to states with Start, those where a match
  // ends, and those the fast loop of search() leaves to the general one.
  private final val StartTag = 1 << 28
  private final val MatchTag = 1 << 29
  private final val Special = 1 << 30
  private final val RowMask = StartTag - 1

  // Jumps to where a match can start stop being tried after this many in a
  // row skip less than this much input.
  private final val MinSkip = 4
  private final val MaxShortSkips = 8

  // The units of the input after which a line terminator can be the last one,
  // at most: \r\n, or a 3-byte UTF-8 one.
  private final val FinalTerminatorsSpan = 4

  // The units of the input checked to be well-formed at once.
  private final val CheckSpan = 4096

  // Kinds of the rune before a state, those empty-width assertions tell
  // apart: the beginning of the input, then the runes of each of
  // KindRanges, then any other rune. A rune of each kind.
  private final val Bot = 0
  private final val Kinds = 6
  private val KindRunes = Array[Int](-1, 'a', '\n', '\r', 0x85, ' ')
  private[regex] val KindRanges = Array(
    Array[Int]('0', '9', 'A', 'Z', '_', '_', 'a', 'z'),
    Array[Int]('\n', '\n'),
    Array[Int]('\r', '\r'),
    Array[Int](0x85, 0x85, 0x2028, 0x2029)
  )

  private def kindOf(r: Int): Int =
    if (r < 0) Bot
    else if (Utils.isWordRune(r)) 1
    else if (r == '\n') 2
    else if (r == '\r') 3
    else if (Utils.isLineTerminator(r)) 4
    else 5

  // Bound of the size of the transition table, in entries.
  private final val CacheCells = 1 << 18
  private final val MinStates = 64
  private final val MaxResets = 4
  // Bound of the size of an alphabet, for MinStates rows to fit the table.
  private[regex] final val MaxClasses = CacheCells / MinStates - 1

  // Whether a DFA can run |re2|.
  def canRun(re2: RE2): Boolean = !re2.longest

  // A set of instructions and its leaves, in order.
  private final class Work(n: Int) {
    private val sparse = new Array[Int](n)
    private val dense = new Array[Int](n)
    private var size = 0
    val leaves = new Array[Int](n)
    var nleaves = 0

    def clear(): Unit = {
      size = 0
      nleaves = 0
    }

    // Adds |pc|, returns whether it is new.
    def visit(pc: Int): Boolean = {
      val j = sparse(pc)
      if (j < size && dense(j) == pc) false
      else {
        sparse(pc) = size
        dense(size) = pc
        size += 1
        true
      }
    }

    def addLeaf(pc: Int): Unit = {
      leaves(nleaves) = pc
      nleaves += 1
    }
  }

  // A state: the first |len| threads of |list|, whether a match was found
  // and the kind of the rune before it. Mutable only for the probe of the
  // index.
  private final class Key(
      var list: Array[Int],
      var len: Int,
      var matched: Boolean,
      var kind: Int
  ) {
    def set(list: Array[Int], len: Int, matched: Boolean, kind: Int): Unit = {
      this.list = list
      this.len = len
      this.matched = matched
      this.kind = kind
    }

    override def hashCode(): Int = {
      var h = kind * 2 + (if (matched) 1 else 0)
      var i = 0
      while (i < len) {
        h = h * 31 + list(i)
        i += 1
      }
      h
    }

    override def equals(o: Any): Boolean = o match {
      case k: Key =>
        k.len == len && k.matched == matched && k.kind == kind && {
          var i = 0
          while (i < len && k.list(i) == list(i)) i += 1
          i == len
        }
      case _ => false
    }
  }
}
