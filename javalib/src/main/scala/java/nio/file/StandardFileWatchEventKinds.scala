package java.nio.file

object StandardWatchEventKinds {
  private final class StdKind[T](kindName: String, tpe: Class[T])
      extends WatchEvent.Kind[T] {
    override def name(): String = kindName
    override def `type`(): Class[T] = tpe
    override def toString(): String = kindName
  }

  val ENTRY_CREATE: WatchEvent.Kind[Path] =
    new StdKind("ENTRY_CREATE", classOf[Path])

  val ENTRY_DELETE: WatchEvent.Kind[Path] =
    new StdKind("ENTRY_DELETE", classOf[Path])

  val ENTRY_MODIFY: WatchEvent.Kind[Path] =
    new StdKind("ENTRY_MODIFY", classOf[Path])

  val OVERFLOW: WatchEvent.Kind[Object] =
    new StdKind("OVERFLOW", classOf[Object])
}
