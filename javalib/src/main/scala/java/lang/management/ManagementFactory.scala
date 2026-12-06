package java.lang.management

object ManagementFactory {

  private lazy val MemoryBean = MemoryMXBean()
  private lazy val ThreadBean = ThreadMXBean()
  private lazy val OperatingSystemBean = OperatingSystemMXBean()
  private lazy val RuntimeBean = RuntimeMXBean()
  private lazy val GarbageCollectorBean = GarbageCollectorMXBean()

  /** Returns the memory-specific bean.
   *
   *  @example
   *    {{{
   *  val memoryBean = ManagementFactory.getMemoryMXBean()
   *  println(s"current heap: $${memoryBean.getHeapMemoryUsage().getUsed()}")
   *
   *  val list = List.fill(Short.MaxValue)(0) // allocate memory
   *  println(s"current heap: $${memoryBean.getHeapMemoryUsage().getUsed()}")
   *    }}}
   */
  def getMemoryMXBean(): MemoryMXBean = MemoryBean

  /** Returns the thread-specific bean.
   *
   *  @example
   *    {{{
   *  val threadBean = ManagementFactory.getThreadMXBean()
   *  println(s"total threads: $${threadBean.getThreadCount()}")
   *    }}}
   */
  def getThreadMXBean(): ThreadMXBean = ThreadBean

  /** Returns the OS-specific bean.
   *
   *  @example
   *    {{{
   *  val osBean = ManagementFactory.getOperatingSystemMXBean()
   *  println(s"OS: $${osBean.getName()}")
   *    }}}
   */
  def getOperatingSystemMXBean(): OperatingSystemMXBean = OperatingSystemBean

  /** Returns the runtime-specific bean.
   *
   *  @example
   *    {{{
   *  val runtimeBean = ManagementFactory.getRuntimeMXBean()
   *  println(s"pid: $${runtimeBean.getPid()}")
   *    }}}
   */
  def getRuntimeMXBean(): RuntimeMXBean = RuntimeBean

  /** Returns a list of [[MemoryManagerMXBean]].
   *
   *  @example
   *    {{{
   *  val mmBean = ManagementFactory.getMemoryManagerMXBeans().get(0)
   *  println(s"Memory manager: $${mmBean.getName()}")
   *    }}}
   */
  def getMemoryManagerMXBeans(): java.util.List[MemoryManagerMXBean] =
    java.util.Collections.singletonList(GarbageCollectorBean)

  /** Returns a list of [[GarbageCollectorMXBean]].
   *
   *  @example
   *    {{{
   *  val gcBean = ManagementFactory.getGarbageCollectorMXBeans().get(0)
   *  println(s"Total collection time (ms): $${gcBean.getCollectionTime()}")
   *    }}}
   */
  def getGarbageCollectorMXBeans(): java.util.List[GarbageCollectorMXBean] =
    java.util.Collections.singletonList(GarbageCollectorBean)

  /** Returns the memory pools of the heap, none if the GC was built without
   *  metrics.
   */
  def getMemoryPoolMXBeans(): java.util.List[MemoryPoolMXBean] =
    MemoryPoolMXBean.all

  /** Returns the beans of a management interface.
   *
   *  @example
   *    {{{
   *  val zones = ManagementFactory.getPlatformMXBeans(classOf[BufferPoolMXBean])
   *  println(s"zone bytes: $${zones.get(0).getMemoryUsed()}")
   *    }}}
   */
  def getPlatformMXBeans[T](mxbeanInterface: Class[T]): java.util.List[T] = {
    def one(bean: AnyRef) = java.util.Collections.singletonList(bean)
    val beans: java.util.List[_] = mxbeanInterface match {
      case c if c == classOf[BufferPoolMXBean]       => BufferPoolMXBean.all
      case c if c == classOf[MemoryPoolMXBean]       => getMemoryPoolMXBeans()
      case c if c == classOf[GarbageCollectorMXBean] =>
        getGarbageCollectorMXBeans()
      case c if c == classOf[MemoryManagerMXBean] => getMemoryManagerMXBeans()
      case c if c == classOf[MemoryMXBean]        => one(MemoryBean)
      case c
          if c == classOf[ThreadMXBean] ||
            c == classOf[com.sun.management.ThreadMXBean] =>
        one(ThreadBean)
      case c if c == classOf[OperatingSystemMXBean] => one(OperatingSystemBean)
      case c if c == classOf[RuntimeMXBean]         => one(RuntimeBean)
      case _                                        =>
        throw new IllegalArgumentException(
          s"${mxbeanInterface.getName()} is not a platform management interface"
        )
    }
    beans.asInstanceOf[java.util.List[T]]
  }

}
