package scala.scalanative.nio.fs

import java.nio.file.FileStore
import java.nio.file.attribute._
import java.util.Objects
import java.{lang => jl}

private[fs] abstract class GenericFileStore(provider: GenericFileSystemProvider)
    extends FileStore {

  override def supportsFileAttributeView(
      tpe: Class[_ <: FileAttributeView]
  ): Boolean = provider.supportsFileAttributeView(Objects.requireNonNull(tpe))

  override def supportsFileAttributeView(name: String): Boolean =
    provider.supportsFileAttributeView(Objects.requireNonNull(name))

  override def getFileStoreAttributeView[V <: FileStoreAttributeView](
      tpe: Class[V]
  ): V = {
    Objects.requireNonNull(tpe)
    null.asInstanceOf[V]
  }

  override def getAttribute(attribute: String): Object =
    Objects.requireNonNull(attribute) match {
      case "totalSpace"       => jl.Long.valueOf(getTotalSpace())
      case "usableSpace"      => jl.Long.valueOf(getUsableSpace())
      case "unallocatedSpace" => jl.Long.valueOf(getUnallocatedSpace())
      case _                  =>
        throw new UnsupportedOperationException(s"'$attribute' not recognized")
    }
}
