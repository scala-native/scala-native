package scala.scalanative
package runtime

/** Operations of `simd.Simd` and `simd.Mask`, which are written once for
 *  vectors of any shape. The compiler plugin replaces them with methods of
 *  `SimdIntrinsics` or `SimdFunctions` for the shape known where the operation
 *  is inlined, before types are erased.
 *
 *  Type parameters are types of vectors, except for `B`, a type of a lane. It
 *  is public only because these operations are inlined to code of users.
 */
object GenericSimdIntrinsics {
  def zero[R](): R = intrinsic
  def splat[R, B](value: B): R = intrinsic
  def make[R, B](lanes: B*): R = intrinsic
  def load[R](ptr: RawPtr): R = intrinsic
  def loadAligned[R](ptr: RawPtr): R = intrinsic
  def store[R](ptr: RawPtr, v: R): Unit = intrinsic
  def storeAligned[R](ptr: RawPtr, v: R): Unit = intrinsic
  def extract[R, B](v: R, lane: Int): B = intrinsic
  def insert[R, B](v: R, value: B, lane: Int): R = intrinsic
  def shuffle[R](a: R, b: R, lanes: Int*): R = intrinsic
  def low[R, S](v: R): S = intrinsic
  def high[R, S](v: R): S = intrinsic
  def concat[R, S](low: R, high: R): S = intrinsic
  def add[R](a: R, b: R): R = intrinsic
  def sub[R](a: R, b: R): R = intrinsic
  def mul[R](a: R, b: R): R = intrinsic
  def div[R](a: R, b: R): R = intrinsic
  def and[R](a: R, b: R): R = intrinsic
  def or[R](a: R, b: R): R = intrinsic
  def xor[R](a: R, b: R): R = intrinsic
  def not[R](v: R): R = intrinsic
  def min[R](a: R, b: R): R = intrinsic
  def max[R](a: R, b: R): R = intrinsic
  def abs[R](v: R): R = intrinsic
  def sum[R, B](v: R): B = intrinsic
  def reduceMin[R, B](v: R): B = intrinsic
  def reduceMax[R, B](v: R): B = intrinsic
  def shl[R](a: R, b: R): R = intrinsic
  def shr[R](a: R, b: R): R = intrinsic
  def ushr[R](a: R, b: R): R = intrinsic
  def cmpEq[R, M](a: R, b: R): M = intrinsic
  def cmpNe[R, M](a: R, b: R): M = intrinsic
  def cmpLt[R, M](a: R, b: R): M = intrinsic
  def cmpLe[R, M](a: R, b: R): M = intrinsic
  def cmpGt[R, M](a: R, b: R): M = intrinsic
  def cmpGe[R, M](a: R, b: R): M = intrinsic
  def select[M, R](mask: M, a: R, b: R): R = intrinsic
  def any[M](v: M): Boolean = intrinsic
  def all[M](v: M): Boolean = intrinsic
  def toBitMask[M, B](v: M): B = intrinsic
  def sqrt[R](v: R): R = intrinsic
  def fma[R](a: R, b: R, c: R): R = intrinsic
  def saturatingAdd[R](a: R, b: R): R = intrinsic
  def saturatingSub[R](a: R, b: R): R = intrinsic
  def swizzle[R, I](v: R, indices: I): R = intrinsic
  def reinterpret[R, S](v: R): S = intrinsic
  def convert[R, S](v: R): S = intrinsic
}
