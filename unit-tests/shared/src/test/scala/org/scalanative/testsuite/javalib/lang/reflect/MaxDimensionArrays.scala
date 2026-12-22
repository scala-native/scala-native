package org.scalanative.testsuite.javalib.lang.reflect

import scala.runtime.BoxedUnit

/** Arrays with the maximal number of dimensions. Naming their types makes the
 *  linker define all their classes, which would not fit in the pool of classes
 *  created at runtime.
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
