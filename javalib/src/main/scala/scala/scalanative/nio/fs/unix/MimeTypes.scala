package scala.scalanative.nio.fs.unix

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.{HashMap, StringTokenizer}

/** Content types from `~/.mime.types`, then `/etc/mime.types`: lines of
 *  `type/subtype ext ...`. The first entry of an extension wins.
 */
private[fs] object MimeTypes {
  private lazy val types: HashMap[String, String] = {
    val types = new HashMap[String, String]()
    val home = System.getProperty("user.home")
    if (home != null) load(types, Paths.get(home, Array(".mime.types")))
    load(types, Paths.get("/etc/mime.types", Array.empty))
    types
  }

  private def load(types: HashMap[String, String], file: Path): Unit =
    try
      new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
        .split("\n")
        .foreach(addLine(types, _))
    catch { case _: IOException => () }

  private def addLine(types: HashMap[String, String], line: String): Unit = {
    val comment = line.indexOf('#')
    val fields = new StringTokenizer(
      if (comment < 0) line else line.substring(0, comment)
    )
    if (fields.hasMoreTokens()) {
      val tpe = fields.nextToken()
      if (tpe.indexOf('/') >= 0)
        while (fields.hasMoreTokens())
          types.putIfAbsent(fields.nextToken(), tpe)
    }
  }

  /** The type of the longest known extension, `tar.gz` before `gz`. */
  def contentTypeOf(fileName: String): String = {
    var dot = fileName.indexOf('.')
    while (dot >= 0) {
      val tpe = types.get(fileName.substring(dot + 1))
      if (tpe != null) return tpe
      dot = fileName.indexOf('.', dot + 1)
    }
    null
  }
}
