package scala.scalanative
package codegen

import java.io.{ByteArrayOutputStream, File, ObjectOutputStream, PrintWriter}
import java.nio.ByteBuffer
import java.nio.file.{Files, Path, Paths}

import scala.collection.concurrent.TrieMap
import scala.collection.mutable
import scala.io.Source
import scala.language.implicitConversions

import scala.scalanative.build.Build

/** Decides which generated files are reused: those whose definitions,
 *  `meta.emissionFacts`, and the class layouts that code generation reads for
 *  them did not change since the previous build.
 */
private[codegen] class IncrementalCodeGenContext(
    config: build.Config,
    meta: Metadata
) {
  private val seed: Long = meta.emissionFacts.##.toLong
  private val package2hash: TrieMap[String, Long] = TrieMap[String, Long]()
  private val pack2hashPrev: TrieMap[String, Long] = TrieMap[String, Long]()
  private val changed: TrieMap[String, Long] = TrieMap[String, Long]()
  private val dumpPackage2hash: Path = config.workDir.resolve("package2hash")

  def collectFromPreviousState(): Unit = {
    if (Build.userConfigHasChanged(config))
      Files.deleteIfExists(dumpPackage2hash)
    else if (Files.exists(dumpPackage2hash)) {
      Source
        .fromFile(dumpPackage2hash.toUri())
        .getLines()
        .toList
        .foreach { vec =>
          vec.split(',') match {
            case Array(packageName, hashCodeString) =>
              pack2hashPrev.put(packageName, hashCodeString.toLong)
            case _ => // ignore
          }
        }
    }
  }

  def addEntry(packageName: String, defns: Seq[nir.Defn]): Unit = {
    val hash = defns.foldLeft(seed + layoutsKey(defns))(_ + _.hashCode())
    val prevHash = pack2hashPrev.get(packageName)
    package2hash.put(packageName, hash)
    if (prevHash.forall(_ != hash)) {
      changed.put(packageName, hash)
    }
  }

  def shouldCompile(packageName: String): Boolean =
    changed.contains(packageName)

  def dump(): Unit = {
    // dump the result in the current execution
    val pwHash = new PrintWriter(dumpPackage2hash.toFile())
    try
      package2hash.foreach {
        case (packageName, hash) =>
          pwHash.write(packageName)
          pwHash.write(",")
          pwHash.println(hash)
      }
    finally pwHash.close()
  }

  def clear(): Unit = {
    package2hash.clear()
    pack2hashPrev.clear()
    changed.clear()
    ownKeys.clear()
  }

  // As MetadataCodeGen.generateDebugMetadata
  private val describesClasses =
    meta.config.sourceLevelDebuggingConfig.enabled

  /** Key of what code generation reads of a class or trait itself, shared by
   *  the files referring to it.
   */
  private val ownKeys = TrieMap.empty[nir.Global.Top, Long]
  private def ownKey(info: linker.ScopeInfo): Long =
    ownKeys.getOrElseUpdate(
      info.name,
      info match {
        case cls: linker.Class =>
          val layout = meta.layout.get(cls)
          var key = (cls.name, layout.map(_.size)).##.toLong
          if (describesClasses) {
            key += (
              cls.position,
              cls.parent.map(_.name),
              cls.traits.map(_.name)
            ).##
            // Offsets too, aligned fields are reordered by their group
            layout.foreach { layout =>
              layout.entries.zip(layout.layout.fieldOffsets(meta)).foreach {
                case (field, offset) =>
                  key += (field.name, field.ty, field.position, offset).##
              }
            }
          }
          key
        case trt: linker.Trait =>
          (trt.name, trt.position, trt.traits.map(_.name)).##.toLong
      }
    )

  /** Key of the class layouts that code emitted for `defns` reads besides them:
   *  the size of each referenced class, see
   *  AbstractCodeGen.dereferenceableSize, and with debug metadata the classes
   *  it describes, with their parents, traits and fields, see MetadataCodeGen.
   *  Those of other files change without changing `defns`.
   */
  private def layoutsKey(defns: Seq[nir.Defn]): Long = {
    val seen = mutable.Set.empty[nir.Global.Top]
    var key = 0L

    val traverse = new nir.Traverse {
      override def onDefn(defn: nir.Defn): Unit = {
        defn match {
          case defn: nir.Defn.Define => onType(defn.ty)
          case _                     => ()
        }
        super.onDefn(defn)
      }
      override def onType(ty: nir.Type): Unit = ty match {
        case ty: nir.Type.RefKind =>
          onScope(ty.className)
          // Arrays are sized as the array class, only debug metadata
          // describes their components
          if (describesClasses) super.onType(ty)
        case _ =>
          super.onType(ty)
      }

      def onScope(name: nir.Global.Top): Unit =
        if (seen.add(name)) meta.analysis.infos.get(name).foreach {
          case cls: linker.Class =>
            key += ownKey(cls)
            if (describesClasses) {
              meta.layout
                .get(cls)
                .foreach(_.entries.foreach { field =>
                  onType(field.ty)
                })
              cls.parent.foreach(parent => onScope(parent.name))
              cls.traits.foreach(trt => onScope(trt.name))
            }
          case trt: linker.Trait if describesClasses =>
            key += ownKey(trt)
            trt.traits.foreach(parent => onScope(parent.name))
          case _ => ()
        }
    }

    traverse.onDefns(defns)
    key
  }
}
