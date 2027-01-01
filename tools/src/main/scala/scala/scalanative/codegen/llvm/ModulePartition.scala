package scala.scalanative
package codegen
package llvm

/** Definitions compiled in the same LLVM IR module.
 *
 *  @param id
 *    unique name, used for the files of the module
 *  @param size
 *    number of NIR instructions, an estimate of the work for LLVM: static data
 *    is cheap to compile
 */
private[codegen] final case class ModulePartition(
    id: String,
    defns: Seq[nir.Defn],
    size: Int
)

/** Assigns definitions to LLVM IR modules, each compiled by its own process.
 *
 *  A module has the definitions of a source directory. A directory with more
 *  than `maxSize` instructions is split in two by a bit of the hash of the
 *  source file, then each half by the next bit, until every part is small
 *  enough. Thus the module of a file depends only on the files it shares a part
 *  with, not on the size of the directory: a change can split or join the parts
 *  next to it, the other ones stay the same and are reused by incremental
 *  builds.
 *
 *  A source file is never split: two modules would then have equal compilation
 *  unit DIEs, with the same DW_AT_name and DW_AT_comp_dir, in object files with
 *  equal timestamps. The Darwin linker keeps only one of them, and dsymutil
 *  does not find the debug information of the other object file. See
 *  https://github.com/scala-native/scala-native/issues/3458#issuecomment-1701036738
 */
private[codegen] object ModulePartition {

  /** In instructions before lowering. Takes clang 2 to 4 seconds to optimize.
   *  Large enough to keep the directories of the standard library and of most
   *  projects whole: without LTO, LLVM does not inline across modules.
   */
  final val MaxSize = 200000

  private final val NoDirectory = "__empty"

  /** The modules, the largest first: it takes the longest to compile. */
  def apply(
      defns: Seq[nir.Defn],
      maxSize: Int = MaxSize
  ): Seq[ModulePartition] =
    // Definitions without a position, mostly static data, are those of a
    // single virtual source. They have to stay together: aliases of the class
    // metadata must be in the module of the class base, see ClassBase
    defns
      .groupBy(_.pos.source)
      .toSeq
      .map { case (file, defns) => new Source(file, defns) }
      .groupBy(_.directoryId)
      .toSeq
      .flatMap { case (id, sources) => split(id, sources, maxSize) }
      .sortBy(module => (-module.size, module.id))

  private final class Source(file: nir.SourceFile, val defns: Seq[nir.Defn]) {
    val hash: Int = file match {
      case nir.SourceFile.Relative(path) => StableHash.fnv1a32(path)
      case nir.SourceFile.Virtual        => 0
    }
    val size: Int = defns.iterator.map {
      case defn: nir.Defn.Define => defn.insts.size
      case _                     => 0
    }.sum

    /** Equal for directories with equal hashes: they share their modules */
    val directoryId: String =
      file.directory.getOrElse(NoDirectory).hashCode().toHexString
  }

  private def split(
      directoryId: String,
      sources: Seq[Source],
      maxSize: Int
  ): Seq[ModulePartition] = {
    // By the bits of the hash that the sources have in common
    def loop(bits: String, sources: Seq[Source]): Seq[ModulePartition] = {
      val size = sources.iterator.map(_.size).sum
      val isWhole = size <= maxSize || sources.lengthCompare(1) <= 0 ||
        bits.length == Integer.SIZE
      if (isWhole) {
        val id = if (bits.isEmpty) directoryId else s"$directoryId-$bits"
        Seq(ModulePartition(id, sources.flatMap(_.defns), size))
      } else {
        val mask = Integer.MIN_VALUE >>> bits.length
        val (zeros, ones) = sources.partition(s => (s.hash & mask) == 0)
        Seq((bits + "0", zeros), (bits + "1", ones)).flatMap {
          case (bits, sources) =>
            if (sources.isEmpty) Nil else loop(bits, sources)
        }
      }
    }
    loop(bits = "", sources)
  }
}
