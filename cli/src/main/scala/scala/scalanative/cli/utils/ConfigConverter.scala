package scala.scalanative.cli.utils

import java.io.File
import java.nio.file.{Path, Paths}

import scala.util.Try

import scala.scalanative.build._
import scala.scalanative.cli.options.LinkerOptions

case class BuildOptions(
    config: Config,
    outpath: Option[Path]
)

/** Completes the parsed config with values that are discovered or derived. */
object ConfigConverter {
  def convert(
      options: LinkerOptions,
      classpath: Seq[String]
  ): Either[Throwable, BuildOptions] =
    if (classpath.isEmpty)
      Left(
        new IllegalArgumentException(
          "Classpath not specified. Pass classpath files as positional arguments."
        )
      )
    else
      Try {
        for (nativeConfig <- complete(options))
          yield BuildOptions(
            options.config
              .withBaseDir(options.config.baseDir.toAbsolutePath())
              .withCompilerConfig(nativeConfig)
              .withClassPath(classpath.map(Paths.get(_)))
              .withLogger(new FilteredLogger(options.verbose)),
            options.outpath.map(Paths.get(_))
          )
      }.toEither.joinRight

  private def complete(
      options: LinkerOptions
  ): Either[Throwable, NativeConfig] = {
    val c = options.nativeConfig
    def orDiscover(path: Path)(discover: => Path) =
      if (path.toString.isEmpty) discover else path
    for (baseName <- resolveBaseName(options))
      yield c
        .withClang(orDiscover(c.clang)(Discover.clang()))
        .withClangPP(orDiscover(c.clangPP)(Discover.clangpp()))
        .withBaseName(baseName)
        // Sets or clears the JVM-wide target.triple property
        .withTargetTriple(c.targetTriple)
        .withResourceIncludePatterns(
          if (c.resourceIncludePatterns.isEmpty)
            NativeConfig.empty.resourceIncludePatterns
          else c.resourceIncludePatterns
        )
  }

  private def resolveBaseName(
      options: LinkerOptions
  ): Either[Throwable, String] =
    if (options.nativeConfig.baseName.nonEmpty)
      Right(options.nativeConfig.baseName)
    else
      options.outpath
        .map(
          _.replace('/', File.separatorChar).replace('\\', File.separatorChar)
        )
        .fold[Either[Throwable, String]](Right("scala-native")) { path =>
          Option(Paths.get(path).getFileName())
            .flatMap(_.toString().split('.').headOption)
            .filter(_.nonEmpty)
            .toRight(
              new IllegalArgumentException(
                s"Invalid output path, failed to resolve base name of output file for path '${options.outpath}'"
              )
            )
        }
}
