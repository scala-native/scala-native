import java.io.File.pathSeparator
import java.net.URI
import java.nio.file.{FileSystems, Files, Path, Paths}
import java.util.zip.{ZipEntry, ZipOutputStream}

import scala.jdk.CollectionConverters._
import scala.util.Using

/** Runs Scaladoc 3 with javalib classes shadowing the ones of the JDK, see
 *  https://github.com/scala/scala3/issues/16709. Started by `Compile / doc` of
 *  javalib as a script, in a JVM of its own.
 *
 *  Arguments: javalib classes directory, path of a temporary jar, Scaladoc
 *  options
 */
object JavalibScaladoc {
  def main(args: Array[String]): Unit = {
    val classes = Paths.get(args(0))
    val jdkJar = Paths.get(args(1))
    packJavaBase(jdkJar)

    // Before Scala 3.8.2 the compiler reads the JDK from sun.boot.class.path when
    // it runs on Java 8. The JVM ignores -Djava.specification.version.
    System.setProperty("java.specification.version", "1.8")
    System.setProperty("sun.boot.class.path", s"$classes$pathSeparator$jdkJar")

    val tastyFiles =
      filesIn(classes).map(_.toString).filter(_.endsWith(".tasty"))
    // sbt logs stderr as errors, including Scaladoc warnings and notices
    Console.withErr(Console.out) {
      dotty.tools.scaladoc.Main.main(args.drop(2) ++ tastyFiles.sorted)
    }
  }

  // Types like java.lang.Object are not defined by javalib
  private def packJavaBase(jar: Path): Unit = {
    val root = FileSystems
      .getFileSystem(URI.create("jrt:/"))
      .getPath("/modules/java.base")
    Using.resource(new ZipOutputStream(Files.newOutputStream(jar))) { zip =>
      zip.setLevel(0)
      for {
        file <- filesIn(root)
        name = root.relativize(file).toString
        if name.endsWith(".class") && name != "module-info.class"
      } {
        zip.putNextEntry(new ZipEntry(name))
        Files.copy(file, zip)
        zip.closeEntry()
      }
    }
  }

  private def filesIn(dir: Path): Seq[Path] =
    Using.resource(Files.walk(dir))(_.iterator().asScala.toList)
}
