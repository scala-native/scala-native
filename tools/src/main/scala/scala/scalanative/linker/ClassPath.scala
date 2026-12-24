package scala.scalanative
package linker

import java.io.{BufferedReader, ByteArrayInputStream, InputStreamReader}
import java.lang.ref.SoftReference
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.FileTime
import java.nio.file.{Files, Path, Paths}

import scala.collection.concurrent.TrieMap
import scala.collection.mutable

import scala.scalanative.build.Logger
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.serialization.{
  NirDeserializationException, Prelude => NirPrelude, deserializeBinary
}
import scala.scalanative.util.Scope

sealed trait ClassPath {

  /** Check if given global is present in this classpath. */
  private[scalanative] def contains(name: nir.Global): Boolean

  /** Load given global and info about its dependencies. */
  private[scalanative] def load(name: nir.Global.Top): Option[Seq[nir.Defn]]

  private[scalanative] def classesWithEntryPoints: Iterable[nir.Global.Top]

  private[scalanative] def definedServicesProviders
      : Map[nir.Global.Top, Seq[nir.Global.Top]]
}

object ClassPath {

  /** Create classpath based on the virtual directory. */
  private[scalanative] def apply(directory: VirtualDirectory): ClassPath =
    apply(directory, Logger.nullLogger)

  /** Create classpath based on the virtual directory. */
  private[scalanative] def apply(
      directory: VirtualDirectory,
      log: Logger
  ): ClassPath =
    new Impl(directory, new Contents(directory.files), log)

  /** Create classpath based on a directory or a jar.
   *
   *  What was read of a jar is reused by later builds in the same JVM, for as
   *  long as the jar does not change: most of the classes of a program come
   *  from libraries. The content of directories is always read again.
   */
  private[scalanative] def fromPath(path: Path, log: Logger)(implicit
      in: Scope
  ): ClassPath =
    if (Files.isDirectory(path)) apply(VirtualDirectory.real(path), log)
    else {
      // Not opened if everything needed is already in memory
      lazy val directory = VirtualDirectory.real(path)
      new Impl(directory, JarCache.contents(path, directory), log)
    }

  /** What is known about the files of a classpath entry. Can be shared by
   *  builds running at once, and does not refer to the directory it was read
   *  from, which is closed at the end of a build.
   */
  private final class Contents(files: Seq[Path]) {
    val (nirFiles, serviceProviders) = {
      val nirFiles = Map.newBuilder[nir.Global.Top, Path]
      // A service may have files in several directories of META-INF/services
      val serviceProviders =
        mutable.Map.empty[nir.Global.Top, mutable.ArrayBuffer[Path]]
      files.foreach {
        case path if path.toString.endsWith(".nir") =>
          val name = nir.Global.Top(io.packageNameFromPath(path))
          nirFiles += name -> path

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
      (
        nirFiles.result(),
        serviceProviders.iterator.map {
          case (name, paths) => name -> paths.toList
        }.toMap
      )
    }

    val loaded = TrieMap.empty[nir.Global.Top, Seq[nir.Defn]]

    @volatile var entryPoints: Option[EntryPoints] = None
    @volatile var services: Option[Map[nir.Global.Top, Seq[nir.Global.Top]]] =
      None
  }

  private final case class EntryPoints(
      classes: Iterable[nir.Global.Top],
      unreadable: Iterable[(Path, String)]
  )

  private object JarCache {
    private case class Stamp(file: Path, size: Long, modified: FileTime)

    // Soft references: given up when the build runs out of memory
    private val entries =
      TrieMap.empty[Path, (Stamp, SoftReference[Contents])]

    def contents(jar: Path, directory: => VirtualDirectory): Contents = {
      val key = jar.toAbsolutePath()
      // Taken before reading: a jar replaced meanwhile is read again next time.
      // The real path, as a link can be redirected to a file of the same age
      val file = key.toRealPath()
      val stamp =
        Stamp(file, Files.size(file), Files.getLastModifiedTime(file))
      entries
        .get(key)
        .collect { case (`stamp`, contents) => contents.get() }
        .filter(_ != null)
        .getOrElse {
          entries.foreach {
            case (key, (_, contents)) =>
              if (contents.get() == null) entries.remove(key)
          }
          // Paths of the jar's file system would keep it in memory
          val files = directory.files.map(path => Paths.get(path.toString))
          val contents = new Contents(files)
          entries.put(key, (stamp, new SoftReference(contents)))
          contents
        }
    }
  }

  private final class Impl(
      openDirectory: => VirtualDirectory,
      contents: Contents,
      log: Logger
  ) extends ClassPath {
    private lazy val directory = openDirectory

    def contains(name: nir.Global) =
      contents.nirFiles.contains(name.top)

    def load(name: nir.Global.Top): Option[Seq[nir.Defn]] =
      contents.loaded.get(name).orElse {
        contents.nirFiles.get(name).map { file =>
          val defns = deserializeBinary(directory, file)
          contents.loaded.put(name, defns)
          defns
        }
      }

    lazy val classesWithEntryPoints: Iterable[nir.Global.Top] = {
      val entryPoints = contents.entryPoints.getOrElse {
        val result = readEntryPoints()
        contents.entryPoints = Some(result)
        result
      }
      entryPoints.unreadable.foreach {
        case (file, message) =>
          log.warn(
            s"Can't check if file contains entrypoints, ${file} would be ignored: $message"
          )
      }
      entryPoints.classes
    }

    private def readEntryPoints(): EntryPoints = {
      val unreadable = mutable.UnrolledBuffer.empty[(Path, String)]
      val classes = contents.nirFiles.filter {
        case (_, file) =>
          def onUnreadableFile(err: NirDeserializationException): Unit =
            unreadable += file -> err.getMessage()
          val buffer = directory.read(file, len = NirPrelude.length)
          NirPrelude
            .tryReadFrom(buffer, nir.NIRSource(directory.path, file).debugName)
            .left
            .map(onUnreadableFile)
            .exists(_.hasEntryPoints)
      }.keySet
      EntryPoints(classes, unreadable.toSeq)
    }

    lazy val definedServicesProviders
        : Map[nir.Global.Top, Seq[nir.Global.Top]] =
      contents.services.getOrElse {
        val result = readServicesProviders()
        contents.services = Some(result)
        result
      }

    private def readServicesProviders()
        : Map[nir.Global.Top, Seq[nir.Global.Top]] =
      contents.serviceProviders.map {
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
      }
  }
}
