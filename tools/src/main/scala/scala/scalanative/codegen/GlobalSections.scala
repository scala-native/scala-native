package scala.scalanative.codegen

import scala.collection.concurrent.TrieMap

import scala.scalanative.{build, nir}

/** Storage assigned explicitly when codegen creates a static object. */
private[codegen] object GlobalSections {

  /** A constant's section; a string literal also has its merged symbol. */
  final case class Constant(section: Section, literalSymbol: Option[String])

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
  // {RTTI, RTTI size} of ObjectArray and every linker class of an array of
  // references
  val ArrayClasses = Section(
    name = "sn_arrayclasses",
    machOName = "__sn_arrclasses",
    coffName = ".snarr",
    used = true, // runtime.ArrayClasses iterates this section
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
  private val constants = TrieMap.empty[nir.Val, GlobalSections.Constant]

  def define(section: Section, definition: nir.Defn.Var): nir.Defn.Var = {
    globals.put(definition.name, section)
    definition
  }

  def constant(section: Section, value: nir.Val): nir.Val.Const = {
    constants.put(value, GlobalSections.Constant(section, None))
    nir.Val.Const(value)
  }

  /** A string literal: one instance per content in the whole program, merged
   *  across modules by its symbol.
   */
  def stringLiteral(content: String, value: nir.Val): nir.Val.Const = {
    constants.getOrElseUpdate(
      value,
      GlobalSections.Constant(
        GlobalSections.Strings,
        Some(StableHash.stringLiteralSymbol(content))
      )
    )
    nir.Val.Const(value)
  }

  def forGlobal(name: nir.Global): Option[Section] = globals.get(name)
  def forConstant(value: nir.Val): Option[GlobalSections.Constant] =
    constants.get(value)
}
