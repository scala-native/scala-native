package scala.scalanative.javalib.net.www.protocol.resource

import java.io.{FileNotFoundException, IOException, InputStream}
import java.net.{Proxy, URI, URL, URLConnection, URLStreamHandler}
import java.util.{ArrayList, List}

import scala.scalanative.javalib.net.www.protocol.file.FileURLConnection
import scala.scalanative.runtime.resource.EmbeddedResourceHelper

/** `resource:/<path>` URLs of resources embedded at link time. If multiple
 *  classpath entries had the resource, the ones after the first have URLs with
 *  a `copy=<index>` query.
 */
final class Handler extends URLStreamHandler {

  @throws[IOException]
  override def openConnection(u: URL): URLConnection =
    new ResourceURLConnection(u)

  @throws[IOException]
  override def openConnection(u: URL, p: Proxy): URLConnection =
    openConnection(u)
}

object Handler {

  /** The URL of the embedded resource with an absolute `path`, or `null`. */
  def urlOf(path: String): URL =
    if (EmbeddedResourceHelper.copies(path) == 0) null
    else urlOf(path, copy = 0)

  /** The URLs of all copies of the embedded resource, in classpath order. */
  def urlsOf(path: String): List[URL] = {
    val urls = new ArrayList[URL]()
    var copy = 0
    val copies = EmbeddedResourceHelper.copies(path)
    while (copy < copies) {
      urls.add(urlOf(path, copy))
      copy += 1
    }
    urls
  }

  private final val CopyQuery = "copy="

  private def urlOf(path: String, copy: Int): URL = {
    val query = if (copy == 0) null else CopyQuery + copy
    new URI("resource", null, path, query, null).toURL()
  }

  /** The content of the resource, or `null` if there is no such copy. */
  private[resource] def open(path: String, query: String): InputStream = {
    val copy =
      if (query == null || !query.startsWith(CopyQuery)) 0
      else
        try Integer.parseInt(query.substring(CopyQuery.length()))
        catch { case _: NumberFormatException => -1 }
    EmbeddedResourceHelper.open(path, copy)
  }
}

final class ResourceURLConnection(u: URL) extends URLConnection(u) {

  private val path =
    FileURLConnection.decode(if (u.getPath() == null) "" else u.getPath())
  private var is: InputStream = null

  @throws[IOException]
  override def connect(): Unit = if (!connected) {
    is = if (path.startsWith("/")) Handler.open(path, u.getQuery()) else null
    if (is == null) throw new FileNotFoundException(path)
    connected = true
  }

  @throws[IOException]
  override def getInputStream(): InputStream = {
    connect()
    is
  }

  override def getContentType(): String = {
    val t = URLConnection.guessContentTypeFromName(path)
    if (t == null) "content/unknown" else t
  }
}
