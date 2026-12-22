package scala.scalanative.cli.utils

private[cli] object LinktimePropertyParser {

  /** Splits `key=value` at the first `=`, throws on a missing key. */
  def parse(property: String): (String, String) = {
    val separator = property.indexOf('=')
    if (separator <= 0)
      throw new IllegalArgumentException(
        s"""|Link-time resolved properties must be of pattern keystring=boolean
            |\"${property}\" is incorrect.""".stripMargin
      )
    property.substring(0, separator) -> property.substring(separator + 1)
  }
}
