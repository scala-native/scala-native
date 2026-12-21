package scala.scalanative.cli.options

import java.nio.file.Paths

import scala.scalanative.build._

/** The parsed `scala-native-ld` command line.
 *
 *  Options update `config` directly. Values left empty there, such as `clang`
 *  or `baseName`, are resolved by
 *  [[scala.scalanative.cli.utils.ConfigConverter]].
 */
case class LinkerOptions(
    config: Config = LinkerOptions.defaultConfig,
    classpath: List[String] = Nil,
    outpath: Option[String] = None,
    verbose: Int = 0
) {
  def nativeConfig: NativeConfig = config.compilerConfig
}

object LinkerOptions {
  val defaultConfig: Config = Config.empty
    .withBaseDir(Paths.get("."))
    .withCompilerConfig(
      NativeConfig.empty
        .withIncrementalCompilation(false)
        .withResourceIncludePatterns(Nil)
    )
}
