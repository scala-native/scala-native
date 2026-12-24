package scala.scalanative.build

import java.io.{FileReader, Reader}
import java.nio.file.Path
import java.util.Properties

import scala.annotation.tailrec
import scala.util.Try

private[build] final case class Descriptor(
    organization: Option[String],
    name: Option[String],
    gcProject: Boolean,
    links: Seq[String],
    defines: Seq[String],
    includes: Seq[String],
    cOptions: Seq[String],
    cppOptions: Seq[String],
    perFileOptions: Seq[PerFileOptions]
) {

  /** Whether this describes the Scala Native library `project`. */
  def isScalaNative(project: String): Boolean =
    organization.contains("org.scala-native") && name.contains(project)
}

private[build] object Descriptor {

  def load(path: Path): Try[Descriptor] = Try {
    var reader: Reader = null
    try {
      reader = new FileReader(path.toFile())
      val props = new Properties()
      props.load(reader)
      Descriptor(
        Option(props.getProperty("project.organization")),
        Option(props.getProperty("project.name")),
        props.getProperty("project.gcProject", "false").toBoolean,
        parseStrings("nir.link.names", props),
        parseStrings("preprocessor.defines", props),
        parseStrings("compile.include.paths", props),
        parseStrings("compile.c.options", props),
        parseStrings("compile.cpp.options", props),
        PerFileOptions.parseAll(
          props.getProperty("compile.per_file_options", "")
        )
      )
    } finally {
      if (reader != null) {
        try {
          reader.close()
        } catch {
          case t: Throwable =>
        }
      }
    }
  }

  private def parseStrings(prop: String, props: Properties): Seq[String] =
    Option(props.getProperty(prop)).fold(Seq.empty[String])(splitList)

  /** Splits a comma-separated list, dropping empty items. */
  def splitList(value: String): Seq[String] =
    value.split(',').map(_.trim()).filter(_.nonEmpty).toSeq

}
