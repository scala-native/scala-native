package scala.scalanative
package build

import java.io.File
import java.nio.file.{Files, Path}

import scala.collection.mutable
import scala.sys.process._
import scala.util.Try

import scala.scalanative.build.IO.RichPath

/** Keeps the native code that the linker generates under [[LTO.thin]], so that
 *  the next link generates only the modules that changed, or that import from
 *  the changed ones.
 *
 *  Linkers name the entries after a hash of the module, of its imports and of
 *  the options of LTO. Apple's linker and the LLVM plugin of GNU linkers leave
 *  out the ones given with `-mllvm`, so a change of the linker or of its
 *  options starts a new cache.
 */
private[build] object ThinLTOCache {
  private final val DirectoryName = "thinlto-cache"

  // Linkers remove the entries that no link has used for that long, and limit
  // the size. Apple's ld knows only limits relative to the free disk space.
  private final val MaxAgeHours = 72
  private final val MaxSize = "1g"
  private final val MaxPercentOfFreeSpace = 1

  /** Options of the clang driver that turn the cache on, or none when it is not
   *  wanted or the linker is not known to support it.
   *
   *  @param compiler
   *    The clang that links.
   *  @param linkOptions
   *    Its options, without the LTO mode, object files and output.
   */
  def driverOptions(compiler: String, linkOptions: Seq[String])(implicit
      config: Config
  ): Seq[String] = {
    val isWanted = config.compilerConfig.lto == LTO.thin &&
      config.compilerConfig.useIncrementalCompilation
    if (!isWanted) Nil
    else
      findLinker(compiler, linkOptions).filterNot(hasCache).toSeq.flatMap {
        linker =>
          // lld-link is recognized by its name
          val version =
            if (config.targetsWindows) ""
            else
              run(linker.head, if (config.targetsApple) "-v" else "--version")
                .mkString("\n")
          val cache = config.workDir.resolve(DirectoryName)
          val directory =
            cache.resolve((withoutLibraries(linker), version).##.toHexString)
          val options = linkerOptions(linker, version, directory.abs)
          if (options.nonEmpty) prepare(cache, directory)
          // Commas in paths rule out -Wl
          options.flatMap(Seq("-Xlinker", _))
      }
  }

  /** The arguments that tell caches apart. An edit can make the program use
   *  another library, which clang passes as `-lm`, or `m.lib` to lld-link. The
   *  argument after `-mllvm` is an option of LLVM, even if it looks like one.
   */
  def withoutLibraries(linker: Seq[String]): Seq[String] =
    linker.zip("" +: linker).collect {
      case (argument, previous)
          if previous == "-mllvm" ||
            !(argument.startsWith("-l") || argument.endsWith(".lib")) =>
        argument
    }

  /** Whether the user already passes a cache to the linker. */
  private def hasCache(linker: Seq[String]): Boolean =
    linker.exists { argument =>
      Seq("cache_path_lto", "lldltocache:", "cache-dir=")
        .exists(argument.contains)
    }

  /** The options of `linker`, its path and arguments, for a cache in
   *  `directory`. Linkers fail on options they do not know, so there are none
   *  for the ones not recognized.
   */
  def linkerOptions(linker: Seq[String], version: String, directory: String)(
      implicit config: Config
  ): Seq[String] = {
    val name = linker.head.split("[/\\\\]").last
    val policy = s"prune_after=${MaxAgeHours}h:cache_size_bytes=$MaxSize"
    def usesLLVMPlugin = linker.contains("-plugin") &&
      Seq("GNU ld", "GNU gold", "mold").exists(version.contains)

    if (config.targetsWindows)
      if (name.startsWith("lld-link"))
        Seq(s"/lldltocache:$directory", s"/lldltocachepolicy:$policy")
      else Nil
    else if (config.targetsApple)
      if (name.startsWith("ld64.lld") || version.contains("PROGRAM:ld"))
        Seq(
          "-cache_path_lto",
          directory,
          "-prune_after_lto",
          (MaxAgeHours * 3600).toString,
          "-max_relative_cache_size_lto",
          MaxPercentOfFreeSpace.toString
        )
      else Nil
    else if (version.contains("LLD"))
      Seq(
        s"--thinlto-cache-dir=$directory",
        s"--thinlto-cache-policy=$policy"
      )
    else if (usesLLVMPlugin)
      Seq(
        s"-plugin-opt=cache-dir=$directory",
        s"-plugin-opt=cache-policy=$policy"
      )
    else Nil
  }

  /** Path and arguments of the linker that clang runs. */
  private def findLinker(compiler: String, linkOptions: Seq[String])(implicit
      config: Config
  ): Option[Seq[String]] = {
    val command =
      Seq(compiler, s"-flto=${LTO.thin.name}", "-###") ++ linkOptions
    parseLinker(run(command: _*))
  }

  private val Argument = "\"((?:[^\"\\\\]|\\\\.)*)\"".r

  /** Reads the last command printed by `clang -###`, as quoted arguments. */
  def parseLinker(driverOutput: Seq[String]): Option[Seq[String]] =
    driverOutput.reverseIterator
      .find(_.startsWith(" \""))
      .map { line =>
        Argument
          .findAllMatchIn(line)
          .map(_.group(1).replaceAll("\\\\(.)", "$1"))
          .toSeq
      }

  private def run(command: String*)(implicit config: Config): Seq[String] = {
    val lines = mutable.ListBuffer.empty[String]
    def add(line: String): Unit = lines.synchronized(lines += line)
    config.logger.running(command)
    Try(Process(command, config.workDir.toFile) ! ProcessLogger(add(_), add(_)))
    lines.toList
  }

  /** Linkers may not create the directory. Caches of other linkers or options
   *  have no further use.
   */
  private def prepare(cache: Path, directory: Path): Unit = {
    Files.createDirectories(directory)
    Option(cache.toFile.listFiles()).toSeq.flatten
      .filter(_ != directory.toFile)
      .foreach((unused: File) => Try(IO.deleteRecursive(unused.toPath)))
  }
}
