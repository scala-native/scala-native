package scala.scalanative
package codegen

import java.io.{ByteArrayOutputStream, File}
import java.nio.file.{Files, Path, PathMatcher}
import java.util.Arrays

import scala.scalanative.build.{BuildException, Config, ResourceMergeStrategy}
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.util.Scope

private[scalanative] object ResourceEmbedder {

  private case class ClasspathFile(
      accessPath: Path,
      pathName: String,
      classpathDirectory: VirtualDirectory
  ) {
    def content: Array[Byte] = classpathDirectory.read(accessPath).array()

    val absolutePath: Path = accessPath.getFileSystem().getPath(pathName)
    val relativePath: Path =
      accessPath.getFileSystem().getPath(pathName.stripPrefix("/"))
  }

  /** Matches files of a single classpath entry. Only patterns starting with `/`
   *  are matched against the path with its leading slash.
   */
  private class Matcher(val pattern: String, directory: VirtualDirectory) {
    private val matcher: PathMatcher = directory.pathMatcher(s"glob:$pattern")

    def matches(file: ClasspathFile): Boolean =
      matcher.matches(
        if (pattern.startsWith("/")) file.absolutePath else file.relativePath
      )
  }

  private case class EmbeddedResource(pathName: String, content: Array[Byte])

  def apply(config: Config): Seq[nir.Defn.Var] = Scope { implicit scope =>
    val classpath = config.classPath.distinct

    // Internal patterns which should be always excluded and never logged
    val internalExclusionPatterns =
      Seq(
        "/scala-native/**",
        "/LICENSE",
        "/NOTICE",
        "/CONTRIBUTING",
        "/library.properties",
        "/BUILD",
        "/rootdoc.txt",
        "/META-INF/**",
        "/**.class",
        "/**.nir",
        "/**.tasty"
      )

    val includePatterns = config.compilerConfig.resourceIncludePatterns
    // explicitly enabled pattern overwrites exclude pattern
    val excludePatterns = {
      config.compilerConfig.resourceExcludePatterns ++
        internalExclusionPatterns
    }.diff(includePatterns)

    implicit val position: nir.SourcePosition = nir.SourcePosition.NoPosition

    val notInIncludePatterns =
      s"Not matched by any include pattern: [${includePatterns.map(pat => s"'$pat'").mkString(", ")}]"
    case class IgnoreReason(reason: String, shouldLog: Boolean = true)

    /** If the return value is defined, the given path should be ignored. If
     *  it's None, the path should be included.
     */
    def shouldIgnore(
        includeMatchers: Seq[Matcher],
        excludeMatchers: Seq[Matcher]
    )(file: ClasspathFile): Option[IgnoreReason] =
      includeMatchers
        .find(_.matches(file))
        .map(_.pattern)
        .map { includePattern =>
          excludeMatchers
            .find(_.matches(file))
            .map(_.pattern)
            .map(excludePattern =>
              IgnoreReason(
                s"Matched by '$includePattern', but excluded by '$excludePattern'",
                shouldLog = !internalExclusionPatterns.contains(excludePattern)
              )
            )
        }
        .getOrElse {
          Some(
            IgnoreReason(
              notInIncludePatterns,
              shouldLog = !(isSourceFile(file.accessPath) || excludeMatchers
                .find(_.matches(file))
                .exists(matcher =>
                  internalExclusionPatterns.contains(matcher.pattern)
                ))
            )
          )
        }

    val foundFiles =
      if (config.compilerConfig.embedResources) {
        var ignoredFiles = 0
        val selectedFiles = classpath.flatMap { classpath =>
          val virtualDir = VirtualDirectory.real(classpath)
          val includeMatchers = includePatterns.map(new Matcher(_, virtualDir))
          val excludeMatchers = excludePatterns.map(new Matcher(_, virtualDir))
          virtualDir.files
            .flatMap { path =>
              // Use the same path separator on all OSs
              val pathString = path.toString().replace(File.separator, "/")
              val (pathName, correctedPath) =
                if (!pathString.startsWith("/")) { // local file
                  ("/" + pathString, classpath.resolve(path))
                } else { // other file (f.e in jar)
                  (pathString, path)
                }

              val file = ClasspathFile(path, pathName, virtualDir)
              shouldIgnore(includeMatchers, excludeMatchers)(file) match {
                case Some(IgnoreReason(reason, shouldLog)) =>
                  if (shouldLog) {
                    config.logger.debug(s"Did not embed: $pathName - $reason")
                    ignoredFiles += 1
                  }
                  None
                case None =>
                  if (isSourceFile((path))) None
                  else if (Files.isDirectory(correctedPath)) None
                  else Some(file)
              }
            }
        }
        if (ignoredFiles > 0) {
          config.logger.info(
            s"Did not embed $ignoredFiles resource files. Run build again with debug logging level enabled to see details."
          )
        }
        selectedFiles
      } else Seq.empty

    val embedded = mergeDuplicates(config, foundFiles)

    val pathValues = embedded.map { resource =>
      val encodedPath = resource.pathName.getBytes().map(nir.Val.Byte(_))
      nir.Val.ArrayValue(nir.Type.Byte, encodedPath.toSeq)
    }

    val contentValues = embedded.map { resource =>
      val encodedContent = resource.content.map(nir.Val.Byte(_))
      nir.Val.ArrayValue(nir.Type.Byte, encodedContent.toSeq)
    }

    def generateArrayVar(name: String, arrayValue: nir.Val.ArrayValue) = {
      nir.Defn.Var(
        nir.Attrs.None,
        Extern(name),
        nir.Type.Ptr,
        nir.Val.Const(
          arrayValue
        )
      )
    }

    def generateExtern2DArray(name: String, content: Seq[nir.Val.Const]) = {
      generateArrayVar(
        name,
        nir.Val.ArrayValue(
          nir.Type.Ptr,
          content
        )
      )
    }

    def generateExternLongArray(name: String, content: Seq[nir.Val.Int]) = {
      generateArrayVar(
        name,
        nir.Val.ArrayValue(
          nir.Type.Int,
          content
        )
      )
    }

    val generated =
      Seq(
        generateExtern2DArray(
          "__scala_native_resources_all_path",
          pathValues.toIndexedSeq.map(nir.Val.Const(_))
        ),
        generateExtern2DArray(
          "__scala_native_resources_all_content",
          contentValues.toIndexedSeq.map(nir.Val.Const(_))
        ),
        generateExternLongArray(
          "__scala_native_resources_all_path_lengths",
          pathValues.toIndexedSeq.map(path => nir.Val.Int(path.values.length))
        ),
        generateExternLongArray(
          "__scala_native_resources_all_content_lengths",
          contentValues.toIndexedSeq.map(content =>
            nir.Val.Int(content.values.length)
          )
        ),
        nir.Defn.Var(
          nir.Attrs.None,
          Extern("__scala_native_resources_amount"),
          nir.Type.Ptr,
          nir.Val.Int(contentValues.length)
        )
      )

    embedded.foreach { resource =>
      config.logger.info("Embedded resource: " + resource.pathName)
    }

    generated
  }

  /** Applies the merge strategies to files with the same path. The copies left
   *  of a path are next to each other, in classpath order.
   */
  private def mergeDuplicates(
      config: Config,
      files: Seq[ClasspathFile]
  ): Seq[EmbeddedResource] = {
    val rules = config.compilerConfig.resourceMergeStrategies
    val copiesOf = files.groupBy(_.pathName)
    val conflicts = Seq.newBuilder[String]

    val merged = files.map(_.pathName).distinct.flatMap { pathName =>
      val contents = copiesOf(pathName) match {
        case Seq(file) => Seq(file.content)
        case copies    =>
          val strategy = rules
            .collectFirst {
              case (pattern, strategy)
                  if new Matcher(pattern, copies.head.classpathDirectory)
                    .matches(copies.head) =>
                strategy
            }
            .getOrElse(ResourceMergeStrategy.default)
          def sources =
            copies.map(_.classpathDirectory.path).mkString("[", ", ", "]")
          config.logger.info(
            s"Found ${copies.size} copies of resource $pathName, using merge strategy '$strategy': $sources"
          )
          strategy match {
            case ResourceMergeStrategy.KeepAll =>
              copies.map(_.content)
            case ResourceMergeStrategy.First =>
              Seq(copies.head.content)
            case ResourceMergeStrategy.Last =>
              Seq(copies.last.content)
            case ResourceMergeStrategy.Concat =>
              Seq(concatLines(copies.map(_.content)))
            case ResourceMergeStrategy.Deduplicate =>
              val content = copies.head.content
              if (!copies.tail.forall(f => Arrays.equals(content, f.content)))
                conflicts += s"$pathName: $sources"
              Seq(content)
          }
      }
      contents.map(EmbeddedResource(pathName, _))
    }

    val failed = conflicts.result()
    if (failed.nonEmpty)
      throw new BuildException(
        s"""|Found resources with the same path but different content:
            |${failed.mkString(" - ", "\n - ", "")}
            |Select how to merge them using `NativeConfig.withResourceMergeStrategies`""".stripMargin
      )
    merged
  }

  private def concatLines(contents: Seq[Array[Byte]]): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    var endsLine = true
    contents.filter(_.nonEmpty).foreach { content =>
      if (!endsLine) out.write('\n')
      out.write(content, 0, content.length)
      endsLine = content.last == '\n'
    }
    out.toByteArray()
  }

  private val sourceExtensions =
    Seq(
      ".class",
      ".tasty",
      ".nir",
      ".jar",
      ".scala",
      ".java"
    )

  private def isSourceFile(path: Path): Boolean = {
    if (path.getFileName == null) false
    else sourceExtensions.exists(path.getFileName.toString.endsWith(_))
  }
}
