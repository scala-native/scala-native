package scala.scalanative.runtime

import scala.scalanative.unsafe._

@extern
private[runtime] object StaticRoots {
  // Address of the cache of ArrayClasses, entries published with release
  @name("scalanative_array_class_cache")
  var arrayClassCache: RawPtr = extern

  // A class, a string literal or a constant module: never collected
  @name("scalanative_is_static_object")
  def isStaticObject(obj: RawPtr): CBool = extern

  // From a fixed pool in static storage, never freed; null when it is full
  @blocking
  @name("scalanative_alloc_runtime_class")
  def allocRuntimeClass(size: RawSize): RawPtr = extern

  @name("scalanative_runtime_class_pool_size")
  def runtimeClassPoolSize(): RawSize = extern

  // Start of the pool and bytes taken; classes in order of creation, each
  // aligned to 16 bytes
  @name("scalanative_runtime_class_pool")
  def runtimeClassPool(): RawPtr = extern

  @name("scalanative_runtime_class_pool_used")
  def runtimeClassPoolUsed(): RawSize = extern

  // {RTTI, RTTI size} of ObjectArray and the linker's classes of arrays of
  // references
  @name("scalanative_static_arrayclasses_section")
  def arrayClassesSection(): RawPtr = extern

  // Pointers to the RTTI of every class and trait
  @name("scalanative_static_classlist_section")
  def classListSection(): RawPtr = extern

  // Pointers to the string literals, listed only if String.intern is reachable
  @name("scalanative_static_stringlist_section")
  def stringListSection(): RawPtr = extern
}
