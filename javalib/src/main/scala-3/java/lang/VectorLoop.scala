package java.lang

import scala.scalanative.simd.Simd

/** Runs loops over blocks of 64 bytes, a vector each. In Scala 2 it does not
 *  look for registers larger than every CPU of the target has.
 */
private[java] object VectorLoop {

  /** Result of the loop, compiled for registers of each size that the CPU may
   *  have. A block takes 4 registers of 128 bits, 2 of 256 or one of 512.
   */
  inline def run(inline loop: scala.Long): scala.Long =
    Simd.best[scala.Byte](_ => loop)
}
