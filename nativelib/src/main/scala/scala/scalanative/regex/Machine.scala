// Copyright 2010 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style
// license that can be found in the LICENSE file.

// Original Go source here:
// http://code.google.com/p/go/source/browse/src/pkg/regexp/exec.go

package scala.scalanative
package regex

import java.util.Arrays

import Inst.{Op => IOP}

// A Machine matches an input string of Unicode characters against an
// RE2 instance using a simple NFA.
//
// Called by RE2.doExecute.
class Machine(re2: RE2) {
  import Machine._

  // Compiled program.
  private val prog = re2.prog
  private val insts = prog.insts()

  // Whether matching has to track the EMPTY_* flags of each position.
  private val needFlags = prog.hasEmptyWidth()

  // Two queues for runq, nextq.
  private val q0 = new Queue(insts.length)
  private val q1 = new Queue(insts.length)

  // Pool of available threads, really a stack.
  private var pool = new Array[Thread](16)
  private var poolSize = 0

  // Whether a match was found.
  private var matched: Boolean = _

  // Capture information for the match. Sized for all groups of the program,
  // only the first |ncap| slots are used by an execution.
  private var matchcap =
    new Array[Int](if (prog.numCap < 2) 2 else prog.numCap)
  private var ncap = 0

  // DFAs finding the bounds of matches, by anchor, created on first use.
  // Used, as is backtracking, only while they can run the program with the
  // semantics of matching of the RE2, which may change between matches.
  private val dfas = new Array[DFA](3)

  // Finds submatches once the bounds of the match are known, created on
  // first use.
  private var bitState: BitState = _

  private def dfa(anchor: Int): DFA = {
    var d = dfas(anchor)
    if (d == null) {
      d = new DFA(re2, anchor)
      dfas(anchor) = d
    }
    d
  }

  // init() reinitializes an existing Machine for re-use on a new input.
  def init(ncap: Int): Unit = {
    this.ncap = ncap
    if (ncap > matchcap.length) {
      var i = 0
      while (i < poolSize) {
        pool(i).cap = new Array[Int](ncap)
        i += 1
      }
      this.matchcap = new Array[Int](ncap)
    }
  }

  def submatches(): Array[Int] = {
    val cap = new Array[Int](ncap)
    submatches(cap)
    cap
  }

  // Copies the submatches of the last match into |dst|.
  private[regex] def submatches(dst: Array[Int]): Unit =
    if (ncap == 2) {
      dst(0) = matchcap(0)
      dst(1) = matchcap(1)
    } else System.arraycopy(matchcap, 0, dst, 0, ncap)

  // alloc() allocates a new thread with the given instruction.
  // It uses the free pool if possible.
  private def alloc(inst: Inst): Thread = {
    val t =
      if (poolSize > 0) {
        poolSize -= 1
        pool(poolSize)
      } else new Thread(matchcap.length)
    t.inst = inst
    t
  }

  // free() returns a thread to the pool.
  private def free(t: Thread): Unit = {
    if (poolSize == pool.length) pool = Arrays.copyOf(pool, poolSize * 2)
    pool(poolSize) = t
    poolSize += 1
  }

  // Frees all threads on the thread queue, returning them to the free pool.
  private def clear(q: Queue): Unit = {
    val threads = q.denseThreads
    val size = q.size
    var i = 0
    while (i < size) {
      val t = threads(i)
      if (t != null) free(t)
      i += 1
    }
    q.size = 0
  }

  // match() runs the machine over the input |in| starting at |pos| with the
  // RE2 Anchor |anchor|.
  // It reports whether a match was found.
  // If so, matchcap holds the submatch information.
  def match_(in: MachineInput, pos: Int, anchor: Int): Boolean =
    match_(in, pos, anchor, Int.MaxValue)

  // Like match_() above, but stops at |matchEnd|, the known end of the match.
  private[regex] def match_(
      in: MachineInput,
      pos: Int,
      anchor: Int,
      matchEnd: Int
  ): Boolean = {
    if (re2.cond == Utils.EMPTY_ALL) { // impossible
      return false
    }

    if ((anchor == RE2.ANCHOR_START || anchor == RE2.ANCHOR_BOTH) &&
        pos != 0) {
      return false
    }

    matched = false
    if (ncap <= 2) matchBounds(in, pos, anchor, matchEnd)
    else matchSubmatches(in, pos, anchor, matchEnd)
    matched
  }

