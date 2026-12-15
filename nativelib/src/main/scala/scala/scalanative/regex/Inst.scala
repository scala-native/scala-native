// Copyright 2010 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style
// license that can be found in the LICENSE file.

// Original Go source here:
// http://code.google.com/p/go/source/browse/src/pkg/regexp/syntax/prog.go

package scala.scalanative
package regex

import java.{lang => jl}

// A single instruction in the regular expression virtual machine.
// @see http://swtch.com/~rsc/regexp/regexp2.html
class Inst(var op: Inst.Op) {
  import Inst._
  import Op._

  var out: Int = _ // all but MATCH, FAIL
  var arg: Int = _ // ALT, ALT_MATCH, CAPTURE, EMPTY_WIDTH
  var runes: Array[Int] = _ // length==1 => exact match
  // otherwise a list of [lo,hi] pairs.  hi is *inclusive*.

  // Data derived by prepare() for the RUNE and RUNE1 instructions: the first
  // rune, the ASCII runes matched (as a bit set) and whether any other rune
  // is matched.
  private[regex] var rune0: Int = _
  private[regex] var asciiLo: Long = _
  private[regex] var asciiHi: Long = _
  private[regex] var matchesNonAscii: Boolean = _

  // Derives the data above. Called by Prog.freeze() once the instruction is
  // complete.
  private[regex] def prepare(): Unit =
    if (op == RUNE || op == RUNE1) {
      asciiLo = 0L
      asciiHi = 0L
      matchesNonAscii = false
      if (runes.length > 0) rune0 = runes(0)
      if (runes.length == 1) {
        addRune(rune0)
        if ((arg & RE2.FOLD_CASE) != 0) {
          var r1 = Unicode.simpleFold(rune0)
          while (r1 != rune0) {
            addRune(r1)
            r1 = Unicode.simpleFold(r1)
          }
        }
      } else {
        var j = 0
        while (j + 1 < runes.length) {
          var c = runes(j)
          val hi = runes(j + 1)
          while (c <= hi && c <= Unicode.MAX_ASCII) {
            addRune(c)
            c += 1
          }
          if (hi > Unicode.MAX_ASCII) matchesNonAscii = true
          j += 2
        }
      }
    }

  private def addRune(r: Int): Unit =
    if (r > Unicode.MAX_ASCII) matchesNonAscii = true
    else if (r < 64) asciiLo |= 1L << r
    else asciiHi |= 1L << r

  // op() returns i.Op but merges all the rune special cases into RUNE
  // Beware "op" is a public field.
  def runeOp(): Op = {
    (op: @scala.annotation.switch) match {
      case RUNE1 | RUNE_ANY | RUNE_ANY_NOT_NL | RUNE_ANY_NOT_LT =>
        Op.RUNE
      case _ =>
        op
    }
  }

  // MatchRune returns true if the instruction matches (and consumes) r.
  // It should only be called when op == InstRune, on a prepared instruction.
  @inline def matchRune(r: Int): Boolean =
    if (r <= Unicode.MAX_ASCII) {
      // A shift uses the low 6 bits of the rune, i.e. its index in the half.
      r >= 0 && (((if (r < 64) asciiLo else asciiHi) >>> r) & 1L) != 0
    } else matchNonAscii(r)

  // Returns true if this rune instruction (of any rune op) matches r.
  @inline private[regex] def matches(r: Int): Boolean =
    (op: @scala.annotation.switch) match {
      case RUNE            => matchRune(r)
      case RUNE1           => r == rune0
      case RUNE_ANY        => true
      case RUNE_ANY_NOT_NL => r != '\n'
      case RUNE_ANY_NOT_LT => !Utils.isLineTerminator(r)
      case _               => throw new IllegalStateException("bad inst")
    }

  private def matchNonAscii(r: Int): Boolean = {
    // Special case: single-rune slice is from literal string, not char
    // class.
    if (runes.length == 1) {
      val r0 = runes(0)
      if (r == r0) {
        return true
      }
      if ((arg & RE2.FOLD_CASE) != 0) {
        var r1 = Unicode.simpleFold(r0)
        while (r1 != r0) {
          if (r == r1) {
            return true
          }
          r1 = Unicode.simpleFold(r1)
        }
      }
      return false
    }

    // Peek at the first few pairs.
    var j = 0
    while (j < runes.length && j <= 8) {
      if (r < runes(j)) {
        return false
      }
      if (r <= runes(j + 1)) {
        return true
      }
      j += 2
    }

    // Otherwise binary search.
    var lo = 0
    var hi = runes.length / 2
    while (lo < hi) {
      val m = lo + (hi - lo) / 2
      val c = runes(2 * m)
      if (c <= r) {
        if (r <= runes(2 * m + 1)) {
          return true
        }
        lo = m + 1
      } else {
        hi = m
      }
    }

    false
  }

  override def toString = {
    (op: @scala.annotation.switch) match {
      case ALT =>
        "alt -> " + out + ", " + arg
      case ALT_MATCH =>
        "altmatch -> " + out + ", " + arg
      case CAPTURE =>
        "cap " + arg + " -> " + out
      case EMPTY_WIDTH =>
        "empty " + arg + " -> " + out
      case MATCH =>
        "match"
      case FAIL =>
        "fail"
      case NOP =>
        "nop -> " + out
      case RUNE =>
        if (runes == null) {
          "rune <null>" // can't happen
        } else {
          "rune " + escapeRunes(runes) +
            (if ((arg & RE2.FOLD_CASE) != 0) "/i" else "") + " -> " + out
        }
      case RUNE1 =>
        "rune1 " + escapeRunes(runes) + " -> " + out
      case RUNE_ANY =>
        "any -> " + out
      case RUNE_ANY_NOT_NL =>
        "anynotnl -> " + out
      case RUNE_ANY_NOT_LT =>
        "anynotlt -> " + out
      case _ =>
        throw new IllegalStateException("unhandled case in Inst.toString")
    }
  }
}

object Inst {
  type Op = Int
  object Op {
    final val ALT = 0
    final val ALT_MATCH = 1
    final val CAPTURE = 2
    final val EMPTY_WIDTH = 3
    final val FAIL = 4
    final val MATCH = 5
    final val NOP = 6
    final val RUNE = 7
    final val RUNE1 = 8
    final val RUNE_ANY = 9
    final val RUNE_ANY_NOT_NL = 10
    // Any rune except a Java line terminator.
    final val RUNE_ANY_NOT_LT = 11
  }

  // Returns an RE2 expression matching exactly |runes|.
  private def escapeRunes(runes: Array[Int]): String = {
    val out = new jl.StringBuilder
    out.append('"')
    var i = 0
    while (i < runes.length) {
      val rune = runes(i)
      Utils.escapeRune(out, rune)
      i += 1
    }
    out.append('"')
    out.toString
  }
}
