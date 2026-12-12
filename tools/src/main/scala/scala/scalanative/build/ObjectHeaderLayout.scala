package scala.scalanative.build

/** The layout of the header of objects. It is chosen by the toolchain, it is
 *  not a setting of the build: programs behave the same with each, only their
 *  performance differs. 64-bit targets use [[CompactClassReference]], unless
 *  the program has more class metadata than a class reference can address;
 *  32-bit targets use [[Legacy]].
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

  val values: Seq[ObjectHeaderLayout] = Seq(Legacy, CompactClassReference)

  /** Overrides the layout chosen by the toolchain. Used to compare the layouts
   *  while they are developed, not a supported setting.
   */
  final val OverrideEnv = "SCALANATIVE_OBJECT_HEADER"

  def default: ObjectHeaderLayout =
    sys.env.get(OverrideEnv).filter(_.nonEmpty) match {
      case Some(name) => apply(name)
      case None       => CompactClassReference
    }

  def apply(name: String): ObjectHeaderLayout =
    values.find(_.name == name.trim.toLowerCase).getOrElse {
      throw new IllegalArgumentException(
        s"Unknown object header layout '$name', expected one of: " +
          values.map(_.name).mkString(", ")
      )
    }
}