  // Whether the DFAs and backtracking can run the program on |in| with the
  // semantics of matching of the RE2.
  private def fastPaths(in: MachineInput): Boolean =
    DFA.canRun(re2) && in.isWellFormed

  // Whether to use the DFAs for a search from |pos|: once the NFA scanned
  // enough input with the program, as their states are built while matching,
  // or for a search through enough input.
  private def useDfa(in: MachineInput, pos: Int): Boolean =
    fastPaths(in) && {
      val left = re2.dfaWarmUp
      left <= 0 ||
        (left < RE2.NoDfa && in.endPos() - pos >= left && re2.endWarmUp())
    }

  // Finds the bounds of the match, into matchcap(0) and matchcap(1).
  private def matchBounds(
      in: MachineInput,
      pos: Int,
      anchor: Int,
      matchEnd: Int
  ): Unit =
    if (!useDfa(in, pos) || !matchBoundsOnDfa(in, pos, anchor)) {
      run(in, pos, anchor, matchEnd, bounds = true)
      q0.size = 0
      q1.size = 0
      val left = re2.dfaWarmUp
      if (left > 0 && left < RE2.NoDfa && DFA.canRun(re2)) {
        val rest =
          left - ((if (matched) matchcap(1) else in.endPos()) - pos + 1)
        if (rest > 0) re2.dfaWarmUp = rest
        else re2.endWarmUp()
      }
    }

  // Like matchBounds(), on the DFAs. Returns false if they cannot run.
  private def matchBoundsOnDfa(
      in: MachineInput,
      pos: Int,
      anchor: Int
  ): Boolean = {
    val d = dfa(anchor)
    // Without submatches, any match will do.
    val end = d.search(in, pos, earliest = ncap == 0)
    if (end == DFA.GiveUp) return false
    if (end >= 0) {
      matchcap(0) =
        if (ncap == 0 || anchor != RE2.UNANCHORED) pos
        else matchStart(in, d.restart, end)
      matchcap(1) = end
      matched = true
    }
    true
  }

  // Returns where the leftmost-first match ending at |end| starts: the first
  // position from |from| a match starts at. A few positions are tried on the
  // DFA anchored at them, past them the NFA finds it. (C++ RE2 runs a DFA of
  // the reversed program backwards from |end| instead.)
  private def matchStart(in: MachineInput, _from: Int, end: Int): Int = {
    val a = dfa(RE2.ANCHOR_START)
    var from = _from
    var tries = MaxStartTries
    while (tries > 0) {
      val found = a.search(in, from, earliest = true, limit = end)
      if (found >= 0) return from
      if (found == DFA.GiveUp || from >= end) tries = 0
      else {
        from += in.step(from) & 7
        tries -= 1
      }
    }
    run(in, from, RE2.UNANCHORED, end, bounds = true)
    q0.size = 0
    q1.size = 0
    matchcap(0)
  }

  // Finds the submatches of the match: by backtracking once its bounds are
  // known, on the NFA otherwise.
  private def matchSubmatches(
      in: MachineInput,
      pos: Int,
      anchor: Int,
      matchEnd: Int
  ): Unit = {
    var start = pos
    var end = matchEnd
    if (end == Int.MaxValue && useDfa(in, pos) &&
        matchBoundsOnDfa(in, pos, anchor)) {
      if (!matched) return
      start = matchcap(0)
      end = matchcap(1)
      matched = false
    }
    if (end != Int.MaxValue && re2.dfaWarmUp != RE2.NfaOnly &&
        fastPaths(in)) {
      if (bitState == null) bitState = new BitState(re2)
      if (bitState.canSearch(end - start)) {
        matched = bitState.search(in, start, end, matchcap, ncap)
        if (matched) return
      }
    }
    Arrays.fill(matchcap, 0, ncap, -1)
    run(in, start, anchor, end, bounds = false)
    clear(q0)
    clear(q1)
  }

