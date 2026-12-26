package scala.scalanative.runtime

import java.io.File

import scala.util.control.NonFatal

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.dwarf.{BinaryFile, DWARF, ELF, MachO, PE, PIE}

private[runtime] object Backtrace {

  /** @param slide
   *    from the addresses in the debug info to these at runtime, which are
   *    different in every run of a position independent binary (ASLR)
   */
  private[runtime] class DebugInfo(
      dwarf: DWARF.DebugInfo,
      slide: Long,
      isPositionIndependentBinary: Boolean
  ) {
    def positionOf(pc: Long): Position = {
      val address = pc - slide
      val virtualAddress =
        if (LinktimeInfo.isLinux) {
          if (isPositionIndependentBinary) PIE.virtualAddress(address)
          else address
        } else address
      dwarf.positionOf(virtualAddress)
    }
  }

  private val debugInfo: Option[DebugInfo] =
    loadDebugInfo(ExecInfo.filename)

  /** Without debug info there are no positions, a stack trace never fails.
   *
   *  @param executable
   *    null in a library
   */
  private[runtime] def loadDebugInfo(executable: String): Option[DebugInfo] =
    if (executable == null) None
    else
      try {
        val path = new File(executable)
        readFile(path)(readDebugInfo(path, _))
      } catch { case NonFatal(_) => None }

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

  /** Closes the file, unless there is a result: that still reads it. */
  private def readFile[T](path: File)(read: BinaryFile => Option[T]) = {
    val file = new BinaryFile(path)
    var result = Option.empty[T]
    try {
      result = read(file)
      result
    } finally if (result.isEmpty) file.close()
  }

  private def readDebugInfo(
      executable: File,
      file: BinaryFile
  ): Option[DebugInfo] = {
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
            if (dSYM.exists())
              readFile(dSYM) { dSYMFile =>
                val dSYMMacho = MachO.parse(dSYMFile)
                // Validate the macho in dSYM has the same build uuid.
                if (dSYMMacho.uuid == macho.uuid) readMacho(dSYMFile, dSYMMacho)
                else None
              }
            else None
          }
          .map(new DebugInfo(_, offset, false))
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
        .map(new DebugInfo(_, offset, elf.isPositionIndependentBinary))
    } else if ((magic >>> 16) == MZ_MAGIC) {
      val pe = PE.parse(file)
      val sections = pe.sectionHeaders.toSeq.map { section =>
        section.name.stripPrefix(".") ->
          DWARF.Section(section.offset, section.size)
      }
      readDwarf(file, sections)
        .map(new DebugInfo(_, offset - pe.preferredImageBase, false))
    } else None
  }
}
