package scala.scalanative
package build

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardCopyOption}
import java.util.Arrays
import java.util.regex._

import scala.concurrent._
import scala.util.{Failure, Success}

import scala.scalanative.linker.ReachabilityAnalysis
import scala.scalanative.nir.Attr
import scalanative.build.IO.RichPath

/** Original jar or dir path and generated dir path for native code */
private[scalanative] case class NativeLib(src: Path, dest: Path)

/** Utilities for dealing with native library code */
private[scalanative] object NativeLib {

  /** Name of directory that contains native code: "scala-native" */
  val nativeCodeDir = "scala-native"

  /** Project Descriptor properties file: "scala-native.properties" */
  private val nativeProjectProps = s"${nativeCodeDir}.properties"

  /** Hash of the config a native library was last compiled with, stored in its
   *  unpacked directory.
   */
  private val compileConfigHashFile = "compileConfigHash"

  /** Compiles the native code from the library
   *
   *  @param config
   *    the configuration options
   *  @param linkerResult
   *    needed for configuration based on NIR
   *  @param nativeLib
   *    the native lib to unpack
   *  @return
   *    the paths to the objects
   */
  def compileNativeLibrary(
      config: Config,
      analysis: ReachabilityAnalysis.Result,
      nativeLib: NativeLib
  )(implicit ec: ExecutionContext): Future[Seq[Path]] = {
    val destPath = unpackNativeCode(nativeLib)
    val paths = findNativePaths(destPath)
    val nativeCodePath = destPath.resolve(nativeCodeDir)
    val descriptor = loadDescriptor(nativeCodePath)
    val projConfig =
      configureNativeLibrary(config, analysis, nativeCodePath, descriptor)
    val perFileOptions = descriptor.toSeq.flatMap(_.perFileOptions)
    /* `projConfig` extends the user's config with flags derived from the
     * linked program (e.g. `@define`s) and the environment, so it is
     * compared against what this library was last compiled with rather
     * than against the user config hash.
     */
    val configHash =
      (projConfig.compilerConfig, perFileOptions.map(_.rule)).##.toString()
    val configHashPath = destPath.resolve(compileConfigHashFile)
    /* The hash file lists, after the hash, the sources skipped as empty with
     * that config, so that they are not read again until it changes.
     */
    val stored = IO.readFully(configHashPath).toList.flatMap(_.split('\n'))
    val configChanged = stored.headOption.forall(_.trim() != configHash)
    val knownEmpty = if (configChanged) Set.empty[String] else stored.tail.toSet
    /* The objects are about to be overwritten with another config, so the
     * stored hash must not authorize reusing them if this compilation fails.
     * The new hash is written only once every object has been compiled.
     */
    if (configChanged) Files.deleteIfExists(configHashPath)
    def relative(path: Path) =
      nativeCodePath.relativize(path).toString.replace(File.separatorChar, '/')
    /* Wait for every compilation, even after one has failed, so that no
     * object is still being written once the result is reported.
     */
    val compilations = paths.map { path =>
      val fileOptions =
        PerFileOptions.optionsFor(perFileOptions, nativeCodePath, path)
      val objectPath = LLVM.objectPath(path)
      def compile() = LLVM
        .compile(projConfig, analysis, path, configChanged, fileOptions)
        .map(Some(_))
      val compilation =
        if (knownEmpty(relative(path))) Future.successful(None)
        else if (!LLVM.needsCompiling(path, objectPath, configChanged))
          compile()
        else
          Future(isEmptySource(projConfig, analysis, path, fileOptions))
            .flatMap { empty =>
              if (!empty) compile()
              else {
                /* An object left by another config must not be linked, nor
                 * the output that it may have been linked into be reused.
                 * After a config change, as when the sources were replaced,
                 * that output may remain without the object.
                 */
                if (Files.deleteIfExists(objectPath) || configChanged)
                  Files.deleteIfExists(config.buildPath)
                config.logger.debug(s"Skipping $path: empty once preprocessed")
                Future.successful(None)
              }
            }
      compilation.map(path -> _).transform(Success(_))
    }
    Future.sequence(compilations).map { results =>
      val compiled = results.map(_.get)
      if (configChanged) {
        val empty = compiled.collect { case (path, None) => relative(path) }
        // Written whole or not at all: a truncated list would skip sources
        val written =
          configHashPath.resolveSibling(compileConfigHashFile + ".tmp")
        IO.write(written, (configHash +: empty).mkString("\n"))
        Files.move(
          written,
          configHashPath,
          StandardCopyOption.REPLACE_EXISTING,
          StandardCopyOption.ATOMIC_MOVE
        )
      }
      compiled.flatMap(_._2)
    }
  }

  /** Whether the preprocessor reduces `path` to nothing, see [[SourceGuard]].
   */
  private def isEmptySource(
      config: Config,
      analysis: ReachabilityAnalysis.Result,
      path: Path,
      fileOptions: Seq[String]
  ): Boolean = {
    val options =
      LLVM.compileFlags(path.abs, fileOptions)(config, analysis)
    val source =
      new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1)
    SourceGuard
      .macroStates(options, config.targetsWindows)
      .exists(SourceGuard.isEmpty(source, _))
  }

  /** Update the project configuration if a project `Descriptor` is present.
   *
   *  @param config
   *    The configuration of the toolchain.
   *  @param linkerResult
   *    The results from the linker.
   *  @param nativeCodePath
   *    The `scala-native` directory of the unpacked library.
   *  @param descriptor
   *    The library's descriptor, if any.
   *  @return
   *    The config for this native library.
   */
  private def configureNativeLibrary(
      initialConfig: Config,
      analysis: ReachabilityAnalysis.Result,
      nativeCodePath: Path,
      descriptor: Option[Descriptor]
  ): Config = {

    // Apply global configuraiton changes based on reachability analysis results
    def withAnalysisInfo(config: Config): Config = {
      val preprocessorFlags = analysis.preprocessorDefinitions.map {
        case Attr.Define(name) => s"-D$name"
      }
      // The C runtime and generated code must use the same object header
      val classReference =
        codegen.ClassReference.compileOptions(config.compilerConfig)
      config.withCompilerConfig(
        _.withCompileOptions(_ ++ preprocessorFlags ++ classReference)
      )
    }

    // Apply dependency specific configuration based on descriptor if found
    def withProjectDescriptor(config: Config): Config = {
      descriptor.fold(config) { descriptor =>
        config.logger.debug(s"Compilation settings: ${descriptor.toString()}")

        val projectSettings = resolveDescriptorFlags(
          desc = descriptor,
          config = config,
          analysis = analysis,
          nativeCodePath = nativeCodePath
        )

        config
          .withCompilerConfig(_.withCompileOptions(_ ++ projectSettings))
          .withCompilerConfig(_.withCOptions(_ ++ descriptor.cOptions))
          .withCompilerConfig(_.withCppOptions(_ ++ descriptor.cppOptions))
      }
    }

    (withAnalysisInfo(_))
      .andThen(withProjectDescriptor)
      .apply(initialConfig)
  }

  private def loadDescriptor(nativeCodePath: Path): Option[Descriptor] =
    findDescriptor(nativeCodePath).map { filepath =>
      Descriptor.load(filepath) match {
        case Success(v) => v
        case Failure(e) =>
          throw new BuildException(
            s"Problem reading $nativeProjectProps: ${e.getMessage}"
          )
      }
    }

  private def resolveDescriptorFlags(
      desc: Descriptor,
      config: Config,
      analysis: ReachabilityAnalysis.Result,
      nativeCodePath: Path
  ): Seq[String] = {
    val linkDefines =
      desc.links
        .filter(name => analysis.links.exists(_.name == name))
        .map(name => s"-DSCALANATIVE_LINK_${name.toUpperCase}")

    val includePaths = desc.includes
      .map(createPathString(_, nativeCodePath))
      .map(path => s"-I$path")

    val defines = desc.defines.map(define => s"-D$define")

    /* A conditional compilation define is used to compile the
     * correct garbage collector code because code is shared.
     * This avoids handling all the paths needed and compiling
     * all the GC code for a given platform.
     *
     * Note: The zone directory is also part of the garbage collection
     * system and shares code from the gc directory.
     */
    val gcMaybeDefines =
      if (!desc.gcProject) Nil
      else {
        val gcName = config.compilerConfig.gc.toString().toUpperCase()
        Seq(
          Some(s"-DSCALANATIVE_GC_${gcName}"),
          // See gc/shared/GCHooks.h
          if (config.compilerConfig.gc != GC.boehm) None
          else Some("-DSCALANATIVE_GC_STOPS_THREADS_ANYWHERE"),
          if (!config.useTrapBasedGCYieldPoints) None
          else Some("-DSCALANATIVE_GC_USE_YIELDPOINT_TRAPS")
        ).flatten ++
          GarbageCollectorConfig.Settings
            .resolve(config.compilerConfig)
            .defines
            .map("-D" + _)
      }

    linkDefines ++ defines ++ gcMaybeDefines ++ includePaths
  }

  /** Create a platform path string from a base path and unix path string
   *
   *  @param unixPath
   *    string like foo/bar or baz
   *  @param nativeCodePath
   *    base project native path
   *  @return
   *    the path as a string
   */
  private def createPathString(
      unixPath: String,
      nativeCodePath: Path
  ): String = {
    val dirs = unixPath.split("/")
    dirs
      .foldLeft(nativeCodePath)((path, dir) => path.resolve(dir))
      .abs
  }

  /** Check for compile Descriptor in destination native code directory.
   *
   *  @param nativeCodePath
   *    The native code directory
   *  @return
   *    The optional path to the file or none
   */
  private def findDescriptor(nativeCodePath: Path): Option[Path] = {
    val file = nativeCodePath.resolve(nativeProjectProps)
    if (Files.exists(file)) Some(file)
    else None
  }

  /** Finds all the native libs on the classpath.
   *
   *  The method generates a unique directory for each classpath entry that has
   *  native source.
   *
   *  @param classpath
   *    The classpath
   *  @param workDir
   *    The base working directory
   *  @return
   *    The Seq of NativeLib objects
   */
  def findNativeLibs(config: Config): Seq[NativeLib] = {
    val workDir = config.workDir
    val classpath = config.classPath
    val nativeCodeDir = workDir.resolve("dependencies")
    if (Build.userConfigHasChanged(config))
      IO.deleteRecursive(nativeCodeDir)

    val nativeLibPaths = classpath.flatMap { path =>
      if (isJar(path)) readJar(path)
      else readDir(path)
    }

    val extractPaths =
      for ((path, index) <- nativeLibPaths.zipWithIndex) yield {
        val name =
          path
            .getFileName()
            .toString()
            .stripSuffix(jarExt)
        NativeLib(
          src = path,
          dest = nativeCodeDir.resolve(s"$name-$index")
        )
      }

    if (extractPaths.isEmpty)
      throw new BuildException(
        s"No Scala Native libraries were found: $classpath"
      )

    if (Files.exists(nativeCodeDir)) {
      // Fix https://github.com/scala-native/scala-native/pull/2998#discussion_r1023715815
      // Remove all stale native-code-* directories. These can be created if classpath would change
      val expectedPaths = extractPaths.map(_.dest.toAbsolutePath()).toSet
      Files
        .list(nativeCodeDir)
        .filter(p => !expectedPaths.contains(p.toAbsolutePath()))
        .forEach(IO.deleteRecursive(_))
    }

    extractPaths
  }

  /** Find the native file paths for this native library
   *
   *  @param destPath
   *    The native lib dest path
   *  @return
   *    All file paths to compile
   */
  private def findNativePaths(destPath: Path): Seq[Path] = {
    val srcPatterns = destSrcPattern(destPath)
    IO.getAll(destPath, srcPatterns)
  }

  /** The linker uses the VirtualDirectory which is sensitive to empty
   *  directories in the classpath or anything other than a jar file.
   *
   *  Issue #911: Linking fails in a pure testing project with source only in
   *  src/test/scala.
   *
   *  Issue #1711: Files put in the lib directory in sbt such as somelib.so will
   *  end up on the classpath. Linking fails if the entries on the classpath are
   *  not either jars or directories.
   *
   *  @param classpath
   *    Build tool classpath
   *  @return
   *    Filtered classpath for Scala Native tools
   */
  def filterClasspath(classpath: Seq[Path]): Seq[Path] =
    classpath.filter(p => Files.exists(p) && (isJar(p) || Files.isDirectory(p)))

  /** Called to unpack jars and copy native code. Creates a hash of the jar or
   *  directory and then only replaces the code when changes occur. The function
   *  does a full replace and not a diff change. This makes sure deleted files
   *  are removed from the work area.
   *
   *  @param nativelib
   *    the native lib directory/jar to copy/unpack respectively
   *  @return
   *    The destination path of the directory
   */
  private def unpackNativeCode(nativelib: NativeLib): Path =
    if (isJar(nativelib)) unpackNativeJar(nativelib)
    else copyNativeDir(nativelib)

  /** Unpack the `src` Jar Path to `workDir/dest` where `dest` is the generated
   *  directory where the Scala Native lib or a third party library that
   *  includes native code is copied.
   *
   *  If the same archive has already been unpacked to this location and hasn't
   *  changed, this call has no effect.
   *
   *  @param nativelib
   *    The NativeLib to unpack.
   *  @return
   *    The Path where the nativelib has been unpacked, `workDir/dest`.
   */
  private def unpackNativeJar(nativelib: NativeLib): Path = {
    val target = nativelib.dest
    val source = nativelib.src
    def unpack(): Unit = {
      IO.deleteRecursive(target)
      IO.unzip(source, target)
    }

    if (Platform.isJVM) {
      val jarhash = IO.sha1(source)
      val jarhashPath = target.resolve("jarhash")
      def unpacked =
        Files.exists(target) &&
          Files.exists(jarhashPath) &&
          Arrays.equals(jarhash, Files.readAllBytes(jarhashPath))
      if (!unpacked) {
        unpack()
        IO.write(jarhashPath, jarhash)
      }
    } else unpack()
    target
  }

  /** Copy project code from project `src` Path to `workDir/dest` Path where it
   *  can be compiled and linked.
   *
   *  This does not copy if no native code has changed.
   *
   *  @param nativelib
   *    The NativeLib to copy.
   *  @return
   *    The Path where the code was copied, `workDir/dest`.
   */
  private def copyNativeDir(nativelib: NativeLib): Path = {
    val target = nativelib.dest
    val source = nativelib.src
    def copy() = {
      IO.deleteRecursive(target)
      IO.copyDirectory(source, target)
    }
    if (Platform.isJVM) {
      val files = IO.getAll(source, allFilesPattern(source))
      val fileshash = IO.sha1files(files)
      val fileshashPath = target.resolve("fileshash")
      def copied =
        Files.exists(target) &&
          Files.exists(fileshashPath) &&
          Arrays.equals(fileshash, Files.readAllBytes(fileshashPath))
      if (!copied) {
        copy()
        IO.write(fileshashPath, fileshash)
      }
    } else copy()
    target
  }

  /** Java Archive extension: ".jar" */
  private val jarExt = ".jar"

  /** Does this Path point to a jar file */
  private def isJar(path: Path): Boolean =
    path.toString().endsWith(jarExt)

  /** Is this NativeLib in a jar file */
  private def isJar(nativelib: NativeLib): Boolean = isJar(nativelib.src)

  /** Used to find native source files in jar files */
  private val jarSrcRegex: String = {
    val regexExtensions = LLVM.srcExtensions.mkString("""(\""", """|\""", ")")
    // Paths in jars always contains '/' separator instead of OS specific one.
    s"""^$nativeCodeDir/(.+)$regexExtensions$$"""
  }

  private val jarPattern = Pattern.compile(jarSrcRegex)

  private def isNativeFile(name: String): Boolean =
    jarPattern.matcher(name).matches()

  private def readDir(path: Path): Option[Path] =
    IO.existsInDir(path, srcPatterns(path)) match {
      case true  => Some(path)
      case false => None
    }

  private def readJar(path: Path): Option[Path] =
    IO.existsInJar(path, isNativeFile) match {
      case true  => Some(path)
      case false => None
    }

  /** Used to find native source files in directories */
  private def srcPatterns(path: Path, elems: String*): String = {
    val glob = allFilesPattern(path, elems: _*)
    LLVM.srcExtensions.mkString(glob + "{", ",", "}")
  }

  /** Used to create hash of the directory to copy
   *
   *  @param path
   *    The classpath entry
   *  @return
   *    The file pattern
   */
  private def allFilesPattern(path: Path, elems: String*): String =
    s"glob:${makeDirPath(path, elems :+ nativeCodeDir: _*)}**"

  /** This method guarantees that only code copied and generated into the
   *  `native` directory and also in the `scala-native` sub directory gets
   *  picked up for compilation.
   *
   *  @param workDir
   *    The base working directory
   *  @param destPath
   *    The dest Path to the native lib
   *  @return
   *    The source pattern
   */
  private def destSrcPattern(destPath: Path): String = {
    val dirPattern = s"{${destPath.getFileName()}}"
    val workDir = destPath.getParent()
    srcPatterns(workDir, dirPattern)
  }

  private def makeDirPath(path: Path, elems: String*): String = {
    val pathSep = if (Platform.isWindows) raw"\\" else File.separator

    (path.toString.replace(File.separator, pathSep) +: elems)
      .mkString("", pathSep, pathSep)
  }
}