  // The main loop of match_().
  // Records only the bounds of the match with |bounds|, see stepBounds().
  private def run(
      in: MachineInput,
      _pos: Int,
      anchor: Int,
      matchEnd: Int,
      bounds: Boolean
  ): Unit = {
    val str = MachineInput.asString(in)
    val unanchored = anchor == RE2.UNANCHORED
    val beginText = (re2.cond & Utils.EMPTY_BEGIN_TEXT) != 0
    val hasPrefix = !re2.prefix.isEmpty() && in.canCheckPrefix()
    val prefixRune = re2.prefixRune
    // Runes a match can start with, null if unknown.
    val first = if (unanchored) re2.firstSet else null
    val endPos = in.endPos()

    var runq = q0
    var nextq = q1
    var pos = _pos
    var r = MachineInput.stepAt(in, str, pos)
    var rune = r >> 3
    var width = r & 7
    var rune1 = -1
    var width1 = 0

    if (r != MachineInput.EOF) {
      r = MachineInput.stepAt(in, str, pos + width)
      rune1 = r >> 3
      width1 = r & 7
    }

    // bitmask of EMPTY_* flags
    var flag =
      if (!needFlags) 0
      else if (pos == 0)
        Utils.emptyOpContext(-1, rune) |
          in.finalLineTerminatorContext(0, -1, rune, width)
      else
        in.context(pos)

    while (true) {
      if (runq.size == 0) {
        if (beginText && pos != 0) {
          // Anchored match, past beginning of text.
          return
        }
        if (matched) {
          // Have match finished exploring alternatives.
          return
        }

        // No thread is running: jump to the next position a match can start
        // at, -1 if there is none.
        var next = pos
        if (hasPrefix && rune1 != prefixRune) {
          // Match requires literal prefix fast search for it.
          val advance = in.index(re2, pos)
          next = if (advance < 0) -1 else pos + advance
        } else if (!unanchored) {
          // Anchored at start: no thread can be added past position 0.
          if (pos != 0) next = -1
        } else if (first != null && rune >= 0 && !first.contains(rune)) {
          next = in.skipToFirst(pos + width, first)
        }
        if (next < 0) return
        if (next != pos) {
          pos = next
          r = MachineInput.stepAt(in, str, pos)
          rune = r >> 3
          width = r & 7
          r = MachineInput.stepAt(in, str, pos + width)
          rune1 = r >> 3
          width1 = r & 7
          if (needFlags) flag = in.context(pos)
        }
      }

      // If we are anchoring at begin then only add threads that begin
      // at |pos| = 0. No thread is added when |rune| cannot start a match.
      if (!matched && (pos == 0 || unanchored) &&
          (first == null || (rune >= 0 && first.contains(rune)))) {
        if (bounds) addBounds(runq, prog.start, pos, pos, flag)
        else {
          matchcap(0) = pos
          add(runq, prog.start, pos, matchcap, flag, null)
        }
      }

      if (needFlags) {
        flag = Utils.emptyOpContext(rune, rune1)
        if (Utils.isLineTerminator(rune1))
          flag |=
            in.finalLineTerminatorContext(pos + width, rune, rune1, width1)
      }

      val atEnd = pos == endPos
      if (bounds)
        stepBounds(runq, nextq, pos, pos + width, rune, flag, anchor, atEnd)
      else
        step(runq, nextq, pos, pos + width, rune, flag, anchor, atEnd)

      if (width == 0) { // EOF
        return
      }

      if (matched && (ncap == 0 || pos >= matchEnd)) {
        // Found a match and not paying attention
        // to where it is, so any match will do.
        // Or this is the known end of the match.
        return
      }

      pos += width
      rune = rune1
      width = width1

      if (rune != -1) {
        r = MachineInput.stepAt(in, str, pos + width)
        rune1 = r >> 3
        width1 = r & 7
      }

      val tmpq = runq
      runq = nextq
      nextq = tmpq
    }
  }

