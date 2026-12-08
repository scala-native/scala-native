package scala.scalanative.build

import java.nio.file.Path
import java.util.regex.Pattern

import scala.scalanative.build.IO.RichString

/** A Bazel `--per_file_copt` style rule, see `docs/user/native.md`. */
private[build] final case class PerFileOptions(
    rule: String,
    includes: Seq[Pattern],
    excludes: Seq[Pattern],
    options: Seq[String]
) {
  def matches(relativePath: String): Boolean = {
    def any(patterns: Seq[Pattern]) =
      patterns.exists(_.matcher(relativePath).matches())
    any(includes) && !any(excludes)
  }
}

private[build] object PerFileOptions {

  /** Parses rules separated by `;`. */
  def parseAll(rules: String): Seq[PerFileOptions] =
    rules.split(';').map(_.trim).filter(_.nonEmpty).map(parse).toSeq

  private[build] def parse(rule: String): PerFileOptions = {
    val at = rule.indexOf('@')
    if (at < 0)
      throw new BuildException(
        s"Invalid per-file options '$rule': expected patterns@options"
      )
    val (excludes, includes) =
      splitList(rule.substring(0, at)).partition(_.startsWith("-"))
    val options = splitList(rule.substring(at + 1))
    if (includes.isEmpty || options.isEmpty)
      throw new BuildException(
        s"Invalid per-file options '$rule': no pattern or no options"
      )
    PerFileOptions(
      rule,
      includes.map(Pattern.compile),
      excludes.map(p => Pattern.compile(p.substring(1))),
      options
    )
  }

  /** Splits on `,` except where escaped as `\,`, as Bazel does. */
  private def splitList(value: String): Seq[String] = {
    // No regex lookbehind: the native regex engine lacks it
    val items = Seq.newBuilder[String]
    val item = new StringBuilder
    def add(): Unit = {
      val trimmed = item.toString.trim
      if (trimmed.nonEmpty) items += trimmed.replace("\\,", ",")
      item.clear()
    }
    for (i <- 0 until value.length) {
      val c = value.charAt(i)
      if (c == ',' && (i == 0 || value.charAt(i - 1) != '\\')) add()
      else item += c
    }
    add()
    items.result()
  }

  /** Options of the rules matching `file`, relative to `root`, in order. */
  def optionsFor(
      rules: Seq[PerFileOptions],
      root: Path,
      file: Path
  ): Seq[String] =
    if (rules.isEmpty) Nil
    else {
      val relativePath = root.relativize(file).toString.norm
      rules.filter(_.matches(relativePath)).flatMap(_.options)
    }
}
