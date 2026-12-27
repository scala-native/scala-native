package scala.scalanative.sbtplugin

import java.nio.file.{Files, Path}
import java.util.regex.Pattern

import scala.collection.mutable.ArrayBuffer

import xsbti.compile.AuxiliaryClassFiles

/** NIR products must follow their JVM class through incremental recompilation,
 *  source deletion, and transactional rollback.
 */
private[sbtplugin] object NirAuxiliaryClassFiles extends AuxiliaryClassFiles {
  private final val LambdaSuffix = """\$\$Lambda\$[0-9]+"""
  private final val ReflectionSuffix =
    """(?:\$[0-9]+)?\$(?:SN|scalanative)\$ReflectivelyInstantiate\$"""
  private val GeneratedSuffixPattern =
    Pattern.compile(raw"""(?:$LambdaSuffix|$ReflectionSuffix)\.nir""")

  // Classes of nativelib and javalib whose NIR has a different name than their
  // JVM class, see MappedNames in NirGenName of nscplugin
  private val RenamedClasses = Seq(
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
      nirFiles(names.map(name => nirPath(classFile.resolveSibling(name))))
    }
  }

  /** Path of the NIR of a class, both without extensions. */
  private def nirPath(jvmClass: Path): Path =
    // All renamed classes have this prefix, skip matching the other ones
    if (!jvmClass.getFileName.toString.startsWith("_")) jvmClass
    else
      RenamedClasses
        .collectFirst {
          case (jvmName, nirName) if jvmClass.endsWith(jvmName) =>
            val classesDirectory = Iterator
              .iterate(jvmClass)(_.getParent)
              .drop(jvmName.count(_ == '/') + 1)
              .next()
            classesDirectory.resolve(nirName)
        }
        .getOrElse(jvmClass)

  /** NIR files of the given classes of one directory, without extensions. */
  private def nirFiles(classes: Seq[Path]): Array[Path] = {
    val names = classes.map(_.getFileName.toString)
    val associated = ArrayBuffer.empty[Path]
    associated ++= names.map(name => classes.head.resolveSibling(name + ".nir"))
    val directory = classes.head.getParent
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
          if (isGenerated) associated += path
        }
      } finally files.close()
    }
    associated.toArray
  }
}
