package org.scalanative.testsuite.javalib.lang.reflect

import scala.runtime.BoxedUnit

/** Dummy arrays with the maximal number of dimensions. Allocating them in code
 *  makes the linker define their classes, and those of the arrays with fewer
 *  dimensions, which otherwise would be created at runtime.
 */
object MaxDimensionArrays {
  // format: off
  type D10[T] = Array[Array[Array[Array[Array[Array[Array[Array[Array[Array[T]]]]]]]]]]
  type D50[T] = D10[D10[D10[D10[D10[T]]]]]
  type D250[T] = D50[D50[D50[D50[D50[T]]]]]
  type D255[T] = Array[Array[Array[Array[Array[D250[T]]]]]]
  // format: on

  val all: List[AnyRef] = List[AnyRef](
    new D255[Int](0),
    new D255[Char](0),
    new D255[Long](0),
    new D255[Boolean](0),
    new D255[BoxedUnit](0),
    new D255[Object](0),
    new D255[String](0),
    new D255[java.lang.Integer](0),
    new D255[java.lang.Long](0)
  )
}
