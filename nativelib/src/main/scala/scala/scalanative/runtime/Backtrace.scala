package scala.scalanative.runtime

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.{AbstractMap, HashMap}

import scala.annotation.tailrec
import scala.util.control.NonFatal

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.dwarf.DWARF.{DIE, DIEUnit}
import scala.scalanative.runtime.dwarf.{BinaryFile, DWARF, ELF, MachO, PE, PIE}
import scala.scalanative.unsafe.{CString, Tag, UnsafeRichArray, Zone}
import scala.scalanative.unsigned.UInt
import scalanative.unsigned._

private[runtime] object Backtrace {
  private[runtime] case class DwarfInfo(
      subprograms: scala.Array[DWARF.SubprogramDIE],
      strings: DWARF.Strings,
      /** ASLR offset (minus __PAGEZERO size for macho); runtime load base on
       *  Windows
       */
      offset: Long,
      isPositionIndependentBinary: Boolean,
      /** PE preferred ImageBase from the file header (Windows only) */
      preferredImageBase: Long = 0L
  )

  // Without debug info there are no positions, a stack trace never fails
  private val dwarfInfo: Option[DwarfInfo] =
    try processFile(new File(ExecInfo.filename))
    catch { case NonFatal(_) => None }

  case class Position(linkageName: CString, filename: String, line: Int)
  object Position {
    final val empty = Position(null, null, 0)
  }

  def decodePosition(pc: Long): Position =
    try findPosition(pc)
    catch { case NonFatal(_) => Position.empty }

  private def findPosition(pc: Long): Position = {
    dwarfInfo match {
      case Some(info) =>
        // The address (DW_AT_(low|high)_address) in debug information has the file offset (the offset in the executable + __PAGEZERO in macho).
        // While the pc address retrieved from libunwind at runtime has the location of the memory into the virtual memory
        // at runtime. which has a random offset (called ASLR offset or slide) that is different for every run because of
        // Address Space Layout Randomization (ASLR) when the executable is built as PIE.
        // Subtract the offset to match the pc address from libunwind (runtime) and address in debug info (compile/link time).
        // preferredImageBase is non-zero only for PE; it re-bases runtime PCs to
        // link-time VAs used in DWARF (ImageBase + RVA).
        val address =
          if (info.preferredImageBase != 0L)
            pc - info.offset + info.preferredImageBase
          else
            pc - info.offset
        val virtualAddress = if (LinktimeInfo.isLinux) {
          if (info.isPositionIndependentBinary) PIE.virtualAddress(address)
          else address
        } else {
          address
        }
        val position = for {
          subprogram <- search(info.subprograms, virtualAddress)
        } yield {
          val filename = info.strings.read(subprogram.filenameAt)
          val linkageName =
            info.strings.buf
              .at(subprogram.linkageNameAt.toInt)
          Position(
            linkageName,
            filename,
            subprogram.line
          )
        }
        position.getOrElse(Position.empty)
      case None =>
        Position.empty // there's no debug section
    }
  }

  private def search(
      dies: scala.Array[DWARF.SubprogramDIE],
      address: Long
  ): Option[DWARF.SubprogramDIE] = {
    val length = dies.length
    @tailrec
    def binarySearch(from: Int, to: Int): Option[DWARF.SubprogramDIE] = {
      if (from < 0) binarySearch(0, to)
      else if (to > length) binarySearch(from, length)
      else if (to <= from) None
      else {
        val idx = from + (to - from - 1) / 2
        val die = dies(idx)
        if (die.lowPC <= address && address <= die.highPC) Some(die)
        else if (address < die.lowPC) binarySearch(from, idx)
        else // die.highPC < address
          binarySearch(idx + 1, to)
      }
    }
    binarySearch(0, length)
  }

  private def processPE(
      pe: PE
  )(implicit
      bf: BinaryFile
  ): Option[(scala.Array[DWARF.SubprogramDIE], DWARF.Strings)] = {
    var debug_info_opt = Option.empty[PE.SectionHeader]
    var debug_abbrev_opt = Option.empty[PE.SectionHeader]
    var debug_str_opt = Option.empty[PE.SectionHeader]

    pe.sectionHeaders.foreach { section =>
      section.name match {
        case ".debug_info"   => debug_info_opt = Some(section)
        case ".debug_abbrev" => debug_abbrev_opt = Some(section)
        case ".debug_str"    => debug_str_opt = Some(section)
        case _               =>
      }
    }

    for {
      debug_info <- debug_info_opt
      debug_abbrev <- debug_abbrev_opt
      debug_str <- debug_str_opt
    } yield {
      readDWARF(
        debug_info = DWARF.Section(debug_info.offset.toUInt, debug_info.size),
        debug_abbrev =
          DWARF.Section(debug_abbrev.offset.toUInt, debug_abbrev.size),
        debug_str = DWARF.Section(debug_str.offset.toUInt, debug_str.size)
      )
    }
  }

  private def processELF(
      elf: ELF
  )(implicit
      bf: BinaryFile
  ): Option[(scala.Array[DWARF.SubprogramDIE], DWARF.Strings)] = {
    val sections = elf.sectionHeaders
    val offset = sections(elf.header.sectionNamesEntryIndex.toInt).offset
    var debug_info_opt = Option.empty[ELF.SectionHeader]
    var debug_abbrev_opt = Option.empty[ELF.SectionHeader]
    var debug_str_opt = Option.empty[ELF.SectionHeader]

    sections.filterNot(_.isCompressed).foreach { section =>
      section.getName(offset) match {
        case ".debug_info"   => debug_info_opt = Some(section)
        case ".debug_abbrev" => debug_abbrev_opt = Some(section)
        case ".debug_str"    => debug_str_opt = Some(section)
        case _               =>
      }
    }

    for {
      debug_info <- debug_info_opt
      debug_abbrev <- debug_abbrev_opt
      debug_str <- debug_str_opt
    } yield {
      readDWARF(
        debug_info = DWARF.Section(debug_info.offset.toUInt, debug_info.size),
        debug_abbrev =
          DWARF.Section(debug_abbrev.offset.toUInt, debug_abbrev.size),
        debug_str = DWARF.Section(debug_str.offset.toUInt, debug_str.size)
      )
    }
  }

  private def processMacho(
      macho: MachO
  )(implicit
      bf: BinaryFile
  ): Option[(scala.Array[DWARF.SubprogramDIE], DWARF.Strings, Boolean)] = {
    var debug_info_opt = Option.empty[MachO.Section]
    var debug_abbrev_opt = Option.empty[MachO.Section]
    var debug_str_opt = Option.empty[MachO.Section]

    macho.segments.foreach { segment =>
      segment.sections.foreach { section =>
        section.sectname match {
          case "__debug_info"   => debug_info_opt = Some(section)
          case "__debug_abbrev" => debug_abbrev_opt = Some(section)
          case "__debug_str"    => debug_str_opt = Some(section)
          case _                =>
        }
      }
    }

    for {
      debug_info <- debug_info_opt
      debug_abbrev <- debug_abbrev_opt
      debug_str <- debug_str_opt
      (dies, strings) = readDWARF(
        debug_info = DWARF.Section(debug_info.offset, debug_info.size),
        debug_abbrev = DWARF.Section(debug_abbrev.offset, debug_abbrev.size),
        debug_str = DWARF.Section(debug_str.offset, debug_str.size)
      )
    } yield (dies, strings, false)
  }

  private final val MACHO_MAGIC = 0xcffaedfe
  private final val ELF_MAGIC = 0x7f454c46
  private final val MZ_MAGIC = 0x4d5a

  private[runtime] def processFile(file: File): Option[DwarfInfo] = {
    implicit val bf: BinaryFile = new BinaryFile(file)
    val head = bf.position()
    val magic = bf.readInt()
    bf.seek(head)
    val dwarfInfo: Option[
      (scala.Array[DWARF.SubprogramDIE], DWARF.Strings, Boolean, Long)
    ] =
      if (LinktimeInfo.isApple) {
        if (magic == MACHO_MAGIC) {
          val macho = MachO.parse(bf)
          processMacho(macho)
            .map {
              case (dies, strings, isPIE) =>
                (dies, strings, isPIE, 0L)
            }
            .orElse {
              val basename = file.getName()
              // dsymutil `foo` will assemble the debug information into `foo.dSYM/Contents/Resources/DWARF/foo`.
              // Coulnt't find the official source, but at least libbacktrace locate the dSYM file from this location.
              // https://github.com/ianlancetaylor/libbacktrace/blob/cdb64b688dda93bbbacbc2b1ccf50ce9329d4748/macho.c#L908
              val dSymPath =
                s"${file}.dSYM/Contents/Resources/DWARF/${basename}"
              if (new File(dSymPath).exists()) {
                val dSYMBin: BinaryFile = new BinaryFile(
                  new File(dSymPath)
                )
                val dSYMMacho = MachO.parse(dSYMBin)
                if (dSYMMacho.uuid == macho.uuid) // Validate the macho in dSYM has the same build uuid.
                  processMacho(dSYMMacho)(dSYMBin).map {
                    case (dies, strings, isPIE) =>
                      (dies, strings, isPIE, 0L)
                  }
                else None
              } else None
            }
        } else None
      } else if (magic == ELF_MAGIC) {
        val elf = ELF.parse(bf)
        processELF(elf).map {
          case (dies, strings) =>
            (dies, strings, elf.isPositionIndependentBinary, 0L)
        }
      } else if ((magic >>> 16) == MZ_MAGIC) {
        scala.util.Try(PE.parse(bf)).toOption.flatMap { pe =>
          processPE(pe).map {
            case (dies, strings) =>
              (
                dies,
                strings,
                pe.isPositionIndependentBinary,
                pe.preferredImageBase
              )
          }
        }
      } else {
        None
      }

    for {
      dwarf <- dwarfInfo
      offset = vmoffset.get_vmoffset()
    } yield {
      DwarfInfo(
        subprograms = dwarf._1,
        strings = dwarf._2,
        offset = offset,
        isPositionIndependentBinary = dwarf._3,
        preferredImageBase = dwarf._4
      )
    }
  }

  private def readDWARF(
      debug_info: DWARF.Section,
      debug_abbrev: DWARF.Section,
      debug_str: DWARF.Section
  )(implicit bf: BinaryFile) = {
    DWARF.parse(
      debug_info = DWARF.Section(debug_info.offset, debug_info.size),
      debug_abbrev = DWARF.Section(debug_abbrev.offset, debug_abbrev.size)
    ) ->
      DWARF.Strings.parse(
        DWARF.Section(debug_str.offset, debug_str.size)
      )
  }
}
