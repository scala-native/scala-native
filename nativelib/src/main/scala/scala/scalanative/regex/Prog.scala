// Copyright 2010 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style
// license that can be found in the LICENSE file.

// Original Go source here:
// http://code.google.com/p/go/source/browse/src/pkg/regexp/syntax/prog.go

package scala.scalanative
package regex

import java.util.ArrayList
import java.{lang => jl}

import Inst.{Op => IOP}

// A Prog is a compiled regular expression program.
class Prog {

  private val inst = new ArrayList[Inst]()
  var start = 0 // index of start instruction
  var numCap = 2 // number of CAPTURE insts in re
  // 2 => implicit ( and ) for whole match $0

  // Returns the instruction at the specified pc.
  // Precondition: pc > 0 && pc < numInst().
  def getInst(pc: Int): Inst = inst.get(pc)

  // The instructions as an array and facts derived from them, set by freeze().
  private var instArray: Array[Inst] = _
  private var emptyWidth: Boolean = _
  private var emptyOps: Int = _

  // Completes the program. Called by the Compiler once all instructions are
  // in place, before the program is run or shared between threads.
  private[regex] def freeze(): Unit = {
    val arr = inst.toArray(new Array[Inst](inst.size()))
    var i = 0
    while (i < arr.length) {
      if (arr(i).op == IOP.EMPTY_WIDTH) {
        emptyWidth = true
        emptyOps |= arr(i).arg
      }
      arr(i).prepare()
      i += 1
    }
    instArray = arr
  }

  private[regex] def insts(): Array[Inst] = instArray

  // Whether the program has empty-width instructions, i.e. whether matching
  // has to track the EMPTY_* flags of each position.
  private[regex] def hasEmptyWidth(): Boolean = emptyWidth

  // The EMPTY_* flags the empty-width instructions test.
  private[regex] def emptyWidthOps(): Int = emptyOps

  // Returns the set of runes a non-empty match can start with, or null when
  // an empty match is possible or any rune can start a match.
  private[regex] def firstSet(): Prog.FirstSet = {
    val insts = instArray
    var lo = 0L
    var hi = 0L
    var nonAscii = false
    val seen = new Array[Boolean](insts.length)
    val stack = new Array[Int](insts.length + 1)
    var sp = 0
    def push(pc: Int): Unit =
      if (pc != 0 && !seen(pc)) {
        seen(pc) = true
        stack(sp) = pc
        sp += 1
      }
    push(start)
    while (sp > 0) {
      sp -= 1
      val i = insts(stack(sp))
      i.op match {
        case IOP.ALT | IOP.ALT_MATCH =>
          push(i.out)
          push(i.arg)
        case IOP.NOP | IOP.CAPTURE | IOP.EMPTY_WIDTH =>
          push(i.out)
        case IOP.FAIL             => ()
        case IOP.RUNE | IOP.RUNE1 =>
          lo |= i.asciiLo
          hi |= i.asciiHi
          nonAscii |= i.matchesNonAscii
        case _ => // MATCH (empty match possible) or an any-rune instruction
          return null
      }
    }
    new Prog.FirstSet(lo, hi, nonAscii)
  }

  // Returns the number of instructions in this program.
  def numInst(): Int = inst.size()

  // Adds a new instruction to this program, with operator |op| and |pc| equal
  // to |numInst()|.
  def addInst(op: IOP): Unit = inst.add(new Inst(op))

  // skipNop() follows any no-op or capturing instructions and returns the
  // resulting instruction.
  def skipNop(_pc: Int): Inst = {
    var pc = _pc
    var i = inst.get(pc)
    while (i.op == IOP.NOP || i.op == IOP.CAPTURE) {
      i = inst.get(pc)
      pc = i.out
    }
    i
  }

  // prefix() returns a pair of a literal string that all matches for the
  // regexp must start with, and a boolean which is true if the prefix is the
  // entire match.  The string is returned by appending to |prefix|.
  def prefix(prefix: java.lang.StringBuilder): Boolean = {
    var i = skipNop(start)

    // Avoid allocation of buffer if prefix is empty.
    if (i.runeOp() != IOP.RUNE || i.runes.length != 1) {
      return i.op == IOP.MATCH // (append "" to prefix)
    }

    // Have prefix gather characters.
    while (i.runeOp() == IOP.RUNE &&
        i.runes.length == 1 &&
        (i.arg & RE2.FOLD_CASE) == 0) {
      prefix.appendCodePoint(i.runes(0)) // an int, not a byte.
      i = skipNop(i.out)
    }

    i.op == IOP.MATCH
  }

  // startCond() returns the leading empty-width conditions that must be true
  // in any match.  It returns -1 (all bits set) if no matches are possible.
  def startCond(): Int = {
    var flag = 0 // bitmask of EMPTY_* flags
    var pc = start
    var break = false
    while (!break) {
      val i = inst.get(pc)
      (i.op: @scala.annotation.switch) match {
        case IOP.EMPTY_WIDTH =>
          flag |= i.arg
        case IOP.FAIL =>
          return -1
        case IOP.CAPTURE | IOP.NOP =>
          () // skip
        case _ =>
          break = true
      }
      if (!break) {
        pc = i.out
      }
    }
    flag
  }

  // --- Patch list ---

  // A patchlist is a list of instruction pointers that need to be filled in
  // (patched).  Because the pointers haven't been filled in yet, we can reuse
  // their storage to hold the list.  It's kind of sleazy, but works well in
  // practice.  See http://swtch.com/~rsc/regexp/regexp1.html for inspiration.

  // These aren't really pointers: they're integers, so we can reinterpret them
  // this way without using package unsafe.  A value l denotes p.inst[l>>1].out
  // (l&1==0) or .arg (l&1==1).  l == 0 denotes the empty list, okay because we
  // start every program with a fail instruction, so we'll never want to point
  // at its output link.

  def next(l: Int): Int = {
    val i = inst.get(l >> 1)
    if ((l & 1) == 0) {
      i.out
    } else {
      i.arg
    }
  }

  def patch(_l: Int, value: Int): Unit = {
    var l = _l
    while (l != 0) {
      var i = inst.get(l >> 1)
      if ((l & 1) == 0) {
        l = i.out
        i.out = value
      } else {
        l = i.arg
        i.arg = value
      }
    }
  }

  def append(l1: Int, l2: Int): Int = {
    if (l1 == 0) {
      return l2
    }
    if (l2 == 0) {
      return l1
    }
    var last = l1
    var break = false
    while (!break) {
      val next = this.next(last)
      if (next == 0) {
        break = true
      } else {
        last = next
      }
    }
    val i = inst.get(last >> 1)
    if ((last & 1) == 0) {
      i.out = l2
    } else {
      i.arg = l2
    }
    l1
  }

  // ---

  override def toString = {
    val out = new jl.StringBuilder()
    var pc = 0
    while (pc < inst.size()) {
      val len = out.length()
      out.append(pc)
      if (pc == start) {
        out.append('*')
      }
      out
        .append("        ".substring(out.length() - len))
        .append(inst.get(pc))
        .append('\n')
      pc += 1
    }
    out.toString()
  }
}

private[regex] object Prog {

  // A set of runes: the ASCII ones as a bit set, |nonAscii| for all others.
  final class FirstSet(lo: Long, hi: Long, nonAscii: Boolean) {
    // |r| must not be negative.
    def contains(r: Int): Boolean =
      if (r <= Unicode.MAX_ASCII) (((if (r < 64) lo else hi) >>> r) & 1L) != 0
      else nonAscii
  }
}
