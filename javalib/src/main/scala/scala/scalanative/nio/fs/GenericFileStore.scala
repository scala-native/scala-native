package scala.scalanative.nio.fs

import java.nio.file.FileStore
import java.nio.file.attribute._
import java.{lang => jl}

private[fs] abstract class GenericFileStore(provider: GenericFileSystemProvider)
    extends FileStore {

  override def supportsFileAttributeView(
      tpe: Class[_ <: FileAttributeView]
  ): Boolean = provider.supportsFileAttributeView(tpe)

  override def supportsFileAttributeView(name: String): Boolean =
    GenericFileStore.viewsByName
      .get(name)
      .exists(provider.supportsFileAttributeView(_))

  override def getFileStoreAttributeView[V <: FileStoreAttributeView](
      tpe: Class[V]
  ): V = null.asInstanceOf[V]

  override def getAttribute(attribute: String): Object = attribute match {
    case "totalSpace"       => jl.Long.valueOf(getTotalSpace())
    case "usableSpace"      => jl.Long.valueOf(getUsableSpace())
    case "unallocatedSpace" => jl.Long.valueOf(getUnallocatedSpace())
    case _                  =>
      throw new UnsupportedOperationException(s"'$attribute' not recognized")
  }
}

private object GenericFileStore {
  private val viewsByName: Map[String, Class[_ <: FileAttributeView]] = Map(
    "acl" -> classOf[AclFileAttributeView],
    "basic" -> classOf[BasicFileAttributeView],
    "dos" -> classOf[DosFileAttributeView],
    "owner" -> classOf[FileOwnerAttributeView],
    "posix" -> classOf[PosixFileAttributeView],
    "user" -> classOf[UserDefinedFileAttributeView]
  )
}
