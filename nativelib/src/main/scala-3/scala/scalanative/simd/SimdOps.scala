// format: off

// BEWARE: This file is generated - direct edits will be lost.
// Do not edit this it directly other than to remove
// personally identifiable information in sourceLocation lines.
// All direct edits to this file will be lost the next time it
// is generated.
//
// See nativelib runtime/Arrays.scala.gyb for details.

package scala.scalanative
package simd

import scala.annotation.targetName
import scala.compiletime.{constValue, erasedValue, error, summonFrom}

import scala.scalanative.annotation.TargetFeature.{RiscV, X86}
import scala.scalanative.annotation.targetFeatures
import scala.scalanative.meta.CpuFeatures
import scala.scalanative.runtime.{GenericSimdIntrinsics => Intrinsics, IsVector, SimdLanes, SimdSupport, toRawPtr}
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned.{UByte, UInt, ULong, UShort}

import Simd._

/** Operations on vectors. They are not a part of `object Simd` to see its types
 *  as users do, otherwise every inlined operation would refer to the object.
 */
private[scalanative] trait SimdOps {
  // Constructors have `N`, which can be only the number of arguments, to allow both
  // `Simd[4, Int](1, 2, 3, 4)` and `Simd(1, 2, 3, 4)`. It is also the shape of the
  // result, because the erasure of `Simd[4, T]` is not stable, see `Simd.Repr`.

  /** A vector with the given values of lanes. */
  inline def apply[N >: 2 <: 2, T <: Lane](v0: T, v1: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1)
    }

  /** A vector with the given values of lanes. */
  inline def apply[N >: 4 <: 4, T <: Lane](v0: T, v1: T, v2: T, v3: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1), SimdLanes.toBits[T](v2), SimdLanes.toBits[T](v3))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1, v2, v3)
    }

  /** A vector with the given values of lanes. */
  inline def apply[N >: 8 <: 8, T <: Lane](v0: T, v1: T, v2: T, v3: T, v4: T, v5: T, v6: T, v7: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1), SimdLanes.toBits[T](v2), SimdLanes.toBits[T](v3), SimdLanes.toBits[T](v4), SimdLanes.toBits[T](v5), SimdLanes.toBits[T](v6), SimdLanes.toBits[T](v7))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1, v2, v3, v4, v5, v6, v7)
    }

  /** A vector with the given values of lanes. */
  inline def apply[N >: 16 <: 16, T <: Lane](v0: T, v1: T, v2: T, v3: T, v4: T, v5: T, v6: T, v7: T, v8: T, v9: T, v10: T, v11: T, v12: T, v13: T, v14: T, v15: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1), SimdLanes.toBits[T](v2), SimdLanes.toBits[T](v3), SimdLanes.toBits[T](v4), SimdLanes.toBits[T](v5), SimdLanes.toBits[T](v6), SimdLanes.toBits[T](v7), SimdLanes.toBits[T](v8), SimdLanes.toBits[T](v9), SimdLanes.toBits[T](v10), SimdLanes.toBits[T](v11), SimdLanes.toBits[T](v12), SimdLanes.toBits[T](v13), SimdLanes.toBits[T](v14), SimdLanes.toBits[T](v15))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)
    }

  /** A vector with the given values of lanes. */
  inline def apply[N >: 32 <: 32, T <: Lane](v0: T, v1: T, v2: T, v3: T, v4: T, v5: T, v6: T, v7: T, v8: T, v9: T, v10: T, v11: T, v12: T, v13: T, v14: T, v15: T, v16: T, v17: T, v18: T, v19: T, v20: T, v21: T, v22: T, v23: T, v24: T, v25: T, v26: T, v27: T, v28: T, v29: T, v30: T, v31: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1), SimdLanes.toBits[T](v2), SimdLanes.toBits[T](v3), SimdLanes.toBits[T](v4), SimdLanes.toBits[T](v5), SimdLanes.toBits[T](v6), SimdLanes.toBits[T](v7), SimdLanes.toBits[T](v8), SimdLanes.toBits[T](v9), SimdLanes.toBits[T](v10), SimdLanes.toBits[T](v11), SimdLanes.toBits[T](v12), SimdLanes.toBits[T](v13), SimdLanes.toBits[T](v14), SimdLanes.toBits[T](v15), SimdLanes.toBits[T](v16), SimdLanes.toBits[T](v17), SimdLanes.toBits[T](v18), SimdLanes.toBits[T](v19), SimdLanes.toBits[T](v20), SimdLanes.toBits[T](v21), SimdLanes.toBits[T](v22), SimdLanes.toBits[T](v23), SimdLanes.toBits[T](v24), SimdLanes.toBits[T](v25), SimdLanes.toBits[T](v26), SimdLanes.toBits[T](v27), SimdLanes.toBits[T](v28), SimdLanes.toBits[T](v29), SimdLanes.toBits[T](v30), SimdLanes.toBits[T](v31))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)
    }

  /** A vector with the given values of lanes. */
  inline def apply[N >: 64 <: 64, T <: Lane](v0: T, v1: T, v2: T, v3: T, v4: T, v5: T, v6: T, v7: T, v8: T, v9: T, v10: T, v11: T, v12: T, v13: T, v14: T, v15: T, v16: T, v17: T, v18: T, v19: T, v20: T, v21: T, v22: T, v23: T, v24: T, v25: T, v26: T, v27: T, v28: T, v29: T, v30: T, v31: T, v32: T, v33: T, v34: T, v35: T, v36: T, v37: T, v38: T, v39: T, v40: T, v41: T, v42: T, v43: T, v44: T, v45: T, v46: T, v47: T, v48: T, v49: T, v50: T, v51: T, v52: T, v53: T, v54: T, v55: T, v56: T, v57: T, v58: T, v59: T, v60: T, v61: T, v62: T, v63: T): Simd[N, T] =
    inline erasedValue[T] match {
      case _: UnsignedLane =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.toBits[T](v0), SimdLanes.toBits[T](v1), SimdLanes.toBits[T](v2), SimdLanes.toBits[T](v3), SimdLanes.toBits[T](v4), SimdLanes.toBits[T](v5), SimdLanes.toBits[T](v6), SimdLanes.toBits[T](v7), SimdLanes.toBits[T](v8), SimdLanes.toBits[T](v9), SimdLanes.toBits[T](v10), SimdLanes.toBits[T](v11), SimdLanes.toBits[T](v12), SimdLanes.toBits[T](v13), SimdLanes.toBits[T](v14), SimdLanes.toBits[T](v15), SimdLanes.toBits[T](v16), SimdLanes.toBits[T](v17), SimdLanes.toBits[T](v18), SimdLanes.toBits[T](v19), SimdLanes.toBits[T](v20), SimdLanes.toBits[T](v21), SimdLanes.toBits[T](v22), SimdLanes.toBits[T](v23), SimdLanes.toBits[T](v24), SimdLanes.toBits[T](v25), SimdLanes.toBits[T](v26), SimdLanes.toBits[T](v27), SimdLanes.toBits[T](v28), SimdLanes.toBits[T](v29), SimdLanes.toBits[T](v30), SimdLanes.toBits[T](v31), SimdLanes.toBits[T](v32), SimdLanes.toBits[T](v33), SimdLanes.toBits[T](v34), SimdLanes.toBits[T](v35), SimdLanes.toBits[T](v36), SimdLanes.toBits[T](v37), SimdLanes.toBits[T](v38), SimdLanes.toBits[T](v39), SimdLanes.toBits[T](v40), SimdLanes.toBits[T](v41), SimdLanes.toBits[T](v42), SimdLanes.toBits[T](v43), SimdLanes.toBits[T](v44), SimdLanes.toBits[T](v45), SimdLanes.toBits[T](v46), SimdLanes.toBits[T](v47), SimdLanes.toBits[T](v48), SimdLanes.toBits[T](v49), SimdLanes.toBits[T](v50), SimdLanes.toBits[T](v51), SimdLanes.toBits[T](v52), SimdLanes.toBits[T](v53), SimdLanes.toBits[T](v54), SimdLanes.toBits[T](v55), SimdLanes.toBits[T](v56), SimdLanes.toBits[T](v57), SimdLanes.toBits[T](v58), SimdLanes.toBits[T](v59), SimdLanes.toBits[T](v60), SimdLanes.toBits[T](v61), SimdLanes.toBits[T](v62), SimdLanes.toBits[T](v63))
      case _ =>
        Intrinsics.make[Simd[N, T], T](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63)
    }

  /** Methods that create vectors of this type, such as `Simd[4, Int].splat(1)`. */
  inline def apply[N <: Lanes, T <: Lane]: SimdShape[N, T] = new SimdShape[N, T]

  /** A vector with the same value in all lanes. */
  inline def splat[N <: Lanes, T <: Lane](value: T): Simd[N, T] =
    Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.toBits[T](value))

  inline def zero[N <: Lanes, T <: Lane]: Simd[N, T] =
    Intrinsics.zero[Simd[N, T]]()

  /** A vector with the index of each lane. */
  private[scalanative] inline def indices[N <: Lanes, T <: Lane]: Simd[N, T] =
    inline constValue[N] match {
      case 2 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1))
      case 4 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1), SimdLanes.bitsOf[T](2), SimdLanes.bitsOf[T](3))
      case 8 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1), SimdLanes.bitsOf[T](2), SimdLanes.bitsOf[T](3), SimdLanes.bitsOf[T](4), SimdLanes.bitsOf[T](5), SimdLanes.bitsOf[T](6), SimdLanes.bitsOf[T](7))
      case 16 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1), SimdLanes.bitsOf[T](2), SimdLanes.bitsOf[T](3), SimdLanes.bitsOf[T](4), SimdLanes.bitsOf[T](5), SimdLanes.bitsOf[T](6), SimdLanes.bitsOf[T](7), SimdLanes.bitsOf[T](8), SimdLanes.bitsOf[T](9), SimdLanes.bitsOf[T](10), SimdLanes.bitsOf[T](11), SimdLanes.bitsOf[T](12), SimdLanes.bitsOf[T](13), SimdLanes.bitsOf[T](14), SimdLanes.bitsOf[T](15))
      case 32 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1), SimdLanes.bitsOf[T](2), SimdLanes.bitsOf[T](3), SimdLanes.bitsOf[T](4), SimdLanes.bitsOf[T](5), SimdLanes.bitsOf[T](6), SimdLanes.bitsOf[T](7), SimdLanes.bitsOf[T](8), SimdLanes.bitsOf[T](9), SimdLanes.bitsOf[T](10), SimdLanes.bitsOf[T](11), SimdLanes.bitsOf[T](12), SimdLanes.bitsOf[T](13), SimdLanes.bitsOf[T](14), SimdLanes.bitsOf[T](15), SimdLanes.bitsOf[T](16), SimdLanes.bitsOf[T](17), SimdLanes.bitsOf[T](18), SimdLanes.bitsOf[T](19), SimdLanes.bitsOf[T](20), SimdLanes.bitsOf[T](21), SimdLanes.bitsOf[T](22), SimdLanes.bitsOf[T](23), SimdLanes.bitsOf[T](24), SimdLanes.bitsOf[T](25), SimdLanes.bitsOf[T](26), SimdLanes.bitsOf[T](27), SimdLanes.bitsOf[T](28), SimdLanes.bitsOf[T](29), SimdLanes.bitsOf[T](30), SimdLanes.bitsOf[T](31))
      case 64 =>
        Intrinsics.make[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](0), SimdLanes.bitsOf[T](1), SimdLanes.bitsOf[T](2), SimdLanes.bitsOf[T](3), SimdLanes.bitsOf[T](4), SimdLanes.bitsOf[T](5), SimdLanes.bitsOf[T](6), SimdLanes.bitsOf[T](7), SimdLanes.bitsOf[T](8), SimdLanes.bitsOf[T](9), SimdLanes.bitsOf[T](10), SimdLanes.bitsOf[T](11), SimdLanes.bitsOf[T](12), SimdLanes.bitsOf[T](13), SimdLanes.bitsOf[T](14), SimdLanes.bitsOf[T](15), SimdLanes.bitsOf[T](16), SimdLanes.bitsOf[T](17), SimdLanes.bitsOf[T](18), SimdLanes.bitsOf[T](19), SimdLanes.bitsOf[T](20), SimdLanes.bitsOf[T](21), SimdLanes.bitsOf[T](22), SimdLanes.bitsOf[T](23), SimdLanes.bitsOf[T](24), SimdLanes.bitsOf[T](25), SimdLanes.bitsOf[T](26), SimdLanes.bitsOf[T](27), SimdLanes.bitsOf[T](28), SimdLanes.bitsOf[T](29), SimdLanes.bitsOf[T](30), SimdLanes.bitsOf[T](31), SimdLanes.bitsOf[T](32), SimdLanes.bitsOf[T](33), SimdLanes.bitsOf[T](34), SimdLanes.bitsOf[T](35), SimdLanes.bitsOf[T](36), SimdLanes.bitsOf[T](37), SimdLanes.bitsOf[T](38), SimdLanes.bitsOf[T](39), SimdLanes.bitsOf[T](40), SimdLanes.bitsOf[T](41), SimdLanes.bitsOf[T](42), SimdLanes.bitsOf[T](43), SimdLanes.bitsOf[T](44), SimdLanes.bitsOf[T](45), SimdLanes.bitsOf[T](46), SimdLanes.bitsOf[T](47), SimdLanes.bitsOf[T](48), SimdLanes.bitsOf[T](49), SimdLanes.bitsOf[T](50), SimdLanes.bitsOf[T](51), SimdLanes.bitsOf[T](52), SimdLanes.bitsOf[T](53), SimdLanes.bitsOf[T](54), SimdLanes.bitsOf[T](55), SimdLanes.bitsOf[T](56), SimdLanes.bitsOf[T](57), SimdLanes.bitsOf[T](58), SimdLanes.bitsOf[T](59), SimdLanes.bitsOf[T](60), SimdLanes.bitsOf[T](61), SimdLanes.bitsOf[T](62), SimdLanes.bitsOf[T](63))
    }

  /** The number of lanes as a value. */
  inline def lanes[N <: Lanes]: Int = constValue[N]

  /** Runs the kernel with the largest vectors that fit in registers of the CPU,
   *  of 128, 256 or 512 bits.
   *
   *  The kernel is compiled for each of these sizes. The CPU is asked when the
   *  program runs, unless the answer is known at link time. Versions that are
   *  never used are not linked, only the one of 128 bits is left on targets
   *  other than x86 and RISC-V.
   *
   *  Each call contains all versions of the kernel, so put whole loops in it,
   *  and call it from a method if it is used many times.
   */
  inline def best[T <: Lane, A, R](inline kernel: Kernel[T, A, R])(input: A): R = {
    rejectVectors[A]
    runOnCpu[R](
      kernel.apply[LanesIn512[T]](input),
      kernel.apply[LanesIn256[T]](input),
      kernel.apply[LanesIn128[T]](input)
    )
  }

  /** Runs code with the largest vectors that fit in registers of the CPU, without
   *  a separate [[Simd.Kernel]]. Its argument creates vectors of this size, with
   *  lanes of type `T`:
   *
   *  ```scala sc:compile
   *  def sum(xs: Array[Int]): Int =
   *    Simd.best[Int] { s => s.fold(xs)(s.zero)(_ + _).sum }
   *  ```
   *
   *  The code has to be a literal function. It can use values defined outside of
   *  it, except for vectors. In an `inline` method use a kernel instead.
   */
  transparent inline def best[T <: Lane]: SimdBest[T] = new SimdBest[T]

  /** Runs the version of code for the largest registers of the CPU. Features of the
   *  CPU are detected once, here it is only a test of bits in memory. They are the
   *  same as in `TargetFeatures.vectorSize` of tools.
   */
  private[scalanative] inline def runOnCpu[R](
      inline with512: R,
      inline with256: R,
      inline with128: R
  ): R = {
    rejectVectors[R]

    // `f` is the foundation: lanes of 32 and 64 bits. `bw` adds 8 and 16 bits, `dq`
    // more operations on 64 bits, `vl` smaller vectors. Code can mix all of them.
    // Features of other architectures are skipped.
    @targetFeatures(
      X86.avx512f, X86.avx512bw, X86.avx512dq, X86.avx512vl, X86.fma,
      RiscV.v, RiscV.zvl512b
    )
    def in512(): R = with512

    @targetFeatures(X86.avx2, X86.fma, RiscV.v, RiscV.zvl256b)
    def in256(): R = with256

    // Without `v` RISC-V has no vectors at all
    @targetFeatures(RiscV.v)
    def in128(): R = with128

    // NEON has only 128 bits. Larger registers of SVE are not used yet.
    if (CpuFeatures.hasAllOf(X86.avx512f, X86.avx512bw, X86.avx512dq, X86.avx512vl, X86.fma) ||
        CpuFeatures.hasAllOf(RiscV.v, RiscV.zvl512b))
      in512()
    else if (CpuFeatures.hasAllOf(X86.avx2, X86.fma) ||
        CpuFeatures.hasAllOf(RiscV.v, RiscV.zvl256b))
      in256()
    else if (CpuFeatures.has(RiscV.v)) in128()
    else with128
  }

  /** Vectors are passed in a different way by methods with other features. */
  private[scalanative] inline def rejectVectors[A]: Unit =
    summonFrom {
      case _: IsVector[A] =>
        error("Simd.best cannot take or return vectors, use arrays, pointers and numbers")
      case _ => ()
    }

  /** Reads the lanes from memory. */
  inline def load[N <: Lanes, T <: Lane](ptr: Ptr[T]): Simd[N, T] =
    Intrinsics.load[Simd[N, T]](toRawPtr(ptr))

  /** Reads the lanes from memory aligned to the size of the vector. */
  inline def loadAligned[N <: Lanes, T <: Lane](ptr: Ptr[T]): Simd[N, T] =
    Intrinsics.loadAligned[Simd[N, T]](toRawPtr(ptr))

  /** Reads the lanes from elements of an array starting at `offset`. */
  inline def load[N <: Lanes, T <: Lane](array: Array[Bits[T]], offset: Int): Simd[N, T] =
    Intrinsics.load[Simd[N, T]](SimdLanes.elements[T](array, offset, constValue[N]))

  @targetName("loadImmutable")
  inline def load[N <: Lanes, T <: Lane](array: IArray[Bits[T]], offset: Int): Simd[N, T] =
    load[N, T](array.asInstanceOf[Array[Bits[T]]], offset)

  extension [N <: Lanes, T <: Lane](vector: Simd[N, T]) {

    /** The value of a lane. */
    inline def apply(lane: Int): T = {
      SimdSupport.checkLane(lane, constValue[N])
      SimdLanes.fromBits[T](Intrinsics.extract[Simd[N, T], Bits[T]](vector, lane))
    }

    /** A vector with the value of one lane replaced. */
    inline def updated(lane: Int, value: T): Simd[N, T] = {
      SimdSupport.checkLane(lane, constValue[N])
      Intrinsics.insert[Simd[N, T], Bits[T]](vector, SimdLanes.toBits[T](value), lane)
    }

    /** Selects `N` lanes of this vector (from 0 to `N - 1`) and of the other one
     *  (from `N` to `2 * N - 1`). The arguments have to be constants.
     */
    inline def shuffle(that: Simd[N, T], inline lanes: Int*): Simd[N, T] =
      Intrinsics.shuffle[Simd[N, T]](vector, that, lanes: _*)

    /** The first half of lanes. */
    inline def low: Simd[Half[N], T] =
      Intrinsics.low[Simd[N, T], Simd[Half[N], T]](vector)

    /** The second half of lanes. */
    inline def high: Simd[Half[N], T] =
      Intrinsics.high[Simd[N, T], Simd[Half[N], T]](vector)

    /** Lanes of this vector followed by lanes of the other one. */
    inline def concat(that: Simd[N, T]): Simd[Twice[N], T] =
      Intrinsics.concat[Simd[N, T], Simd[Twice[N], T]](vector, that)

    inline def +(that: Simd[N, T]): Simd[N, T] = Intrinsics.add[Simd[N, T]](vector, that)
    inline def -(that: Simd[N, T]): Simd[N, T] = Intrinsics.sub[Simd[N, T]](vector, that)
    inline def *(that: Simd[N, T]): Simd[N, T] = Intrinsics.mul[Simd[N, T]](vector, that)

    /** The lesser of values of each lane, NaN if any of them is NaN. */
    inline def min(that: Simd[N, T]): Simd[N, T] = Intrinsics.min[Simd[N, T]](vector, that)

    /** The greater of values of each lane, NaN if any of them is NaN. */
    inline def max(that: Simd[N, T]): Simd[N, T] = Intrinsics.max[Simd[N, T]](vector, that)

    /** Sum of all lanes. Integers wrap around as any sum of `T`, floating point
     *  values are added in any order.
     */
    inline def sum: T =
      SimdLanes.fromBits[T](Intrinsics.sum[Simd[N, T], Bits[T]](vector))

    /** The least value of all lanes, NaN if any of them is NaN. */
    inline def reduceMin: T =
      SimdLanes.fromBits[T](Intrinsics.reduceMin[Simd[N, T], Bits[T]](vector))

    /** The greatest value of all lanes, NaN if any of them is NaN. */
    inline def reduceMax: T =
      SimdLanes.fromBits[T](Intrinsics.reduceMax[Simd[N, T], Bits[T]](vector))

    // Comparisons of lanes
    inline def ===(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpEq[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
    inline def =!=(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpNe[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
    inline def <(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpLt[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
    inline def <=(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpLe[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
    inline def >(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpGt[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
    inline def >=(that: Simd[N, T]): Mask[N, MaskLane[T]] =
      Intrinsics.cmpGe[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)

    /** Whether values of all lanes are equal, as `===` compares them. */
    inline def sameLanes(that: Simd[N, T]): Boolean =
      Intrinsics.all[Mask[N, MaskLane[T]]](
        Intrinsics.cmpEq[Simd[N, T], Mask[N, MaskLane[T]]](vector, that)
      )

    /** Converts the value of each lane. Floating point values are rounded towards
     *  zero, the ones out of range of an integer become the closest one and NaN
     *  becomes 0. Integers are extended, or keep only their lowest bits.
     */
    inline def to[U <: Lane]: Simd[N, U] =
      Intrinsics.convert[Simd[N, T], Simd[N, U]](vector)

    /** Converts the value of each lane, see `to`. */
    inline def toInt8x8: Simd[8, Byte] =
      Intrinsics.convert[Simd[N, T], Simd[8, Byte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt16x4: Simd[4, Short] =
      Intrinsics.convert[Simd[N, T], Simd[4, Short]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt32x2: Simd[2, Int] =
      Intrinsics.convert[Simd[N, T], Simd[2, Int]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt8x8: Simd[8, UByte] =
      Intrinsics.convert[Simd[N, T], Simd[8, UByte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt16x4: Simd[4, UShort] =
      Intrinsics.convert[Simd[N, T], Simd[4, UShort]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt32x2: Simd[2, UInt] =
      Intrinsics.convert[Simd[N, T], Simd[2, UInt]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat32x2: Simd[2, Float] =
      Intrinsics.convert[Simd[N, T], Simd[2, Float]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt8x16: Simd[16, Byte] =
      Intrinsics.convert[Simd[N, T], Simd[16, Byte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt16x8: Simd[8, Short] =
      Intrinsics.convert[Simd[N, T], Simd[8, Short]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt32x4: Simd[4, Int] =
      Intrinsics.convert[Simd[N, T], Simd[4, Int]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt64x2: Simd[2, Long] =
      Intrinsics.convert[Simd[N, T], Simd[2, Long]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt8x16: Simd[16, UByte] =
      Intrinsics.convert[Simd[N, T], Simd[16, UByte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt16x8: Simd[8, UShort] =
      Intrinsics.convert[Simd[N, T], Simd[8, UShort]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt32x4: Simd[4, UInt] =
      Intrinsics.convert[Simd[N, T], Simd[4, UInt]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt64x2: Simd[2, ULong] =
      Intrinsics.convert[Simd[N, T], Simd[2, ULong]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat32x4: Simd[4, Float] =
      Intrinsics.convert[Simd[N, T], Simd[4, Float]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat64x2: Simd[2, Double] =
      Intrinsics.convert[Simd[N, T], Simd[2, Double]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt8x32: Simd[32, Byte] =
      Intrinsics.convert[Simd[N, T], Simd[32, Byte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt16x16: Simd[16, Short] =
      Intrinsics.convert[Simd[N, T], Simd[16, Short]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt32x8: Simd[8, Int] =
      Intrinsics.convert[Simd[N, T], Simd[8, Int]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt64x4: Simd[4, Long] =
      Intrinsics.convert[Simd[N, T], Simd[4, Long]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt8x32: Simd[32, UByte] =
      Intrinsics.convert[Simd[N, T], Simd[32, UByte]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt16x16: Simd[16, UShort] =
      Intrinsics.convert[Simd[N, T], Simd[16, UShort]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt32x8: Simd[8, UInt] =
      Intrinsics.convert[Simd[N, T], Simd[8, UInt]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt64x4: Simd[4, ULong] =
      Intrinsics.convert[Simd[N, T], Simd[4, ULong]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat32x8: Simd[8, Float] =
      Intrinsics.convert[Simd[N, T], Simd[8, Float]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat64x4: Simd[4, Double] =
      Intrinsics.convert[Simd[N, T], Simd[4, Double]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt16x32: Simd[32, Short] =
      Intrinsics.convert[Simd[N, T], Simd[32, Short]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt32x16: Simd[16, Int] =
      Intrinsics.convert[Simd[N, T], Simd[16, Int]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toInt64x8: Simd[8, Long] =
      Intrinsics.convert[Simd[N, T], Simd[8, Long]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt16x32: Simd[32, UShort] =
      Intrinsics.convert[Simd[N, T], Simd[32, UShort]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt32x16: Simd[16, UInt] =
      Intrinsics.convert[Simd[N, T], Simd[16, UInt]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toUInt64x8: Simd[8, ULong] =
      Intrinsics.convert[Simd[N, T], Simd[8, ULong]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat32x16: Simd[16, Float] =
      Intrinsics.convert[Simd[N, T], Simd[16, Float]](vector)
    /** Converts the value of each lane, see `to`. */
    inline def toFloat64x8: Simd[8, Double] =
      Intrinsics.convert[Simd[N, T], Simd[8, Double]](vector)

    // The same bits as a vector of another type, lanes are ordered as in memory
    inline def asInt8x8: Simd[8, Byte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Byte]](vector)
    inline def asInt16x4: Simd[4, Short] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, Short]](vector)
    inline def asInt32x2: Simd[2, Int] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, Int]](vector)
    inline def asUInt8x8: Simd[8, UByte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, UByte]](vector)
    inline def asUInt16x4: Simd[4, UShort] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, UShort]](vector)
    inline def asUInt32x2: Simd[2, UInt] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, UInt]](vector)
    inline def asFloat32x2: Simd[2, Float] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, Float]](vector)
    inline def asInt8x16: Simd[16, Byte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, Byte]](vector)
    inline def asInt16x8: Simd[8, Short] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Short]](vector)
    inline def asInt32x4: Simd[4, Int] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, Int]](vector)
    inline def asInt64x2: Simd[2, Long] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, Long]](vector)
    inline def asUInt8x16: Simd[16, UByte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, UByte]](vector)
    inline def asUInt16x8: Simd[8, UShort] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, UShort]](vector)
    inline def asUInt32x4: Simd[4, UInt] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, UInt]](vector)
    inline def asUInt64x2: Simd[2, ULong] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, ULong]](vector)
    inline def asFloat32x4: Simd[4, Float] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, Float]](vector)
    inline def asFloat64x2: Simd[2, Double] =
      Intrinsics.reinterpret[Simd[N, T], Simd[2, Double]](vector)
    inline def asInt8x32: Simd[32, Byte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[32, Byte]](vector)
    inline def asInt16x16: Simd[16, Short] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, Short]](vector)
    inline def asInt32x8: Simd[8, Int] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Int]](vector)
    inline def asInt64x4: Simd[4, Long] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, Long]](vector)
    inline def asUInt8x32: Simd[32, UByte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[32, UByte]](vector)
    inline def asUInt16x16: Simd[16, UShort] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, UShort]](vector)
    inline def asUInt32x8: Simd[8, UInt] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, UInt]](vector)
    inline def asUInt64x4: Simd[4, ULong] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, ULong]](vector)
    inline def asFloat32x8: Simd[8, Float] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Float]](vector)
    inline def asFloat64x4: Simd[4, Double] =
      Intrinsics.reinterpret[Simd[N, T], Simd[4, Double]](vector)
    inline def asInt8x64: Simd[64, Byte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[64, Byte]](vector)
    inline def asInt16x32: Simd[32, Short] =
      Intrinsics.reinterpret[Simd[N, T], Simd[32, Short]](vector)
    inline def asInt32x16: Simd[16, Int] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, Int]](vector)
    inline def asInt64x8: Simd[8, Long] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Long]](vector)
    inline def asUInt8x64: Simd[64, UByte] =
      Intrinsics.reinterpret[Simd[N, T], Simd[64, UByte]](vector)
    inline def asUInt16x32: Simd[32, UShort] =
      Intrinsics.reinterpret[Simd[N, T], Simd[32, UShort]](vector)
    inline def asUInt32x16: Simd[16, UInt] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, UInt]](vector)
    inline def asUInt64x8: Simd[8, ULong] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, ULong]](vector)
    inline def asFloat32x16: Simd[16, Float] =
      Intrinsics.reinterpret[Simd[N, T], Simd[16, Float]](vector)
    inline def asFloat64x8: Simd[8, Double] =
      Intrinsics.reinterpret[Simd[N, T], Simd[8, Double]](vector)

    /** Writes the lanes to memory. */
    inline def store(ptr: Ptr[T]): Unit =
      Intrinsics.store[Simd[N, T]](toRawPtr(ptr), vector)

    /** Writes the lanes to memory aligned to the size of the vector. */
    inline def storeAligned(ptr: Ptr[T]): Unit =
      Intrinsics.storeAligned[Simd[N, T]](toRawPtr(ptr), vector)

    /** Writes the lanes to elements of an array starting at `offset`. */
    inline def store(array: Array[Bits[T]], offset: Int): Unit =
      Intrinsics.store[Simd[N, T]](SimdLanes.elements[T](array, offset, constValue[N]), vector)
  }

  extension [N <: Lanes, T <: FloatingLane](vector: Simd[N, T]) {
    inline def /(that: Simd[N, T]): Simd[N, T] = Intrinsics.div[Simd[N, T]](vector, that)

    /** The square root of each lane. */
    inline def sqrt: Simd[N, T] = Intrinsics.sqrt[Simd[N, T]](vector)

    /** `this * factor + addend`, rounded once. It is slow on CPUs without such an
     *  instruction, which x86-64 CPUs are assumed to be by default.
     */
    inline def fma(factor: Simd[N, T], addend: Simd[N, T]): Simd[N, T] =
      Intrinsics.fma[Simd[N, T]](vector, factor, addend)
  }

  extension [N <: Lanes, T <: Byte | UByte](vector: Simd[N, T])
    /** Selects a lane of this vector for each index, 0 if there is no such lane.
     *  Unlike in `shuffle`, indices do not have to be constants.
     */
    inline def swizzle(indices: Simd[N, UByte]): Simd[N, T] =
      Intrinsics.swizzle[Simd[N, T], Simd[N, UByte]](vector, indices)

  extension [N <: Lanes, T <: SignedLane](vector: Simd[N, T]) {

    /** The absolute value of each lane, the lowest integer is left unchanged. */
    inline def abs: Simd[N, T] = Intrinsics.abs[Simd[N, T]](vector)

    inline def unary_- : Simd[N, T] = inline erasedValue[T] match {
      case _: FloatingLane =>
        Intrinsics.mul[Simd[N, T]](vector, Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](-1)))
      case _ =>
        Intrinsics.sub[Simd[N, T]](Intrinsics.zero[Simd[N, T]](), vector)
    }
  }

  extension [N <: Lanes, T <: IntegerLane](vector: Simd[N, T]) {
    inline def &(that: Simd[N, T]): Simd[N, T] = Intrinsics.and[Simd[N, T]](vector, that)
    inline def |(that: Simd[N, T]): Simd[N, T] = Intrinsics.or[Simd[N, T]](vector, that)
    inline def ^(that: Simd[N, T]): Simd[N, T] = Intrinsics.xor[Simd[N, T]](vector, that)

    /** Adds lanes, results out of range of `T` become the closest value. */
    inline def saturatingAdd(that: Simd[N, T]): Simd[N, T] =
      Intrinsics.saturatingAdd[Simd[N, T]](vector, that)

    /** Subtracts lanes, results out of range of `T` become the closest value. */
    inline def saturatingSub(that: Simd[N, T]): Simd[N, T] =
      Intrinsics.saturatingSub[Simd[N, T]](vector, that)

    inline def unary_~ : Simd[N, T] =
      Intrinsics.xor[Simd[N, T]](vector, Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](-1)))

    // Only the lowest bits of the shift are used, as many as to count bits of a
    // lane: shifting by the width of a lane leaves the vector unchanged. `>>` of
    // unsigned lanes is the same as `>>>`
    inline def <<(bits: Int): Simd[N, T] =
      Intrinsics.shl[Simd[N, T]](vector, Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](bits)))
    inline def >>(bits: Int): Simd[N, T] =
      Intrinsics.shr[Simd[N, T]](vector, Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](bits)))
    inline def >>>(bits: Int): Simd[N, T] =
      Intrinsics.ushr[Simd[N, T]](vector, Intrinsics.splat[Simd[N, T], Bits[T]](SimdLanes.bitsOf[T](bits)))
  }
}

