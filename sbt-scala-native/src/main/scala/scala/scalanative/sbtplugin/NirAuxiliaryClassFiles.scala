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
  )

  override def associatedFiles(classFile: Path): Array[Path] = {
    val filename = classFile.getFileName.toString
    if (!filename.endsWith(".class")) Array.empty
    else {
      // A class and its companion module come from the same source, but only
      // one of them might have a JVM class. E.g. Scala 3 moves static fields to
      // a companion that exists only in NIR.
      val className = filename.stripSuffix(".class")
      val name =
        if (className == "$") className else className.stripSuffix("$")
      val base = classFile.resolveSibling(name)
      nirFiles(base) ++ renamed(base).toSeq.flatMap(nirFiles(_))
    }
  }

  private def renamed(base: Path): Option[Path] =
    // All of them have this prefix, skip matching the paths of other classes
    if (!base.getFileName.toString.startsWith("_")) None
    else
      RenamedClasses.collectFirst {
        case (jvmName, nirName) if base.endsWith(jvmName) =>
          val packageDepth = jvmName.count(_ == '/')
          val classesDirectory =
            Iterator
              .iterate(base.getParent)(_.getParent)
              .drop(packageDepth)
              .next()
          classesDirectory.resolve(nirName)
      }

  /** NIR files of the class and the module named as `base`. */
  private def nirFiles(base: Path): Array[Path] = {
    val className = base.getFileName.toString
    val names = Seq(className, className + "$")
    val associated = ArrayBuffer.empty[Path]
    associated ++= names.map(name => base.resolveSibling(name + ".nir"))
    val directory = base.getParent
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
