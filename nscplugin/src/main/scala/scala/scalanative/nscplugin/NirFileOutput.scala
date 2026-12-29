package scala.scalanative
package nscplugin

import java.io.{BufferedOutputStream, IOException, OutputStream}
import java.nio.file.StandardOpenOption._
import java.nio.file.{FileSystems, Files, LinkOption, OpenOption, Path}

private[nscplugin] object NirFileOutput {
  private val plainOptions: Array[OpenOption] =
    Array(CREATE, TRUNCATE_EXISTING, WRITE)

  /** Opens a NIR file for writing, replacing an existing one.
   *
   *  Build tools can restore products as links to read-only files of a shared
   *  cache, as sbt 2 does. Such a file has to be replaced: it can't be opened
   *  for writing, and writing through the link would change the cache. The link
   *  is detected by opening the file, so the usual case costs nothing more.
   */
  def open(path: Path): OutputStream = {
    val stream =
      // Other file systems, like the one of jars, reject NOFOLLOW_LINKS
      if (path.getFileSystem != FileSystems.getDefault)
        Files.newOutputStream(path, plainOptions: _*)
      else {
        val options = plainOptions :+ LinkOption.NOFOLLOW_LINKS
        try Files.newOutputStream(path, options: _*)
        catch {
          // Opening a link fails with a plain IOException on Unix
          case ex: IOException =>
            if (!hasToBeReplaced(path)) throw ex
            try {
              Files.delete(path)
              Files.newOutputStream(path, options: _*)
            } catch {
              case retryEx: IOException =>
                retryEx.addSuppressed(ex)
                throw retryEx
            }
        }
      }
    new BufferedOutputStream(stream)
  }

  // Any other file is kept if it can't be opened, e.g. for too many open files
  private def hasToBeReplaced(path: Path): Boolean =
    Files.isSymbolicLink(path) ||
      Files.isRegularFile(path) && !Files.isWritable(path)
}
