package java.lang.ref

/** Reuse of weak references without a queue, for Immix and Commix only: their
 *  collectors read the referent field on every mark.
 */
private[java] object WeakReferents {
  def set[T](ref: WeakReference[T], referent: T): Unit =
    ref._gc_modified_referent = referent
}