/** Operations on masks, see `SimdOps`. */
private[scalanative] trait MaskOps {

  /** A mask with the given lanes set. */
  inline def apply[N >: 2 <: 2, T <: Lane](v0: Boolean, v1: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1)

  /** A mask with the given lanes set. */
  inline def apply[N >: 4 <: 4, T <: Lane](v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1, v2, v3)

  /** A mask with the given lanes set. */
  inline def apply[N >: 8 <: 8, T <: Lane](v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1, v2, v3, v4, v5, v6, v7)

  /** A mask with the given lanes set. */
  inline def apply[N >: 16 <: 16, T <: Lane](v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15)

  /** A mask with the given lanes set. */
  inline def apply[N >: 32 <: 32, T <: Lane](v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31)

  /** A mask with the given lanes set. */
  inline def apply[N >: 64 <: 64, T <: Lane](v0: Boolean, v1: Boolean, v2: Boolean, v3: Boolean, v4: Boolean, v5: Boolean, v6: Boolean, v7: Boolean, v8: Boolean, v9: Boolean, v10: Boolean, v11: Boolean, v12: Boolean, v13: Boolean, v14: Boolean, v15: Boolean, v16: Boolean, v17: Boolean, v18: Boolean, v19: Boolean, v20: Boolean, v21: Boolean, v22: Boolean, v23: Boolean, v24: Boolean, v25: Boolean, v26: Boolean, v27: Boolean, v28: Boolean, v29: Boolean, v30: Boolean, v31: Boolean, v32: Boolean, v33: Boolean, v34: Boolean, v35: Boolean, v36: Boolean, v37: Boolean, v38: Boolean, v39: Boolean, v40: Boolean, v41: Boolean, v42: Boolean, v43: Boolean, v44: Boolean, v45: Boolean, v46: Boolean, v47: Boolean, v48: Boolean, v49: Boolean, v50: Boolean, v51: Boolean, v52: Boolean, v53: Boolean, v54: Boolean, v55: Boolean, v56: Boolean, v57: Boolean, v58: Boolean, v59: Boolean, v60: Boolean, v61: Boolean, v62: Boolean, v63: Boolean): Mask[N, T] =
    Intrinsics.make[Mask[N, T], Boolean](v0, v1, v2, v3, v4, v5, v6, v7, v8, v9, v10, v11, v12, v13, v14, v15, v16, v17, v18, v19, v20, v21, v22, v23, v24, v25, v26, v27, v28, v29, v30, v31, v32, v33, v34, v35, v36, v37, v38, v39, v40, v41, v42, v43, v44, v45, v46, v47, v48, v49, v50, v51, v52, v53, v54, v55, v56, v57, v58, v59, v60, v61, v62, v63)

  extension [N <: Lanes, T <: Lane](mask: Mask[N, T]) {

    /** Whether the lane is set. */
    inline def apply(lane: Int): Boolean = {
      SimdSupport.checkLane(lane, constValue[N])
      Intrinsics.extract[Mask[N, T], Boolean](mask, lane)
    }

    /** Whether at least one lane is set. */
    inline def any: Boolean = Intrinsics.any[Mask[N, T]](mask)

    /** Whether all lanes are set. */
    inline def all: Boolean = Intrinsics.all[Mask[N, T]](mask)

    /** A number with a bit set for each set lane, the lowest one for lane 0. */
    inline def toBitMask: Mask.Bits[N] = Intrinsics.toBitMask[Mask[N, T], Mask.Bits[N]](mask)

    inline def &(that: Mask[N, T]): Mask[N, T] = Intrinsics.and[Mask[N, T]](mask, that)
    inline def |(that: Mask[N, T]): Mask[N, T] = Intrinsics.or[Mask[N, T]](mask, that)
    inline def ^(that: Mask[N, T]): Mask[N, T] = Intrinsics.xor[Mask[N, T]](mask, that)
    inline def unary_! : Mask[N, T] = Intrinsics.not[Mask[N, T]](mask)

    /** Takes lanes set in this mask from `ifSet`, the others from `ifUnset`. */
    // The proof is inline, because otherwise code of users would create it
    inline def select[U <: Lane](ifSet: Simd[N, U], ifUnset: Simd[N, U])(using inline isMask: MaskLane[U] =:= T): Simd[N, U] =
      Intrinsics.select[Mask[N, T], Simd[N, U]](mask, ifSet, ifUnset)

    /** A vector with all bits of set lanes set, and none of the others. */
    inline def asSimd: Simd[N, T] = Intrinsics.reinterpret[Mask[N, T], Simd[N, T]](mask)

    inline def asInt8x8: Simd[8, Byte] =
      Intrinsics.reinterpret[Mask[N, T], Simd[8, Byte]](mask)
    inline def asInt16x4: Simd[4, Short] =
      Intrinsics.reinterpret[Mask[N, T], Simd[4, Short]](mask)
    inline def asInt32x2: Simd[2, Int] =
      Intrinsics.reinterpret[Mask[N, T], Simd[2, Int]](mask)
    inline def asInt8x16: Simd[16, Byte] =
      Intrinsics.reinterpret[Mask[N, T], Simd[16, Byte]](mask)
    inline def asInt16x8: Simd[8, Short] =
      Intrinsics.reinterpret[Mask[N, T], Simd[8, Short]](mask)
    inline def asInt32x4: Simd[4, Int] =
      Intrinsics.reinterpret[Mask[N, T], Simd[4, Int]](mask)
    inline def asInt64x2: Simd[2, Long] =
      Intrinsics.reinterpret[Mask[N, T], Simd[2, Long]](mask)
    inline def asInt8x32: Simd[32, Byte] =
      Intrinsics.reinterpret[Mask[N, T], Simd[32, Byte]](mask)
    inline def asInt16x16: Simd[16, Short] =
      Intrinsics.reinterpret[Mask[N, T], Simd[16, Short]](mask)
    inline def asInt32x8: Simd[8, Int] =
      Intrinsics.reinterpret[Mask[N, T], Simd[8, Int]](mask)
    inline def asInt64x4: Simd[4, Long] =
      Intrinsics.reinterpret[Mask[N, T], Simd[4, Long]](mask)
    inline def asInt8x64: Simd[64, Byte] =
      Intrinsics.reinterpret[Mask[N, T], Simd[64, Byte]](mask)
    inline def asInt16x32: Simd[32, Short] =
      Intrinsics.reinterpret[Mask[N, T], Simd[32, Short]](mask)
    inline def asInt32x16: Simd[16, Int] =
      Intrinsics.reinterpret[Mask[N, T], Simd[16, Int]](mask)
    inline def asInt64x8: Simd[8, Long] =
      Intrinsics.reinterpret[Mask[N, T], Simd[8, Long]](mask)
  }
}
