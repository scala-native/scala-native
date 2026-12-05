package scala.scalanative.build

import java.util.regex.Pattern

/** Compile options for the sources matching a rule, as in Bazel's
 *  `--per_file_copt`: `[-]regex[,[-]regex]...@option[,option]...`.
 *
 *  A source matches if its path, relative to the library's `scala-native`
 *  directory and with `/` separators, fully matches an included regex and no
 *  excluded one (prefixed with `-`). Options of all matching rules are added
 *  after the other compile options, in rule order.
 */
private[build] final case class PerFileOptions(
    includes: Seq[Pattern],
    excludes: Seq[Pattern],
    options: Seq[String]
) {
  def matches(relativePath: String): Boolean = {
    def any(patterns: Seq[Pattern]) =
      patterns.exists(_.matcher(relativePath).matches())
    any(includes) && !any(excludes)
  }

  override def toString(): String =
    (includes.map(_.pattern) ++ excludes.map("-" + _.pattern))
      .mkString("", ",", options.mkString("@", ",", ""))
}

private[build] object PerFileOptions {

  /** Parses rules separated by `;`. */
  def parseAll(rules: String): Seq[PerFileOptions] =
    rules.split(';').map(_.trim).filter(_.nonEmpty).map(parse).toSeq

  def parse(rule: String): PerFileOptions = {
    val at = rule.indexOf('@')
    if (at < 0)
      throw new BuildException(
        s"Invalid per-file options '$rule': expected patterns@options"
      )
    def split(s: String) = s.split(',').map(_.trim).filter(_.nonEmpty).toSeq
    val (excludes, includes) = split(rule.substring(0, at)).partition {
      _.startsWith("-")
    }
    val options = split(rule.substring(at + 1))
    if (includes.isEmpty || options.isEmpty)
      throw new BuildException(
        s"Invalid per-file options '$rule': no pattern or no options"
      )
    PerFileOptions(
      includes.map(Pattern.compile),
      excludes.map(p => Pattern.compile(p.substring(1))),
      options
    )
  }

  /** Options of the rules matching `relativePath`, in rule order. */
  def optionsFor(
      rules: Seq[PerFileOptions],
      relativePath: String
  ): Seq[String] =
    rules.filter(_.matches(relativePath)).flatMap(_.options)
}