  // step() executes one step of the machine, running each of the threads
  // on |runq| and appending new threads to |nextq|.
  // The step processes the rune |c| (which may be -1 for EOF),
  // which starts at position |pos| and ends at |nextPos|.
  // |nextCond| gives the setting for the EMPTY_* flags after |c|.
  // |anchor| is the anchoring flag and |atEnd| signals if we are at the end of
  // the input string.
  private def step(
      runq: Queue,
      nextq: Queue,
      pos: Int,
      nextPos: Int,
      c: Int,
      nextCond: Int,
      anchor: Int,
      atEnd: Boolean
  ): Unit = {
    val longest = re2.longest
    val threads = runq.denseThreads
    var j = 0
    while (j < runq.size) {
      var t = threads(j)
      if (t != null) {
        if (longest && matched && matchcap(0) < t.cap(0)) {
          free(t)
        } else {
          val i = t.inst
          var add = false
          (i.op: @scala.annotation.switch) match {
            case IOP.MATCH =>
              if (anchor == RE2.ANCHOR_BOTH && !atEnd) {
                // Don't match if we anchor at both start and end and those
                // expectations aren't met.
                ()
              } else {
                if (!longest || !matched || matchcap(1) < pos) {
                  t.cap(1) = pos
                  System.arraycopy(t.cap, 0, matchcap, 0, ncap)
                }
                if (!longest) {
                  // First-match mode: cut off all lower-priority threads.
                  var k = j + 1
                  while (k < runq.size) {
                    val d = threads(k)
                    if (d != null) free(d)
                    k += 1
                  }
                  runq.size = 0
                }
                matched = true
              }
            case IOP.RUNE =>
              add = i.matchRune(c)
            case IOP.RUNE1 =>
              add = c == i.rune0
            case IOP.RUNE_ANY =>
              add = true
            case IOP.RUNE_ANY_NOT_NL =>
              add = c != '\n'
            case IOP.RUNE_ANY_NOT_LT =>
              add = !Utils.isLineTerminator(c)
            case _ =>
              throw new IllegalStateException("bad inst")
          }
          if (add) {
            t = this.add(nextq, i.out, nextPos, t.cap, nextCond, t)
          }
          if (t != null) free(t)
        }
      }
      j += 1
    }
    runq.size = 0
  }

  // stepBounds() is step() for executions which record at most the bounds of
  // the match (ncap <= 2). A thread is then just a queue entry with the
  // position its match started at: there is nothing to allocate, copy or free.
  private def stepBounds(
      runq: Queue,
      nextq: Queue,
      pos: Int,
      nextPos: Int,
      c: Int,
      nextCond: Int,
      anchor: Int,
      atEnd: Boolean
  ): Unit = {
    val longest = re2.longest
    val pcs = runq.densePcs
    val starts = runq.denseStarts
    var j = 0
    while (j < runq.size) {
      val start = starts(j)
      if (start >= 0 && !(longest && matched && matchcap(0) < start)) {
        val i = insts(pcs(j))
        var add = false
        (i.op: @scala.annotation.switch) match {
          case IOP.MATCH =>
            if (anchor == RE2.ANCHOR_BOTH && !atEnd) {
              // Don't match if we anchor at both start and end and those
              // expectations aren't met.
              ()
            } else {
              if (!longest || !matched || matchcap(1) < pos) {
                matchcap(0) = start
                matchcap(1) = pos
              }
              // First-match mode: cut off all lower-priority threads.
              if (!longest) runq.size = 0
              matched = true
            }
          case IOP.RUNE =>
            add = i.matchRune(c)
          case IOP.RUNE1 =>
            add = c == i.rune0
          case IOP.RUNE_ANY =>
            add = true
          case IOP.RUNE_ANY_NOT_NL =>
            add = c != '\n'
          case IOP.RUNE_ANY_NOT_LT =>
            add = !Utils.isLineTerminator(c)
          case _ =>
            throw new IllegalStateException("bad inst")
        }
        if (add) addBounds(nextq, i.out, nextPos, start, nextCond)
      }
      j += 1
    }
    runq.size = 0
  }

  // addBounds() is add() for executions which record at most the bounds of
  // the match: |start| is where the match of the added thread began.
  private def addBounds(
      q: Queue,
      _pc: Int,
      pos: Int,
      _start: Int,
      cond: Int
  ): Unit = {
    var pc = _pc
    var start = _start
    while (pc != 0 && !q.contains(pc)) {
      val inst = insts(pc)
      (inst.op: @scala.annotation.switch) match {
        case IOP.FAIL =>
          q.addBounds(pc, -1)
          pc = 0
        case IOP.ALT | IOP.ALT_MATCH =>
          q.addBounds(pc, -1)
          addBounds(q, inst.out, pos, start, cond)
          pc = inst.arg
        case IOP.EMPTY_WIDTH =>
          q.addBounds(pc, -1)
          pc = if ((inst.arg & ~cond) == 0) inst.out else 0
        case IOP.NOP =>
          q.addBounds(pc, -1)
          pc = inst.out
        case IOP.CAPTURE =>
          q.addBounds(pc, -1)
          // Group 0 opens here, the only capture these executions record.
          if (inst.arg == 0) start = pos
          pc = inst.out
        case IOP.MATCH | IOP.RUNE | IOP.RUNE1 | IOP.RUNE_ANY |
            IOP.RUNE_ANY_NOT_NL | IOP.RUNE_ANY_NOT_LT =>
          q.addBounds(pc, start)
          pc = 0
        case _ =>
          throw new IllegalStateException("unhandled")
      }
    }
  }

