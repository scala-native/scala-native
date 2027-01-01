package scala.scalanative
package build

/** Decides what to embed when multiple classpath entries contain a resource
 *  with the same path.
 *
 *  @param name
 *    the name of the [[ResourceMergeStrategy]]
 */
sealed abstract class ResourceMergeStrategy private (val name: String) {

  /** The name of the [[ResourceMergeStrategy]] object */
  override def toString: String = name
}

object ResourceMergeStrategy {

  /** Pairs of a glob pattern and the strategy for the resources it matches. The
   *  first matching rule is used.
   */
  type Rules = Seq[(String, ResourceMergeStrategy)]

  private[scalanative] case object KeepAll
      extends ResourceMergeStrategy("keep-all")
  private[scalanative] case object First extends ResourceMergeStrategy("first")
  private[scalanative] case object Last extends ResourceMergeStrategy("last")
  private[scalanative] case object Concat
      extends ResourceMergeStrategy("concat")
  private[scalanative] case object Deduplicate
      extends ResourceMergeStrategy("deduplicate")

  private[scalanative] val values: Seq[ResourceMergeStrategy] =
    Seq(KeepAll, First, Last, Concat, Deduplicate)

  /** Embed every copy, like the JVM: `getResources` returns all of them,
   *  `getResource` and `getResourceAsStream` use the first on the classpath.
   */
  def keepAll: ResourceMergeStrategy = KeepAll

  /** Embed only the first copy on the classpath. */
  def first: ResourceMergeStrategy = First

  /** Embed only the last copy on the classpath. */
  def last: ResourceMergeStrategy = Last

  /** Embed a single resource with the content of all copies, in classpath
   *  order. Each copy starts on a new line.
   */
  def concat: ResourceMergeStrategy = Concat

  /** Embed a single copy, fail the build if their contents differ. */
  def deduplicate: ResourceMergeStrategy = Deduplicate

  /** Default strategy, [[#keepAll]]. */
  def default: ResourceMergeStrategy = KeepAll

  /** Get the [[ResourceMergeStrategy]] with the given name. */
  def apply(name: String): ResourceMergeStrategy =
    values
      .find(_.name == name.toLowerCase)
      .getOrElse(
        throw new IllegalArgumentException(
          s"Unknown resource merge strategy: '$name', expected one of: ${values.mkString(", ")}"
        )
      )
}
