package scala.scalanative.runtime

import scala.scalanative.unsafe._

@extern
private[runtime] object StaticRoots {
  // A class, a string literal or a constant module: never collected
  @name("scalanative_is_static_object")
  def isStaticObject(obj: RawPtr): CBool = extern

  // Pointers to the RTTI of every class and trait
  @name("scalanative_static_classlist_section")
  def classListSection(): RawPtr = extern

  // Pointers to the string literals, listed only if String.intern is reachable
  @name("scalanative_static_stringlist_section")
  def stringListSection(): RawPtr = extern
}