  // add() adds an entry to |q| for |pc|, unless the |q| already has such an
  // entry.  It also adds an entry for all instructions reachable from |pc| by
  // following empty-width conditions satisfied by |cond|.  |pos| gives the
  // current position in the input.  |cond| is a bitmask of EMPTY_* flags.
  // Only the first arm of an alternation and a recorded capture recurse, the
  // remaining transitions loop.
  private def add(
      q: Queue,
      _pc: Int,
      pos: Int,
      cap: Array[Int],
      cond: Int,
      _t: Thread
  ): Thread = {
    var t = _t
    var pc = _pc
    while (pc != 0 && !q.contains(pc)) {
      val d = q.add(pc)
      val inst = insts(pc)
      (inst.op: @scala.annotation.switch) match {
        case IOP.FAIL =>
          pc = 0
        case IOP.ALT | IOP.ALT_MATCH =>
          t = add(q, inst.out, pos, cap, cond, t)
          pc = inst.arg
        case IOP.EMPTY_WIDTH =>
          pc = if ((inst.arg & ~cond) == 0) inst.out else 0
        case IOP.NOP =>
          pc = inst.out
        case IOP.CAPTURE =>
          if (inst.arg < ncap) {
            val opos = cap(inst.arg)
            cap(inst.arg) = pos
            add(q, inst.out, pos, cap, cond, null)
            cap(inst.arg) = opos
            pc = 0
          } else {
            pc = inst.out
          }
        case IOP.MATCH | IOP.RUNE | IOP.RUNE1 | IOP.RUNE_ANY |
            IOP.RUNE_ANY_NOT_NL | IOP.RUNE_ANY_NOT_LT =>
          if (t == null) {
            t = alloc(inst)
          } else {
            t.inst = inst
          }
          if (t.cap ne cap) System.arraycopy(cap, 0, t.cap, 0, ncap)
          q.denseThreads(d) = t
          t = null
          pc = 0
        case _ =>
          throw new IllegalStateException("unhandled")
      }
    }
    t
  }
}

object Machine {

  // Positions tried on a DFA for the start of a match.
  private final val MaxStartTries = 8

  // A logical thread in the NFA.
  private final class Thread(n: Int) {
    var cap: Array[Int] = new Array[Int](n)
    var inst: Inst = _
  }

  // A queue is a 'sparse array' holding pending threads of execution.  See:
  // research.swtch.com/2008/03/using-uninitialized-memory-for-fun-and.html
  private final class Queue(n: Int) {
    // Slots >= size may contain stale values.
    val densePcs: Array[Int] = new Array[Int](n)
    val denseThreads: Array[Thread] = new Array[Thread](n)
    // Used instead of |denseThreads| by executions recording only the bounds
    // of the match: where the match of the thread started, -1 if the entry
    // has no thread.
    val denseStarts: Array[Int] = new Array[Int](n)
    val sparse: Array[Int] =
      new Array[Int](n) // may contain stale but in-bounds values.
    var size: Int = _ // of prefix of |dense*| that is logically populated

    def contains(pc: Int): Boolean = {
      val j = sparse(pc) // (non-negative)
      j < size && densePcs(j) == pc
    }

    // Adds |pc| and returns its index in the dense arrays.
    def add(pc: Int): Int = {
      val j = size
      size = j + 1
      sparse(pc) = j
      densePcs(j) = pc
      denseThreads(j) = null
      j
    }

    // Adds |pc| for an execution recording only the bounds of the match.
    def addBounds(pc: Int, start: Int): Unit = {
      val j = size
      size = j + 1
      sparse(pc) = j
      densePcs(j) = pc
      denseStarts(j) = start
    }
  }
}
