package scala.scalanative.build

import java.util.Locale

/** Boolean values of settings, environment variables and system properties. */
private[scalanative] object BooleanOption {

  /** Parses 1, 0, true or false, ignoring case and surrounding spaces. */
  def tryParse(value: String): Either[String, Boolean] =
    value.trim.toLowerCase(Locale.ROOT) match {
      case "1" | "true"  => Right(true)
      case "0" | "false" => Right(false)
      case _             => Left(s"'$value' is not 1, 0, true or false")
    }

  /** Like [[tryParse]], throwing `IllegalArgumentException` if invalid. */
  def parse(value: String): Boolean =
    tryParse(value).fold(
      msg => throw new IllegalArgumentException(msg),
      identity
    )
}
