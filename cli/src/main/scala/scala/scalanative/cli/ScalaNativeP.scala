package scala.scalanative.cli

import java.io.File
import java.nio.file.{Path, Paths}

import scala.util.control.NonFatal

import scala.scalanative.build.Config
import scala.scalanative.cli.options._
import scala.scalanative.cli.settings.{CommandLineApp, Settings}
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.linker.ClassLoader
import scala.scalanative.nir.serialization.deserializeBinary
import scala.scalanative.nir.{Defn, Global}
import scala.scalanative.util.Scope

object ScalaNativeP
    extends CommandLineApp[PrinterOptions](
      "scala-native-p",
      ScalaNativeBuildInfo.version
    ) {

  protected def defaults: PrinterOptions = PrinterOptions()

  protected def declare(s: Settings[PrinterOptions]): Unit = {
    s.positional("class names")((x, c) =>
      c.copy(classNames = c.classNames :+ x)
    )

    s.section("Help options:")
    s.help("--help", "-h")("Print this usage text and exit.")
    s.version("--version")("Print scala-native-cli version and exit.")

    s.section("Other options:")
    PrinterOptions.declare(s)
  }

  def run(options: PrinterOptions): Int = runPrinter(options)

  private def runPrinter(options: PrinterOptions): Int =
    try {
      print(options)
      0
    } catch {
      case Failed(msg) =>
        System.err.println(msg)
        1
      case NonFatal(e) =>
        System.err.println(s"Failed to print NIR: ${e.getMessage()}")
        1
    }

  private def print(options: PrinterOptions): Unit = {
    if (options.classNames.isEmpty) {
      if (options.fromPath) fail("Required NIR file not specified.")
      else fail("Required class/object not specified.")
    }

    val (classpath, ignoredPaths) =
      options.classpath
        .flatMap(_.split(File.pathSeparator))
        .map(Paths.get(_))
        .partition(_.toFile().exists())
    ignoredPaths.foreach { path =>
      System.err.println(s"Ignoring non existing path: $path")
    }

    if (options.fromPath) printFromFiles(classpath, options)
    else printFromNames(classpath, options)
  }

  private def printFromNames(
      classpath: List[Path],
      options: PrinterOptions
  ): Unit = {
    Scope { implicit scope =>
      val classLoader =
        ClassLoader.fromDisk {
          Config.empty.withClassPath(classpath)
        }

      for {
        className <- options.classNames
      } {
        classLoader.load(Global.Top(className)) match {
          case Some(defns) => printNIR(defns, options.verbose)
          case None => fail(s"Not found class/object with name `${className}`")
        }
      }
    }
  }

  private def printFromFiles(
      classpath: List[Path],
      options: PrinterOptions
  ): Unit = {

    Scope { implicit scope =>
      // Compared by name elements, jars always use '/' as the separator
      def elements(path: Path): List[String] =
        (0 until path.getNameCount()).map(path.getName(_).toString()).toList
      def virtualDirPathMatches(
          virtualPath: Path,
          regularPath: Path
      ): Boolean = elements(virtualPath) == elements(regularPath)
      // Opened once, on the first lookup
      lazy val cp = classpath.map(VirtualDirectory.real(_))
      def findInClasspathAndRead(
          path: Path
      ): Option[(VirtualDirectory, Path)] =
        cp.iterator
          .flatMap { dir =>
            dir.files.find(virtualDirPathMatches(_, path)).map(dir -> _)
          }
          .take(1)
          .toList
          .headOption

      def tryReadFromPath(path: Path): Option[(VirtualDirectory, Path)] = {
        val file = path.toFile()
        val absPath = path.toAbsolutePath()
        // When classpath is explicitly provided don't try to read directly
        if (!options.usingDefaultClassPath || !file.exists()) None
        else
          Some(
            VirtualDirectory.real(absPath.getParent()) -> absPath.getFileName()
          )
      }

      for {
        fileName <- options.classNames
        path = Paths.get(fileName).normalize()
        (directory, dirPath) <-
          tryReadFromPath(path)
            .orElse(findInClasspathAndRead(path))
            .orElse(fail(s"Not found file with name `${fileName}`"))
      } {
        val defns = deserializeBinary(directory, dirPath)
        printNIR(defns, options.verbose)
      }
    }
  }

  private def printNIR(defns: Seq[Defn], verbose: Boolean) =
    defns
      .map {
        case defn @ Defn.Define(attrs, name, ty, _, _) if !verbose =>
          Defn.Declare(attrs, name, ty)(defn.pos)
        case defn => defn
      }
      .sortBy(_.name.mangle)
      .foreach { d =>
        println(d.show)
        println()
      }

  private case class Failed(msg: String)
      extends Exception(msg)
      with scala.util.control.NoStackTrace

  private def fail(msg: String): Nothing = throw Failed(msg)

}
