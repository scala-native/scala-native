package scala.scalanative.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.runtime.Intrinsics._

/** Classes of arrays by component type.
 *
 *  The linker defines a class for each array type the program uses. Other array
 *  types get a copy of `ObjectArray`'s RTTI on first use, keeping its lineage
 *  and methods.
 */
object ArrayClasses {

  @inline def of(component: Class[_]): Class[_] =
    castRawPtrToObject(ArrayClassCache.of(component)).asInstanceOf[Class[_]]

  @noinline private[runtime] def lookup(
      component: Class[_],
      slot: Int
  ): RawPtr = {
    val cls = component.asInstanceOf[_Class[_]]
    val arrayClass: Class[_] =
      if (cls.isPrimitive()) primitiveArrayClass(cls)
      else if (is(cls, classOf[Object])) classOf[ObjectArray]
      else {
        val known = classes.get(component)
        if (known != null) known
        else {
          // null when the pool is full; computeIfAbsent then maps nothing
          val created = classes.computeIfAbsent(component, _ => create(cls))
          if (created == null) throw poolExhausted(cls)
          created
        }
      }
    // Release: readers load the class through this pointer (a dependent load,
    // ordered on every supported architecture), so they see it initialized
    val classPtr = castObjectToRawPtr(arrayClass)
    ffi.stdatomic.atomic_store_intptr(
      ArrayClassCache.entry(slot),
      classPtr,
      ffi.stdatomic.memory_order.memory_order_release
    )
    classPtr
  }

  @alwaysinline private[runtime] def dimensions(cls: _Class[_]): Int =
    if (cls.isArray())
      (cls.flags & _Class.Flags.ArrayDimensionsMask) >>>
        _Class.Flags.ArrayDimensionsShift
    else 0

  private[runtime] final val MaxDimensions = 255

  // RTTI size of ObjectArray, set with `classes`
  private var objectArrayClassSize: RawSize = _

  // Seeded with the linker's classes, from their sn_arrayclasses entries
  private lazy val classes: ConcurrentHashMap[Class[_], Class[_]] = {
    val map = new ConcurrentHashMap[Class[_], Class[_]]
    val ptrSize = _Class.PtrSize
    val entrySize = 2 * ptrSize // {RTTI, RTTI size}
    val section = StaticRoots.arrayClassesSection()
    val start = loadRawPtr(section)
    val end = loadRawPtr(elemRawPtr(section, castIntToRawSize(ptrSize)))
    val size = castRawPtrToLong(end) - castRawPtrToLong(start)
    var offset = 0L
    while (offset < size) {
      val entry = elemRawPtr(start, castLongToRawSize(offset))
      val rtti = loadRawPtr(entry)
      if (castRawPtrToLong(rtti) != 0L) {
        val cls = castRawPtrToObject(rtti).asInstanceOf[Class[_]]
        if (is(cls.asInstanceOf[_Class[_]], classOf[ObjectArray]))
          objectArrayClassSize = loadRawSize(
            elemRawPtr(entry, castIntToRawSize(ptrSize))
          )
        else map.put(cls.getComponentType(), cls)
      }
      offset += entrySize
    }
    map
  }

  @alwaysinline private def is(cls: _Class[_], other: Class[_]): Boolean =
    (cls: AnyRef) eq (other: AnyRef)

  private def primitiveArrayClass(component: _Class[_]): Class[_] =
    if (is(component, classOf[scala.Int])) classOf[IntArray]
    else if (is(component, classOf[scala.Long])) classOf[LongArray]
    else if (is(component, classOf[scala.Double])) classOf[DoubleArray]
    else if (is(component, classOf[scala.Float])) classOf[FloatArray]
    else if (is(component, classOf[scala.Byte])) classOf[ByteArray]
    else if (is(component, classOf[scala.Char])) classOf[CharArray]
    else if (is(component, classOf[scala.Short])) classOf[ShortArray]
    else if (is(component, classOf[scala.Boolean])) classOf[BooleanArray]
    else
      throw new IllegalArgumentException(
        "Cannot create an array of " + component.getName()
      )

