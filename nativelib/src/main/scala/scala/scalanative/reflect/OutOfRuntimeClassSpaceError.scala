package scala.scalanative.reflect

/** Thrown when there is no space left for classes created at runtime, such as
 *  classes of array types unknown to the linker. Naming the array type in code,
 *  e.g. `classOf[Array[T]]`, makes the linker define its class.
 */
final class OutOfRuntimeClassSpaceError private[scalanative] (message: String)
    extends OutOfMemoryError(message)
