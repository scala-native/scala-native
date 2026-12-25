package scala.scalanative.runtime

import java.io.File

import scala.util.control.NonFatal

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.dwarf.{BinaryFile, DWARF, ELF, MachO, PE, PIE}

private[runtime] object Backtrace {
  private class DebugInfo(
      dwarf: DWARF.DebugInfo,
      /** ASLR offset (minus __PAGEZERO size for macho); runtime load base on
       *  Windows
       */
      offset: Long,
      isPositionIndependentBinary: Boolean,
      /** PE preferred ImageBase from the file header (Windows only) */
      preferredImageBase: Long
  ) {
    def positionOf(pc: Long): Position = {
      // The address (DW_AT_(low|high)_address) in debug information has the file offset (the offset in the executable + __PAGEZERO in macho).
      // While the pc address retrieved from libunwind at runtime has the location of the memory into the virtual memory
      // at runtime. which has a random offset (called ASLR offset or slide) that is different for every run because of
      // Address Space Layout Randomization (ASLR) when the executable is built as PIE.
      // Subtract the offset to match the pc address from libunwind (runtime) and address in debug info (compile/link time).
      // preferredImageBase is non-zero only for PE; it re-bases runtime PCs to
      // link-time VAs used in DWARF (ImageBase + RVA).
      val address = pc - offset + preferredImageBase
      val virtualAddress =
        if (LinktimeInfo.isLinux) {
          if (isPositionIndependentBinary) PIE.virtualAddress(address)
          else address
        } else address
      dwarf.positionOf(virtualAddress)
    }
  }

  // Without debug info there are no positions, a stack trace never fails
  private val debugInfo: Option[DebugInfo] =
    try readDebugInfo(new File(ExecInfo.filename))
    catch { case NonFatal(_) => None }

  /** @param linkageName
   *    0-terminated, null if not known
   *  @param line
   *    of the call, or of the declaration of the method if that is not known
   */
  class Position(
      val linkageName: scala.Array[Byte],
      val filename: String,
      val line: Int
  )
  object Position {
    final val empty = new Position(null, null, 0)
  }

  /** The source position of a call.
   *
   *  @param returnAddress
   *    of the call: it may already belong to the next statement, or to the next
   *    method, unlike the address before it
   */
  def decodePosition(returnAddress: Long): Position = {
    val position =
      try debugInfo.map(_.positionOf(returnAddress - 1)).orNull
      catch { case NonFatal(_) => null }
    if (position == null) Position.empty else position
  }

  private def readDwarf(
      file: BinaryFile,
      sections: Seq[(String, DWARF.Section)]
  ): Option[DWARF.DebugInfo] = {
    // ".debug_info" in ELF and PE, "__debug_info" in Mach-O
    def section(name: String) = sections.collectFirst {
      case (`name`, section) => section
    }
    for {
      info <- section("debug_info")
      abbrev <- section("debug_abbrev")
      str <- section("debug_str")
    } yield DWARF.parse(
      file,
      DWARF.Sections(
        info = info,
        abbrev = abbrev,
        str = str,
        line = section("debug_line"),
        ranges = section("debug_ranges")
      )
    )
  }

  private def readMacho(
      file: BinaryFile,
      macho: MachO
  ): Option[DWARF.DebugInfo] =
    readDwarf(
      file,
      for {
        segment <- macho.segments
        section <- segment.sections
      } yield section.sectname.stripPrefix("__") ->
        DWARF.Section(section.offset.toLong, section.size)
    )

  private final val MACHO_MAGIC = 0xcffaedfe
  private final val ELF_MAGIC = 0x7f454c46
  private final val MZ_MAGIC = 0x4d5a

  private def readDebugInfo(executable: File): Option[DebugInfo] = {
    val file = new BinaryFile(executable)
    val magic = file.readInt()
    file.seek(0)
    val offset = vmoffset.get_vmoffset()
    if (LinktimeInfo.isApple) {
      if (magic == MACHO_MAGIC) {
        val macho = MachO.parse(file)
        readMacho(file, macho)
          .orElse {
            file.close()
            // dsymutil `foo` will assemble the debug information into `foo.dSYM/Contents/Resources/DWARF/foo`.
            // Coulnt't find the official source, but at least libbacktrace locate the dSYM file from this location.
            // https://github.com/ianlancetaylor/libbacktrace/blob/cdb64b688dda93bbbacbc2b1ccf50ce9329d4748/macho.c#L908
            val dSYM = new File(
              s"${executable}.dSYM/Contents/Resources/DWARF/${executable.getName()}"
            )
            if (dSYM.exists()) {
              val dSYMFile = new BinaryFile(dSYM)
              val dSYMMacho = MachO.parse(dSYMFile)
              // Validate the macho in dSYM has the same build uuid.
              if (dSYMMacho.uuid == macho.uuid) readMacho(dSYMFile, dSYMMacho)
              else None
            } else None
          }
          .map(new DebugInfo(_, offset, false, 0L))
      } else None
    } else if (magic == ELF_MAGIC) {
      val elf = ELF.parse(file)
      val namesOffset =
        elf.sectionHeaders(elf.header.sectionNamesEntryIndex.toInt).offset
      val sections = elf.sectionHeaders.toSeq
        .filterNot(_.isCompressed)
        .map { section =>
          section.getName(namesOffset)(file).stripPrefix(".") ->
            DWARF.Section(section.offset, section.size)
        }
      readDwarf(file, sections)
        .map(new DebugInfo(_, offset, elf.isPositionIndependentBinary, 0L))
    } else if ((magic >>> 16) == MZ_MAGIC) {
      val pe = PE.parse(file)
      val sections = pe.sectionHeaders.toSeq.map { section =>
        section.name.stripPrefix(".") ->
          DWARF.Section(section.offset, section.size)
      }
      readDwarf(file, sections).map(
        new DebugInfo(
          _,
          offset,
          pe.isPositionIndependentBinary,
          pe.preferredImageBase
        )
      )
    } else None
  }
}
