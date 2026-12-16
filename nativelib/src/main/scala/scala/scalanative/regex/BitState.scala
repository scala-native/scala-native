// Copyright 2008 The RE2 Authors. All rights reserved.
// Use of this source code is governed by a BSD-style
// license that can be found in the LICENSE file.

// Original C++ source here:
// https://github.com/google/re2/blob/main/re2/bitstate.cc

package scala.scalanative
package regex

import java.util.Arrays

import Inst.{Op => IOP}

// Finds the submatches of a match whose bounds are known, by backtracking
// over the program. Each pair of an instruction and a position is visited
// at most once, which bounds the work by their number: the bit set of the
// visited pairs is what limits the size of the matches it can handle. The
// first match found in priority order is the leftmost-first one, with the
// submatches the NFA would find.
//
// Not thread-safe: each Machine has its own.
private[regex] final class BitState(re2: RE2) {
  import BitState._

  private val insts = re2.prog.insts()

  private var visited = new Array[Long](64)
  // Width of the span searched, in positions.
  private var width = 0

  // Stack of jobs: a thread at an instruction and position, or the value of
  // a capture to restore when backtracking past where it was set.
  private var jobPc = new Array[Int](64)
  private var jobPos = new Array[Int](64)
  // -1 for a thread, otherwise the index of the capture to restore.
  private var jobCap = new Array[Int](64)
  private var njobs = 0

  // Whether a match spanning |len| positions is small enough to search.
  def canSearch(len: Int): Boolean =
    insts.length.toLong * (len + 1) <= MaxVisited

  // Finds the submatches of the leftmost-first match starting at |start| and
  // ending at |end| into the first |ncap| entries of |cap|.
  def search(
      in: MachineInput,
      start: Int,
      end: Int,
      cap: Array[Int],
      ncap: Int
  ): Boolean = {
    width = end - start + 1
    val words = ((insts.length.toLong * width + 63) >>> 6).toInt
    if (words > visited.length) visited = new Array[Long](words)
    else Arrays.fill(visited, 0, words, 0L)
    Arrays.fill(cap, 0, ncap, -1)
    njobs = 0

    val str = MachineInput.asString(in)
    // The context of the last position an assertion was tested at.
    var ctxPos = -1
    var ctx = 0
    push(re2.prog.start, start, -1)
    while (njobs > 0) {
      njobs -= 1
      val c = jobCap(njobs)
      if (c >= 0) cap(c) = jobPos(njobs)
      else {
        var pc = jobPc(njobs)
        var p = jobPos(njobs)
        var running = true
        while (running && shouldVisit(pc, p - start)) {
          val i = insts(pc)
          (i.op: @scala.annotation.switch) match {
            case IOP.FAIL =>
              running = false
            case IOP.ALT | IOP.ALT_MATCH =>
              // The second branch is explored after the first one fails.
              push(i.arg, p, -1)
              pc = i.out
            case IOP.NOP =>
              pc = i.out
            case IOP.CAPTURE =>
              if (i.arg < ncap) {
                push(0, cap(i.arg), i.arg)
                cap(i.arg) = p
              }
              pc = i.out
            case IOP.EMPTY_WIDTH =>
              if (ctxPos != p) {
                ctx = in.context(p)
                ctxPos = p
              }
              if ((i.arg & ~ctx) != 0) running = false
              else pc = i.out
            case IOP.MATCH =>
              if (p != end) running = false
              else {
                cap(0) = start
                cap(1) = end
                return true
              }
            case _ =>
              // A rune instruction: no rune is consumed past the end.
              if (p >= end) running = false
              else {
                val r = MachineInput.stepAt(in, str, p)
                if (i.matches(r >> 3) && p + (r & 7) <= end) {
                  pc = i.out
                  p += r & 7
                } else running = false
              }
          }
        }
      }
    }
    false
  }

  // Marks the pair of |pc| and the position |off| after the start as
  // visited, returns whether it was not yet.
  private def shouldVisit(pc: Int, off: Int): Boolean = {
    val n = pc.toLong * width + off
    val w = (n >>> 6).toInt
    val bit = 1L << (n & 63)
    if ((visited(w) & bit) != 0) false
    else {
      visited(w) |= bit
      true
    }
  }

  private def push(pc: Int, pos: Int, cap: Int): Unit = {
    if (njobs == jobPc.length) {
      val n = njobs * 2
      jobPc = Arrays.copyOf(jobPc, n)
      jobPos = Arrays.copyOf(jobPos, n)
      jobCap = Arrays.copyOf(jobCap, n)
    }
    jobPc(njobs) = pc
    jobPos(njobs) = pos
    jobCap(njobs) = cap
    njobs += 1
  }
}

private[regex] object BitState {
  // Bound of the number of pairs of an instruction and a position, as in
  // RE2: a bit set of 32 KiB.
  private final val MaxVisited = 256 * 1024
}
