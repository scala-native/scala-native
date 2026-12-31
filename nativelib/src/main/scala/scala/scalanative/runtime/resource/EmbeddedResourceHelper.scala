package scala.scalanative.runtime.resource

import java.io.InputStream
import java.nio.file.Paths

import scala.scalanative.runtime.{ByteArray, Intrinsics, ffi}
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned._

private[scalanative] object EmbeddedResourceHelper {

  /** Ids of the embedded copies of each path, in classpath order. */
  private lazy val resourceIds: Map[String, Array[Int]] =
    getAllFilePaths().zipWithIndex
      .groupBy(_._1)
      .map { case (path, copies) => (path, copies.map(_._2)) }

  private def idsOf(absoluteName: String): Array[Int] = {
    val path =
      Paths.get(absoluteName).normalize().toString().replace("\\", "/")
    val absolutePath =
      if (!path.isEmpty() && path.charAt(0) != '/') "/" + path
      else path
    resourceIds.getOrElse(absolutePath, Array.emptyIntArray)
  }

  /** Number of embedded copies of the resource with an absolute name. */
  def copies(absoluteName: String): Int = idsOf(absoluteName).length

  /** Content of the given copy of the resource, or `null`. */
  def open(absoluteName: String, copy: Int): InputStream = {
    val ids = idsOf(absoluteName)
    if (copy < 0 || copy >= ids.length) null
    else new EmbeddedResourceInputStream(ids(copy))
  }

  // Decodes, constructs and returns all embedded resource file paths.
  private def getAllFilePaths(): Array[String] = {
    val filePathAmount = EmbeddedResourceReader.getEmbeddedSize()
    Array.tabulate(filePathAmount) { idx =>
      val pathSize = EmbeddedResourceReader.getPathLength(idx)
      val path = Array.ofDim[Byte](pathSize)
      ffi.memcpy(
        path.asInstanceOf[ByteArray].atRaw(0),
        EmbeddedResourceReader.getPathPtr(idx),
        Intrinsics.castIntToRawSize(pathSize)
      )
      new String(path)
    }
  }

  def getContentPtr(resourceId: Int): Ptr[Byte] =
    EmbeddedResourceReader.getContentPtr(resourceId)

}
