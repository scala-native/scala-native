package scala.scalanative
package nscplugin

import java.io.{File => JFile}
import java.nio.channels.Channels

import scala.reflect.io.{AbstractFile, File, PlainFile}
import scala.tools.nsc.Global

trait NirGenFile[G <: Global with Singleton] { self: NirGenPhase[G] =>
  import global._

  def genPathFor(
      cunit: CompilationUnit,
      ownerName: nir.Global
  ): AbstractFile = {
    val nir.Global.Top(id) = ownerName
    val baseDir: AbstractFile =
      settings.outputDirs.outputDirFor(cunit.source.file)

    val pathParts = id.split("[./]")
    val dir = pathParts.init.foldLeft(baseDir)(_.subdirectoryNamed(_))

    val filename = pathParts.last + ".nir"
    dir match {
      // Don't create the file here: opening it for writing does, and
      // create-then-reopen is much slower on some file systems.
      case dir: PlainFile =>
        new PlainFile(new File(new JFile(dir.file, filename)))
      case _ => dir.fileNamed(filename)
    }
  }

  def genIRFile(path: AbstractFile, defns: Seq[nir.Defn]): Unit = {
    val output = path match {
      case path: PlainFile => NirFileOutput.open(path.file.toPath)
      case _               => path.bufferedOutput
    }
    val channel = Channels.newChannel(output)
    try nir.serialization.serializeBinary(defns, channel)
    finally channel.close()
  }
}
