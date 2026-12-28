package scala.scalanative
package codegen

import java.io.{ByteArrayOutputStream, File, ObjectOutputStream}
import java.nio.ByteBuffer
import java.nio.file.{Files, Path, Paths}

import scala.collection.concurrent.TrieMap
import scala.collection.mutable
import scala.language.implicitConversions
import scala.util.Try
import scala.util.control.NonFatal

import scala.scalanative.build.{Build, IO}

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
    if (!Build.userConfigHasChanged(config))
      IO.readFully(dumpPackage2hash)
        .foreach(_.linesIterator.foreach { line =>
          line.split(',') match {
            case Array(packageName, hashCodeString) =>
              Try(hashCodeString.toLong)
                .foreach(pack2hashPrev.put(packageName, _))
            case _ => // ignore
          }
        })
    // Saved again by finish once every file is generated
    Files.deleteIfExists(dumpPackage2hash)
  }

  def addEntry(packageName: String, defns: Seq[nir.Defn]): Unit = {
    val hash = defns.foldLeft(seed + layoutsKey(defns)) { (key, defn) =>
      val hash = key + defn.hashCode()
      if (describesClasses) hash + positionsKey(defn) else hash
    }
    val prevHash = pack2hashPrev.get(packageName)
    package2hash.put(packageName, hash)
    if (prevHash.forall(_ != hash)) {
      changed.put(packageName, hash)
    }
  }

  def shouldCompile(packageName: String): Boolean =
    changed.contains(packageName)

  /** Saves the keys for the next build if every file was generated. */
  def finish(succeeded: Boolean): Unit = {
    // Not saved, the next build generates every file again
    if (succeeded)
      try dump()
      catch { case NonFatal(_) => Files.deleteIfExists(dumpPackage2hash) }
    clear()
  }

  private def dump(): Unit =
    IO.write(
      dumpPackage2hash,
      package2hash.map { case (name, hash) => s"$name,$hash\n" }.mkString
    )

  private def clear(): Unit = {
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

  /** Key of what the debug metadata describes of the instructions of `defn`: it
   *  is not part of their equality.
   */
  private def positionsKey(defn: nir.Defn): Long = {
    // Most are in the file of the previous one
    var source: nir.SourceFile = null
    var sourceHash = 0
    var key = 0L
    def add(pos: nir.SourcePosition): Unit = {
      if (pos.source ne source) {
        source = pos.source
        sourceHash = source.##
      }
      key = ((key * 31 + sourceHash) * 31 + pos.line) * 31 + pos.column
    }
    add(defn.pos)
    defn match {
      case defn: nir.Defn.Define =>
        defn.insts.foreach { inst =>
          add(inst.pos)
          inst match {
            case let: nir.Inst.Let => key = key * 31 + let.scopeId.id
            case _                 => ()
          }
        }
      case _ => ()
    }
    key
  }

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
