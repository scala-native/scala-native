package scala.scalanative.sbtplugin

import java.nio.file.{Files, Path}
import java.util.regex.Pattern

import scala.collection.mutable.ArrayBuffer

import xsbti.compile.AuxiliaryClassFiles

/** NIR products must follow their JVM class through incremental recompilation,
 *  source deletion, and transactional rollback.
 */
private[sbtplugin] class NirAuxiliaryClassFiles(classesDirectory: Path)
    extends AuxiliaryClassFiles {
  import NirAuxiliaryClassFiles._

  override def associatedFiles(classFile: Path): Array[Path] = {
    val filename = classFile.getFileName.toString
    if (!filename.endsWith(".class")) Array.empty
    else {
      val name = filename.stripSuffix(".class")
      val companion =
        if (name.endsWith("$") && name != "$") name.stripSuffix("$")
        else name + "$"
      // A companion comes from the same source, but might exist only in NIR.
      // E.g. Scala 3 moves static fields to a companion without a JVM class.
      // Otherwise its NIR is associated with its own class.
      val hasOwnClass =
        Files.exists(classFile.resolveSibling(companion + ".class"))
      val names = if (hasOwnClass) Seq(name) else Seq(name, companion)
      names.map(name => nirFile(classFile.resolveSibling(name))).toArray ++
        generatedFiles(classFile.getParent, names)
    }
  }

  /** NIR file of a class, given by its path without extension. */
  private def nirFile(jvmClass: Path): Path = {
    val nirClass =
      // All renamed classes have this prefix, skip looking up the other ones
      if (!jvmClass.getFileName.toString.startsWith("_") ||
          !jvmClass.startsWith(classesDirectory)) jvmClass
      else {
        val jvmName =
          classesDirectory.relativize(jvmClass).toString.replace('\\', '/')
        RenamedClasses.get(jvmName).fold(jvmClass)(classesDirectory.resolve(_))
      }
    nirClass.resolveSibling(nirClass.getFileName.toString + ".nir")
  }

  /** Files of the classes generated for the given ones. They are named after
   *  the JVM class, also if it is renamed.
   */
  private def generatedFiles(
      directory: Path,
      names: Seq[String]
  ): Array[Path] = {
    val generated = ArrayBuffer.empty[Path]
    if (Files.isDirectory(directory)) {
      // These classes are generated only by the Native backend, so Zinc
      // cannot discover them through the JVM compiler's products.
      val files = Files.list(directory)
      try {
        val iterator = files.iterator()
        while (iterator.hasNext) {
          val path = iterator.next()
          val filename = path.getFileName.toString
          val isGenerated = names.exists { name =>
            filename.startsWith(name) &&
            GeneratedSuffixPattern
              .matcher(filename.substring(name.length))
              .matches()
          }
          if (isGenerated) generated += path
        }
      } finally files.close()
    }
    generated.toArray
  }
}

private object NirAuxiliaryClassFiles {
  private final val LambdaSuffix = """\$\$Lambda\$[0-9]+"""
  private final val ReflectionSuffix =
    """(?:\$[0-9]+)?\$(?:SN|scalanative)\$ReflectivelyInstantiate\$"""
  private val GeneratedSuffixPattern =
    Pattern.compile(raw"""(?:$LambdaSuffix|$ReflectionSuffix)\.nir""")

  // Classes of nativelib and javalib whose NIR has a different name than their
  // JVM class, see MappedNames in NirGenName of nscplugin
  private val RenamedClasses = Map(
    "scala/scalanative/runtime/_Class" -> "java/lang/Class",
    "scala/scalanative/runtime/_Object" -> "java/lang/Object",
    "java/lang/_Cloneable" -> "java/lang/Cloneable",
    "java/lang/_Comparable" -> "java/lang/Comparable",
    "java/lang/_Enum" -> "java/lang/Enum",
    "java/lang/_NullPointerException" -> "java/lang/NullPointerException",
    "java/lang/_String" -> "java/lang/String",
    "java/lang/invoke/_VarHandle" -> "java/lang/invoke/VarHandle",
    "java/lang/invoke/_VarHandle$AccessMode" -> "java/lang/invoke/VarHandle$AccessMode",
    "java/lang/annotation/_Retention" -> "java/lang/annotation/Retention",
    "java/io/_Serializable" -> "java/io/Serializable"
  ).flatMap {
    case entry @ (jvmName, nirName) =>
      Seq(entry, (jvmName + "$", nirName + "$"))
  }
}
