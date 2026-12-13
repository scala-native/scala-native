package scala.scalanative.build

/** The layout of the header of objects. It is chosen by the toolchain, see
 *  [[Config.objectHeaderLayout]], and cannot be set: programs behave the same
 *  with each, only their performance differs. 64-bit targets use
 *  [[CompactClassReference]], unless the program does not allow it, as when it
 *  has more class metadata than a class reference can address, then the build
 *  falls back to [[Legacy]]; 32-bit targets always use [[Legacy]].
 */
private[scalanative] sealed abstract class ObjectHeaderLayout(
    val name: String
) {
  override def toString: String = name
}

private[scalanative] object ObjectHeaderLayout {

  /** A pointer to the class followed, in multithreaded programs, by a lock
   *  word. The only layout of 32-bit platforms.
   */
  case object Legacy extends ObjectHeaderLayout("legacy")

  /** The class is named by a 32-bit class reference in the higher half of a
   *  64-bit word, the other half is reserved. In multithreaded programs it is
   *  followed by a lock word. Objects have the same size as with [[Legacy]].
   */
  case object CompactClassReference
      extends ObjectHeaderLayout("compact-class-reference")
}
