package scala.scalanative.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.runtime.Intrinsics._

/** Finds the class of arrays of a component type. Array types without a class
 *  from the linker get one on first use: a copy of `ObjectArray`'s RTTI. See
 *  docs/contrib/runtime-type-information.md.
 */
object ArrayClasses {

  @inline def of(component: Class[_]): Class[_] =
    castRawPtrToObject(ArrayClassCache.of(component)).asInstanceOf[Class[_]]

  /** The class of arrays with `dims` more dimensions than `component`. */
  @inline def of(component: Class[_], dims: Int): Class[_] = {
    var cls = component
    var level = 0
    while (level < dims) {
      cls = of(cls)
      level += 1
    }
    cls
  }

  /** Throws if arrays with `added` more dimensions than `component` cannot
   *  exist.
   */
  @inline def checkDimensions(component: Class[_], added: Int): Unit =
    if (dimensions(component.asInstanceOf[_Class[_]]) + added > MaxDimensions)
      throw tooManyDimensions()

  @noinline private def tooManyDimensions(): IllegalArgumentException =
    new IllegalArgumentException(
      "Cannot create an array type with more than " + MaxDimensions +
        " dimensions"
    )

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
          // create returns null when the pool is full, then nothing is stored
          val created = classes.computeIfAbsent(component, _ => create(cls))
          if (created == null) throw poolExhausted(cls)
          created
        }
      }
    // Pairs with the acquire load in ArrayClassCache.of: threads that read the
    // class from the cache see it initialized
    val classPtr = castObjectToRawPtr(arrayClass)
    ffi.stdatomic.atomic_store_intptr(
      ArrayClassCache.entry(slot),
      classPtr,
      ffi.stdatomic.memory_order.memory_order_release
    )
    classPtr
  }

  private def dimensions(cls: _Class[_]): Int =
    if (!cls.isArray()) 0
    else
      (cls.flags & _Class.Flags.ArrayDimensionsMask) >>>
        _Class.Flags.ArrayDimensionsShift

  private[runtime] final val MaxDimensions = 255

  // RTTI size of ObjectArray, set when `classes` is initialized
  private var objectArrayClassSize: RawSize = _

  // Starts with the classes defined by the linker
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

  // The message lists the array types created at runtime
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
      val rtti = elemRawPtr(pool, castLongToRawSize(offset))
      if (isInitialized(rtti)) {
        append(message, "\n  ")
        append(message, nameOf(castRawPtrToObject(rtti)))
      }
      offset += stride
    }
    append(
      message,
      "\nMention these types in code, e.g. classOf[Array[T]], so that the " +
        "linker defines their classes."
    )
    new scala.scalanative.reflect.OutOfRuntimeClassSpaceError(message.toString)
  }

  // Other threads can still be in `create`, which sets the component last
  private def isInitialized(rtti: RawPtr): Boolean =
    castRawPtrToLong(
      ffi.stdatomic.atomic_load_intptr(
        _Class.componentTypeField(rtti),
        ffi.stdatomic.memory_order.memory_order_acquire
      )
    ) != 0L

  // Not inlined, to keep the code of the error message small
  @noinline private def append(sb: java.lang.StringBuilder, s: String): Unit =
    sb.append(s)

  @noinline private def nameOf(cls: AnyRef): String =
    cls.asInstanceOf[Class[_]].getName()

  // The component of `to` stays null, see isInitialized
  private def copyExceptComponent(
      from: RawPtr,
      to: RawPtr,
      size: RawSize
  ): Unit = {
    val before = castRawPtrToLong(_Class.componentTypeField(from)) -
      castRawPtrToLong(from)
    val after = before + _Class.PtrSize
    ffi.memcpy(to, from, castLongToRawSize(before))
    ffi.memcpy(
      elemRawPtr(to, castLongToRawSize(after)),
      elemRawPtr(from, castLongToRawSize(after)),
      castLongToRawSize(castRawSizeToLong(size) - after)
    )
  }

  private def create(component: _Class[_]): Class[_] = {
    checkDimensions(component, 1)
    val dims = dimensions(component) + 1
    // Before the space is reserved, as it can throw OutOfMemoryError
    val name =
      if (dims > 1) "[" + component.getName()
      else "[L" + component.getName() + ";"
    val template = classOf[ObjectArray].asInstanceOf[_Class[_]]
    val size = objectArrayClassSize
    val rawptr = StaticRoots.allocRuntimeClass(size)
    if (castRawPtrToLong(rawptr) == 0L) return null
    copyExceptComponent(castObjectToRawPtr(template), rawptr, size)
    val cls = castRawPtrToObject(rawptr).asInstanceOf[_Class[_]]
    // The copy starts unlocked. Only the Int lock word is cleared: in a
    // compact header it shares a word with the class.
    if (isMultithreadingEnabled)
      storeInt(elemRawPtr(rawptr, MemoryLayout.Rtti.LockWordOffset), 0)
    cls.flags = (template.flags & ~_Class.Flags.ArrayDimensionsMask) |
      (dims << _Class.Flags.ArrayDimensionsShift)
    cls.name = name
    // Last, see isInitialized
    ffi.stdatomic.atomic_store_intptr(
      _Class.componentTypeField(rawptr),
      castObjectToRawPtr(component),
      ffi.stdatomic.memory_order.memory_order_release
    )
    cls.asInstanceOf[Class[_]]
  }
}

/** Direct-mapped cache in front of `ArrayClasses.lookup`. Races are harmless:
 *  an entry is used only if its component matches. Has no fields, so calls do
 *  not load the module.
 */
object ArrayClassCache {
  // Keep in sync with ARRAY_CLASS_CACHE_SIZE in staticRoots.c
  private final val Size = 256

  /** The RTTI of the class of arrays of `component`. */
  @alwaysinline def of(component: Class[_]): RawPtr = {
    val cls = castObjectToRawPtr(component)
    val address = castRawPtrToLong(cls)
    val slot = ((address ^ (address >>> 12)) >>> 4).toInt & (Size - 1)
    // Volatile, to make loadRawPtr an acquire load, see ArrayClasses.lookup
    @volatile var slotEntry = entry(slot)
    val cached = loadRawPtr(slotEntry)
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
