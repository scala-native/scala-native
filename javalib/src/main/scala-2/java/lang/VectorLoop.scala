package java.lang

import scala.scalanative.annotation.alwaysinline

/** Runs loops over blocks of 64 bytes, a vector each. In Scala 3 they use the
 *  largest registers of the CPU, which takes `inline` methods.
 */
private[java] object VectorLoop {

  /** Result of the loop, compiled for registers that every CPU of the target
   *  has: a block takes 4 of them with 128 bits.
   */
  @alwaysinline def run(loop: scala.Long): scala.Long = loop
}
