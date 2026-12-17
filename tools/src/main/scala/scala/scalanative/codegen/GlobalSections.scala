package scala.scalanative.codegen

import scala.collection.concurrent.TrieMap

import scala.scalanative.{build, nir}

/** Storage assigned explicitly when codegen creates a static object. */
private[codegen] object GlobalSections {
  final case class Section(
      name: String,
      machOName: String,
      coffName: String,
      used: Boolean = false,
      // Entries are only reached through the section, never by name: keeps
      // them out of the symbol table
      anonymous: Boolean = false
  ) {
    require(
      machOName.length <= 16,
      s"Mach-O section name must not exceed 16 characters: '$machOName'"
    )

    def llvmName(config: build.Config): String =
      if (config.targetsApple) s"__DATA,$machOName"
      else if (config.targetsWindows) s"$coffName$$M"
      else name
  }

  val Strings = Section(
    name = "sn_strings",
    machOName = "__sn_strings",
    coffName = ".snstr"
  )
  val ClassInfo = Section(
    name = "sn_classinfo",
    machOName = "__sn_classinfo",
    coffName = ".sncls"
  )
  // A pointer to the RTTI of every class and trait
  val ClassList = Section(
    name = "sn_classlist",
    machOName = "__sn_classlist",
    coffName = ".sncll",
    used = true, // Class.forName iterates this section
    anonymous = true
  )
  // A pointer to every string literal, read by String.intern
  val StringList = Section(
    name = "sn_stringlist",
    machOName = "__sn_strlist",
    coffName = ".snstl",
    used = true,
    anonymous = true
  )
  val GlobalObjects = Section(
    name = "sn_global_objects",
    machOName = "__sn_globals",
    coffName = ".snglob"
  )
}

private[codegen] final class GlobalSections {
  import GlobalSections.Section

  private val globals = TrieMap.empty[nir.Global, Section]
  private val constants = TrieMap.empty[nir.Val, Section]
  private val literalSymbols = TrieMap.empty[nir.Val, String]

  def define(section: Section, definition: nir.Defn.Var): nir.Defn.Var = {
    globals.put(definition.name, section)
    definition
  }

  def constant(section: Section, value: nir.Val): nir.Val.Const = {
    constants.put(value, section)
    nir.Val.Const(value)
  }

  /** A string literal: one instance per content in the whole program, merged
   *  across modules by its symbol.
   */
  def stringLiteral(content: String, value: nir.Val): nir.Val.Const = {
    literalSymbols.put(value, StringLiterals.symbol(content))
    constant(GlobalSections.Strings, value)
  }

  def forGlobal(name: nir.Global): Option[Section] = globals.get(name)
  def literalSymbol(value: nir.Val): Option[String] = literalSymbols.get(value)
  def forConstant(value: nir.Val): Option[Section] = constants.get(value)
}

private[codegen] object StringLiterals {

  /** Derived from the content: a collision would merge distinct literals. */
  def symbol(content: String): String = {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    content.foreach { c =>
      digest.update((c >> 8).toByte); digest.update(c.toByte)
    }
    val hash = digest.digest().iterator.take(16).map(b => f"${b & 0xff}%02x")
    s"__sn_str.${content.length}.${hash.mkString}"
  }
}
