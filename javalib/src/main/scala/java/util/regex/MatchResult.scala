package java.util.regex

import java.util.{Map, Objects}

trait MatchResult {
  def groupCount(): Int

  def start(): Int
  def end(): Int
  def group(): String

  def start(group: Int): Int
  def end(group: Int): Int
  def group(group: Int): String

  // Since: Java 20
  def start(name: String): Int = start(groupNumber(name))

  // Since: Java 20
  def end(name: String): Int = end(groupNumber(name))

  // Since: Java 20
  def group(name: String): String = group(groupNumber(name))

  // Since: Java 20
  def namedGroups(): Map[String, Integer] =
    throw new UnsupportedOperationException("namedGroups()")

  // Since: Java 20
  def hasMatch(): Boolean =
    throw new UnsupportedOperationException("hasMatch()")

  private def groupNumber(name: String): Int = {
    Objects.requireNonNull(name, "Group name")
    val number = namedGroups().get(name)
    if (number == null)
      throw new IllegalArgumentException(s"No group with name <$name>")
    number.intValue()
  }
}
