package scala.scalanative.nio.fs

import java.net.URLConnection
import java.nio.file.Path
import java.nio.file.spi.FileTypeDetector
import java.util.{ArrayList, ServiceLoader}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.fs.unix.MimeTypes
import scala.scalanative.nio.fs.windows.RegistryContentTypes

/** Implements `Files.probeContentType`. Asks the `FileTypeDetector` providers
 *  enabled at link time (see `NativeConfig.withServiceProviders`), then the
 *  system, and last `URLConnection.getFileNameMap`.
 */
object ContentTypes {
  private lazy val detectors: ArrayList[FileTypeDetector] = {
    val list = new ArrayList[FileTypeDetector]
    ServiceLoader.load(classOf[FileTypeDetector]).forEach(list.add(_))
    list
  }

  def probe(path: Path): String = {
    val it = detectors.iterator()
    while (it.hasNext()) {
      val detected = it.next().probeContentType(path)
      if (detected != null) return detected
    }

    val fileName = path.getFileName()
    if (fileName == null) return null

    val name = fileName.toString()
    val tpe =
      if (isWindows) RegistryContentTypes.contentTypeOf(name)
      else MimeTypes.contentTypeOf(name)
    normalize(
      if (tpe != null) tpe
      else URLConnection.guessContentTypeFromName(name)
    )
  }

  /** Lower case `type/subtype` without parameters, `null` if malformed. */
  private def normalize(contentType: String): String =
    if (contentType == null) null
    else {
      val params = contentType.indexOf(';')
      val tpe =
        (if (params < 0) contentType else contentType.substring(0, params))
          .trim()
          .toLowerCase()
      val slash = tpe.indexOf('/')
      val valid = slash > 0 && slash < tpe.length() - 1 &&
        tpe.indexOf('/', slash + 1) < 0 && !tpe.exists(_.isWhitespace)
      if (valid) tpe else null
    }
}
