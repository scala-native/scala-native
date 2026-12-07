package scala.scalanative
package nir

import scala.util.hashing.MurmurHash3

final case class Local(id: Long) extends AnyVal {
  final def show: String = nir.Show(this)
}

/** Hashes of the NIR nodes whose first field is a Local, computed without
 *  boxing it: the synthetic case class hashCode reaches every field through
 *  `productElement`, which returns the Local as an object. These nodes are
 *  hashed in bulk (the incremental codegen hashes every definition on each
 *  link), so that box was one of the linker's most allocated objects.
 *
 *  Every field is mixed in: the incremental codegen relies on these hashes to
 *  tell that a definition changed.
 */
private[nir] object LocalHash {
  def apply(id: Local, a: Any): Int = {
    var h =
      MurmurHash3.mix(MurmurHash3.productSeed, java.lang.Long.hashCode(id.id))
    h = MurmurHash3.mix(h, a.##)
    MurmurHash3.finalizeHash(h, 2)
  }

  def apply(id: Local, a: Any, b: Any): Int = {
    var h =
      MurmurHash3.mix(MurmurHash3.productSeed, java.lang.Long.hashCode(id.id))
    h = MurmurHash3.mix(h, a.##)
    h = MurmurHash3.mix(h, b.##)
    MurmurHash3.finalizeHash(h, 3)
  }
}
