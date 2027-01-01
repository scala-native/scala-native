package scala.scalanative
package linker

import java.io.{BufferedReader, ByteArrayInputStream, InputStreamReader}
import java.lang.ref.SoftReference
import java.nio.charset.StandardCharsets
import java.nio.file.attribute.FileTime
import java.nio.file.{Files, InvalidPathException, Path, Paths}

import scala.collection.concurrent.TrieMap
import scala.collection.mutable

import scala.scalanative.build.Logger
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.serialization.{
  NirDeserializationException, Prelude => NirPrelude, deserializeBinary
}
import scala.scalanative.util.Scope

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
    apply(directory, Logger.nullLogger)

  /** Create classpath based on the virtual directory. */
  private[scalanative] def apply(
      directory: VirtualDirectory,
      log: Logger
  ): ClassPath =
    new Impl(directory, new Contents(directory.files, identity), log)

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
      val (directory, contents) = JarCache.open(path)
      new Impl(directory, contents, log)
    }

  /** What is known about the files of a classpath entry. Can be shared by
   *  builds running at once, and does not refer to the directory it was read
   *  from, which is closed at the end of a build.
   *
   *  @param toKept
   *    the path to keep for a file. Not applied to files that are not used.
   */
  private final class Contents(files: Seq[Path], toKept: Path => Path) {
    val (nirFiles, serviceProviders) = {
      val nirFiles = Map.newBuilder[nir.Global.Top, Path]
      // A service may have files in several directories of META-INF/services
      val serviceProviders =
        mutable.Map.empty[nir.Global.Top, mutable.ArrayBuffer[Path]]
      files.foreach {
        case path if path.toString.endsWith(".nir") =>
          val name = nir.Global.Top(io.packageNameFromPath(path))
          nirFiles += name -> toKept(path)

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
          ) += toKept(path)

        case _ => ()
      }
      (
        nirFiles.result(),
        serviceProviders.iterator.map {
          case (name, paths) => name -> paths.toList
        }.toMap
      )
    }

    private val loaded = TrieMap.empty[nir.Global.Top, Seq[nir.Defn]]

    def loadedClass(name: nir.Global.Top): Option[Seq[nir.Defn]] =
      loaded.get(name)

    /** Add the definitions of a file: a class and its anonymous classes, which
     *  have longer names. Another build that finds the class does not read the
     *  file, so the anonymous classes have to be there before it.
     */
    def addLoaded(defns: Seq[nir.Defn]): Unit =
      defns
        .groupBy(_.name.top)
        .toSeq
        .sortBy { case (name, _) => -name.id.length }
        .foreach { case (name, defns) => loaded.update(name, defns) }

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

    // By the path as given: definitions refer to it, to look up their sources.
    // Soft references: given up when the build runs out of memory
    private val entries =
      TrieMap.empty[Path, (Stamp, SoftReference[Contents])]

    /** The jar is opened even if everything needed might be in memory: this
     *  build has to see a single version of it, also if it is replaced before
     *  the last class is loaded.
     */
    def open(jar: Path)(implicit in: Scope): (VirtualDirectory, Contents) = {
      val before = stampOf(jar)
      val directory = VirtualDirectory.real(jar)
      val contents =
        // Replaced meanwhile: it is not known which version was opened
        if (stampOf(jar) != before) read(directory)
        else
          entries
            .get(jar)
            .collect { case (`before`, contents) => contents.get() }
            .filter(_ != null)
            .getOrElse {
              entries.foreach {
                case (key, (_, contents)) =>
                  if (contents.get() == null) entries.remove(key)
              }
              val contents = read(directory)
              entries.put(jar, (before, new SoftReference(contents)))
              contents
            }
      (directory, contents)
    }

    // The real path, as a link can be redirected to a file of the same age
    private def stampOf(jar: Path): Stamp = {
      val file = jar.toRealPath()
      Stamp(file, Files.size(file), Files.getLastModifiedTime(file))
    }

    // Paths of the jar's file system would keep it in memory. They are relative
    // to the jar: on Windows a rooted path would no longer start with a `/`.
    // Names that are not valid on this platform can only be kept as they are.
    private def read(directory: VirtualDirectory): Contents =
      new Contents(
        directory.files,
        path =>
          try Paths.get(path.toString.stripPrefix("/"))
          catch { case _: InvalidPathException => path }
      )
  }

  private final class Impl(
      directory: VirtualDirectory,
      contents: Contents,
      log: Logger
  ) extends ClassPath {
    def load(name: nir.Global.Top): Option[Seq[nir.Defn]] =
      contents
        .loadedClass(name)
        // The file of the enclosing class takes precedence: one named after an
        // anonymous class comes from an older compiler, and might be stale
        .orElse(nir.LambdaDescriptor.enclosingClass(name).flatMap { enclosing =>
          load(enclosing)
          contents.loadedClass(name)
        })
        .orElse(contents.nirFiles.get(name).flatMap { file =>
          contents.addLoaded(deserializeBinary(directory, file))
          contents.loadedClass(name)
        })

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
