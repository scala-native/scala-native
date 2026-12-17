package scala.scalanative
package nir

import scala.collection.mutable
import scala.util.hashing.MurmurHash3

final case class Local(id: Long) extends AnyVal {
  final def show: String = nir.Show(this)
}

/** A mutable map keyed by [[Local]] that stores the raw id, so that neither
 *  inserts nor lookups box the Local (a `mutable.Map[Local, V]` boxes it on
 *  every call, as it does any value class used as a type argument).
 */
private[scalanative] final class LocalMap[V](
    val underlying: mutable.LongMap[V]
) extends AnyVal {

  /** False for [[LocalMap.unallocated]], which no other method accepts. */
  def isAllocated: Boolean = underlying ne null

  def apply(local: Local): V = underlying(local.id)
  def get(local: Local): Option[V] = underlying.get(local.id)

  /** Unlike `get`, allocates nothing. For reference values only: a missing
   *  primitive would read as zero.
   */
  def getOrNull(local: Local): V =
    underlying.getOrNull(local.id).asInstanceOf[V]
  def contains(local: Local): Boolean = underlying.contains(local.id)
  def update(local: Local, value: V): Unit = underlying.update(local.id, value)
  def getOrElseUpdate(local: Local, value: => V): V =
    underlying.getOrElseUpdate(local.id, value)
  def size: Int = underlying.size
  def foreachValue[U](f: V => U): Unit = underlying.foreachValue(f)
}

private[scalanative] object LocalMap {
  def empty[V]: LocalMap[V] = new LocalMap(mutable.LongMap.empty[V])

  /** A placeholder for a map created only when first needed, as a value class
   *  can't be null: check `isAllocated` before using it.
   */
  def unallocated[V]: LocalMap[V] = new LocalMap[V](null)

  /** An empty map with room for about `initialBufferSize / 2` entries before it
   *  grows (the default is 16, the minimum 8).
   */
  def withInitialSize[V](initialBufferSize: Int): LocalMap[V] =
    new LocalMap(new mutable.LongMap[V](initialBufferSize))
}

/** Hashes of the NIR nodes whose first field is a Local, computed without
 *  boxing it: the synthetic case class hashCode reaches every field through
 *  `productElement`, which returns the Local as an object. These nodes are
 *  hashed in bulk (the incremental codegen hashes every definition on each
 *  link), so that box was one of the linker's most allocated objects.
 *
 *  The hash has the shape of the synthetic one: the hash of the class name (its
 *  `productPrefix`), then every field, finalized with the arity. Every field is
 *  mixed in, since the incremental codegen relies on these hashes to tell that
 *  a definition changed.
 */
private[nir] object LocalHash {
  // The productPrefix hashes of the classes using LocalHash
  val LabelPrefix: Int = "Label".hashCode
  val LetPrefix: Int = "Let".hashCode
  val LocalPrefix: Int = "Local".hashCode

  def apply(prefix: Int, id: Local, a: Any): Int = {
    var h = MurmurHash3.mix(MurmurHash3.productSeed, prefix)
    h = MurmurHash3.mix(h, java.lang.Long.hashCode(id.id))
    h = MurmurHash3.mix(h, a.##)
    MurmurHash3.finalizeHash(h, 2)
  }

  def apply(prefix: Int, id: Local, a: Any, b: Any): Int = {
    var h = MurmurHash3.mix(MurmurHash3.productSeed, prefix)
    h = MurmurHash3.mix(h, java.lang.Long.hashCode(id.id))
    h = MurmurHash3.mix(h, a.##)
    h = MurmurHash3.mix(h, b.##)
    MurmurHash3.finalizeHash(h, 3)
  }
}
