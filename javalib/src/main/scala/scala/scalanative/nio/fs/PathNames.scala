package scala.scalanative.nio.fs

/** Operations on the names of a path shared by the Unix and Windows paths. */
private[fs] object PathNames {

  /** Names without redundant ones, `..` can't leave the root. A name before
   *  `..` is removed if `canRemove` accepts the reversed names up to it.
   */
  def normalize(
      names: Seq[String],
      rooted: Boolean,
      canRemove: List[String] => Boolean = _ => true
  ): List[String] =
    names
      .foldLeft(List.empty[String]) {
        case (acc, "" | ".")                                              => acc
        case (acc, "..") if acc.isEmpty && rooted                         => acc
        case (acc @ head :: tail, "..") if head != ".." && canRemove(acc) =>
          tail
        case (acc, name) => name :: acc
      }
      .reverse

  /** Names leading from `base` to `target`, both normalized. */
  def relativize(base: List[String], target: List[String])(
      same: (String, String) => Boolean
  ): Option[List[String]] = {
    val common = base.zip(target).takeWhile(p => same(p._1, p._2)).size
    val up = base.drop(common)
    if (up.contains("..")) None
    else Some(up.map(_ => "..") ::: target.drop(common))
  }
}
