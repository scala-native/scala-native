package java.lang.management

/** The type of the memory of a [[MemoryPoolMXBean]]. */
final class MemoryType private (name: String, ordinal: Int, description: String)
    extends _Enum[MemoryType](name, ordinal) {
  override def toString(): String = description
}

object MemoryType {
  final val HEAP = new MemoryType("HEAP", 0, "Heap memory")
  final val NON_HEAP = new MemoryType("NON_HEAP", 1, "Non-heap memory")

  private val cachedValues = Array(HEAP, NON_HEAP)
  def values(): Array[MemoryType] = cachedValues.clone()
  def valueOf(name: String): MemoryType = {
    if (name == null) throw new NullPointerException("Name is null")
    cachedValues.find(_.name() == name).getOrElse {
      throw new IllegalArgumentException(
        "No enum constant java.lang.management.MemoryType." + name
      )
    }
  }
}