  // Lists the array types created at runtime, to name in code instead
  @noinline private def poolExhausted(
      component: _Class[_]
  ): scala.scalanative.reflect.OutOfRuntimeClassSpaceError = {
    val pool = StaticRoots.runtimeClassPool()
    val used = castRawSizeToLong(StaticRoots.runtimeClassPoolUsed())
    val stride = (castRawSizeToLong(objectArrayClassSize) + 15L) & ~15L
    val message = new java.lang.StringBuilder
    append(message, "Cannot create the class of arrays of ")
    append(message, nameOf(component))
    append(message, ": the pool of array classes created at runtime (")
    message.append(castRawSizeToLong(StaticRoots.runtimeClassPoolSize()))
    append(message, " bytes) is full. Array types created at runtime:")
    var offset = 0L
    while (offset < used) {
      append(message, "\n  ")
      append(
        message,
        nameOf(castRawPtrToObject(elemRawPtr(pool, castLongToRawSize(offset))))
      )
      offset += stride
    }
    append(
      message,
      "\nMention these types in code, e.g. classOf[Array[T]], so that the " +
        "linker defines their classes."
    )
    new scala.scalanative.reflect.OutOfRuntimeClassSpaceError(message.toString)
  }

  // Out of line: inlined, each would add to the cold message code
  @noinline private def append(sb: java.lang.StringBuilder, s: String): Unit =
    sb.append(s)

  @noinline private def nameOf(cls: AnyRef): String =
    cls.asInstanceOf[Class[_]].getName()

  private def create(component: _Class[_]): Class[_] = {
    // The abstract runtime.Array has the array flag but no component type
    val ofArrays = component.getComponentType() != null
    val dims = if (ofArrays) dimensions(component) + 1 else 1
    if (dims > MaxDimensions)
      throw new IllegalArgumentException(
        "Cannot create an array type with more than " + MaxDimensions +
          " dimensions"
      )
    val template = classOf[ObjectArray].asInstanceOf[_Class[_]]
    val size = objectArrayClassSize
    val rawptr = StaticRoots.allocRuntimeClass(size)
    if (castRawPtrToLong(rawptr) == 0L) return null
    ffi.memcpy(rawptr, castObjectToRawPtr(template), size)
    val cls = castRawPtrToObject(rawptr).asInstanceOf[_Class[_]]
    // The lock word is an Int; in a compact header it shares the class word
    if (isMultithreadingEnabled)
      storeInt(elemRawPtr(rawptr, MemoryLayout.Rtti.LockWordOffset), 0)
    cls.flags = (template.flags & ~_Class.Flags.ArrayDimensionsMask) |
      (dims << _Class.Flags.ArrayDimensionsShift)
    cls.refFieldOffsets = castObjectToRawPtr(component)
    cls.name =
      if (ofArrays) "[" + component.getName()
      else "[L" + component.getName() + ";"
    cls.asInstanceOf[Class[_]]
  }
}

/** Called by compiled type tests against arrays, for classes created at
 *  runtime. Has no fields, so calls need no module load.
 */
object ArrayTypeTests {
  def isSubclass(cls: Class[_], arrayClass: Class[_]): Boolean =
    _Class.arrayIs(
      cls.asInstanceOf[_Class[_]],
      arrayClass.asInstanceOf[_Class[_]]
    )
}

/** Fast path of `ArrayClasses.of`: a racy direct-mapped cache in static
 *  storage, entries validated by their component and published with a release
 *  store. Has no fields, so calls need no module load; classes stay raw
 *  pointers, with no casts.
 */
object ArrayClassCache {
  // Keep in sync with ARRAY_CLASS_CACHE_SIZE in staticRoots.c
  private final val Size = 256

  /** The RTTI of the class of arrays of `component`. */
  @alwaysinline def of(component: Class[_]): RawPtr = {
    val cls = castObjectToRawPtr(component)
    val address = castRawPtrToLong(cls)
    val slot = ((address ^ (address >>> 12)) >>> 4).toInt & (Size - 1)
    val cached = loadRawPtr(entry(slot))
    if (castRawPtrToLong(cached) != 0L &&
        castRawPtrToLong(_Class.rawComponentType(cached)) == address) cached
    else ArrayClasses.lookup(component, slot)
  }

  @alwaysinline private[runtime] def entry(slot: Int): RawPtr =
    elemRawPtr(
      StaticRoots.arrayClassCache,
      castIntToRawSize(slot * _Class.PtrSize)
    )
}
