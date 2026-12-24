package scala.scalanative
package nir

/** What memory a load or store accesses.
 *
 *  Code generators use it to tell which accesses cannot overlap. Only `Raw`
 *  accesses may read or write a location through a type other than the one it
 *  was declared with. Only lowering sets the other kinds, and they are not
 *  serialized: a load or store read from a NIR file is always `Raw`.
 */
sealed abstract class MemoryAccess {

  /** A textual representation of `this`. */
  final def show: String = nir.Show(this)

}

object MemoryAccess {

  /** Any memory, through any type: pointers, C structs, unsafe accesses. */
  case object Raw extends MemoryAccess

  /** A field of an object, through the type of the field. */
  case object Field extends MemoryAccess

  /** An element of an array, through the element type of the array. */
  case object ArrayElement extends MemoryAccess

  /** The length of an array, written only when the array is allocated. */
  case object ArrayLength extends MemoryAccess

}
