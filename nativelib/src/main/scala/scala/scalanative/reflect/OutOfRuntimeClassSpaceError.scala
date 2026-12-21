package scala.scalanative.reflect

/** Thrown when the space for classes created at runtime is full, e.g. for the
 *  class of an array type the linker did not define.
 *
 *  Naming the array type in code, e.g. with `classOf[Array[T]]`, makes the
 *  linker define its class.
 */
final class OutOfRuntimeClassSpaceError private[scalanative] (message: String)
    extends OutOfMemoryError(message)
