package scala.scalanative
package linker

import java.io.{BufferedReader, ByteArrayInputStream, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.Path

import scala.collection.mutable

import scala.scalanative.build.Logger
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.serialization.{
  NirDeserializationException, Prelude => NirPrelude, deserializeBinary
}

sealed trait ClassPath {

  /** Load given global and info about its dependencies. */
  private[scalanative] def load(name: nir.Global.Top): Option[Seq[nir.Defn]]

  private[scalanative] def classesWithEntryPoints: Iterable[nir.Global.Top]

  private[scalanative] def definedServicesProviders
      : Map[nir.Global.Top, Seq[nir.Global.Top]]
}

object ClassPath {

  /** Create classpath based on the virtual directory. */
  private[scalanative] def apply(directory: VirtualDirectory): ClassPath =
    new Impl(directory, Logger.nullLogger)

  /** Create classpath based on the virtual directory. */
  private[scalanative] def apply(
      directory: VirtualDirectory,
      log: Logger
  ): ClassPath =
    new Impl(directory, log)

  private final class Impl(directory: VirtualDirectory, log: Logger)
      extends ClassPath {
    val nirFiles = mutable.Map.empty[nir.Global.Top, Path]
    // A service may have files in several directories of META-INF/services
    val serviceProviders =
      mutable.Map.empty[nir.Global.Top, mutable.ArrayBuffer[Path]]

    directory.files
      .foreach {
        case path if path.toString.endsWith(".nir") =>
          val name = nir.Global.Top(io.packageNameFromPath(path))
          nirFiles.update(name, path)

        // First variant for jars, seconds for local directories.
        // Files in subdirectories count too (documented): a JVM reads only
        // META-INF/services/<name>, so providers in for example
        // META-INF/services/scala-native/ are seen by Scala Native alone.
        case path
            if (path.startsWith("/META-INF/services/") ||
              path.startsWith("META-INF/services/")) =>
          val serviceName = nir.Global.Top(path.getFileName().toString())
          serviceProviders.getOrElseUpdate(
            serviceName,
            mutable.ArrayBuffer.empty[Path]
          ) += path

        case _ => ()
      }

    private val cache = mutable.Map.empty[nir.Global.Top, Seq[nir.Defn]]

    def load(name: nir.Global.Top): Option[Seq[nir.Defn]] =
      cache
        .get(name)
        // The file of the enclosing class takes precedence: one named after an
        // anonymous class comes from an older compiler, and might be stale
        .orElse(nir.LambdaDescriptor.enclosingClass(name).flatMap { enclosing =>
          load(enclosing)
          cache.get(name)
        })
        .orElse(nirFiles.get(name).flatMap { file =>
          // Also stores anonymous classes of the class
          cache ++= deserializeBinary(directory, file).groupBy(_.name.top)
          cache.get(name)
        })

    lazy val classesWithEntryPoints: Iterable[nir.Global.Top] = {
      nirFiles.filter {
        case (_, file) =>
          def logUnreadableFile(err: NirDeserializationException): Unit =
            log.warn(
              s"Can't check if file contains entrypoints, ${file} would be ignored: ${err.getMessage()}"
            )
          val buffer = directory.read(file, len = NirPrelude.length)
          NirPrelude
            .tryReadFrom(buffer, nir.NIRSource(directory.path, file).debugName)
            .left
            .map(logUnreadableFile)
            .exists(_.hasEntryPoints)
      }.keySet
    }

    lazy val definedServicesProviders
        : Map[nir.Global.Top, Seq[nir.Global.Top]] = {
      serviceProviders.map {
        case (name, paths) =>
          val b = Seq.newBuilder[nir.Global.Top]
          paths.foreach { path =>
            val reader = new BufferedReader(
              new InputStreamReader(
                new ByteArrayInputStream(directory.read(path).array()),
                StandardCharsets.UTF_8
              )
            )
            try
              reader
                .lines()
                // What follows # is a comment
                .map[String] { line =>
                  val hash = line.indexOf('#')
                  (if (hash < 0) line else line.substring(0, hash)).trim()
                }
                .filter(_.nonEmpty)
                .forEach(b += nir.Global.Top(_))
            finally reader.close()
          }
          name -> b.result().distinct
      }.toMap
    }
  }
}
