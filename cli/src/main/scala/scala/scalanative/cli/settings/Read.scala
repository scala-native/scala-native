package scala.scalanative.cli.settings

/** Converts the text of a setting value, throws on invalid input. */
trait Read[T] {
  def apply(value: String): T
}

object Read {
  def apply[T](f: String => T): Read[T] = new Read[T] {
    def apply(value: String): T = f(value)
  }

  /** Accepts one of the given names. */
  def choice[T](choices: (String, T)*): Read[T] = {
    val byName = choices.toMap
    Read(v => byName.getOrElse(v, throw new IllegalArgumentException(v)))
  }

  implicit val string: Read[String] = Read(identity)

  implicit val boolean: Read[Boolean] = Read { v =>
    v.toLowerCase match {
      case "true" | "yes" | "1" => true
      case "false" | "no" | "0" => false
      case _                    =>
        throw new IllegalArgumentException(s"'$v' is not a boolean.")
    }
  }

  implicit val int: Read[Int] = Read { v =>
    val (digits, radix) = withRadix(v)
    Integer.parseInt(digits, radix)
  }

  implicit val long: Read[Long] = Read { v =>
    val (digits, radix) = withRadix(v)
    java.lang.Long.parseLong(digits, radix)
  }

  implicit val double: Read[Double] = Read(_.toDouble)

  private def withRadix(v: String): (String, Int) = {
    val lower = v.toLowerCase
    if (lower.startsWith("0x")) (lower.substring(2), 16) else (lower, 10)
  }
}
