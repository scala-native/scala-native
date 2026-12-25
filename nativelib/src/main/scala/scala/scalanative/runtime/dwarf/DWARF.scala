package scala.scalanative.runtime.dwarf

import scala.annotation.tailrec
import scala.collection.mutable
import scala.util.control.NonFatal

import scala.scalanative.runtime.Backtrace.Position
import scalanative.unsigned._

/** Reader of DWARF versions 2 to 4, in the 32-bit and 64-bit formats. Units of
 *  other versions, and damaged ones, are skipped.
 */
private[runtime] object DWARF {
  implicit val endi: Endianness = Endianness.LITTLE
  import CommonParsers._

  case class Section(offset: Long, size: Long) {
    def end: Long = offset + size
  }

  case class Sections(
      info: Section,
      abbrev: Section,
      str: Section,
      line: Option[Section],
      ranges: Option[Section]
  )

  /** Strings are represented by their offset in the file. */
  private final val NoString = 0L

  private class CompileUnit(
      val version: Int,
      val is64: Boolean,
      val addressSize: Int,
      val offset: Long,
      val end: Long,
      abbrevs: mutable.LongMap[Abbrev]
  ) {
    var name = NoString
    var lowPC = 0L
    var lineProgram = -1L

    /** Reads the start of an entry, null at the end of a list of siblings. */
    def readAbbrev()(implicit bf: BinaryFile): Abbrev = {
      val code = read_unsigned_leb128()
      if (code == 0) null
      else {
        val abbrev = abbrevs.getOrNull(code)
        if (abbrev == null) damaged(s"unknown abbreviation $code")
        abbrev
      }
    }
  }

  private case class Subprogram(
      lowPC: Long,
      highPC: Long,
      offset: Long,
      unit: CompileUnit
  )

  private class Abbrev(
      val tag: Tag,
      val children: Boolean,
      val attributes: Array[Attribute],
      val forms: Array[Form]
  )

  private def damaged(reason: String): Nothing =
    throw new IllegalArgumentException(s"Damaged debug info: $reason")

  /** Finds the subprograms, everything else is read when it is asked for. */
  def parse(file: BinaryFile, sections: Sections): DebugInfo = {
    implicit val bf: BinaryFile = file
    val subprograms = Array.newBuilder[Subprogram]
    val abbrevs = mutable.LongMap.empty[mutable.LongMap[Abbrev]]
    try {
      var offset = sections.info.offset
      while (offset < sections.info.end) {
        bf.seek(offset)
        val length32 = readUInt32()
        val is64 = length32 == 0xffffffffL
        val length = if (is64) uint64() else length32
        val end = bf.position() + length
        // The next unit can not be found after a damaged length
        if (length <= 0 || end <= 0 || end > sections.info.end)
          damaged(s"unit length $length")
        try readUnit(sections, offset, end, is64, abbrevs, subprograms)
        catch { case NonFatal(_) => () }
        offset = end
      }
    } catch { case NonFatal(_) => () }
    new DebugInfo(file, sections, subprograms.result().sortBy(_.lowPC))
  }

  private def readUnit(
      sections: Sections,
      offset: Long,
      end: Long,
      is64: Boolean,
      abbrevCache: mutable.LongMap[mutable.LongMap[Abbrev]],
      subprograms: mutable.Builder[Subprogram, Array[Subprogram]]
  )(implicit bf: BinaryFile): Unit = {
    val version = uint16().toInt
    if (version < 2 || version > 4) return

    val abbrevOffset = sections.abbrev.offset + readOffset(is64)
    val addressSize = uint8().toInt
    val abbrevs = abbrevCache.getOrElseUpdate(
      abbrevOffset, {
        val pos = bf.position()
        bf.seek(abbrevOffset)
        val abbrevs = readAbbrevs(sections.abbrev.end)
        bf.seek(pos)
        abbrevs
      }
    )
    implicit val unit: CompileUnit =
      new CompileUnit(version, is64, addressSize, offset, end, abbrevs)
    while (bf.position() < end) {
      val dieOffset = bf.position()
      val abbrev = unit.readAbbrev()
      if (abbrev != null) {
        val forms = abbrev.forms
        var i = 0
        if (abbrev.tag == Tag.DW_TAG_compile_unit)
          while (i < forms.length) {
            abbrev.attributes(i) match {
              case Attribute.DW_AT_name =>
                unit.name = readString(forms(i), sections)
              case Attribute.DW_AT_low_pc =>
                unit.lowPC = readAddress(forms(i))
              case Attribute.DW_AT_stmt_list =>
                unit.lineProgram = readUnsigned(forms(i))
              case _ => skip(forms(i))
            }
            i += 1
          }
        else if (abbrev.tag == Tag.DW_TAG_subprogram) {
          val range = new PCRange
          while (i < forms.length) {
            if (!range.read(abbrev.attributes(i), forms(i))) skip(forms(i))
            i += 1
          }
          if (range.highPC > range.lowPC)
            subprograms += Subprogram(
              range.lowPC,
              range.highPC,
              dieOffset,
              unit
            )
        } else
          while (i < forms.length) {
            skip(forms(i))
            i += 1
          }
      }
    }
  }

  private def readAbbrevs(
      end: Long
  )(implicit bf: BinaryFile): mutable.LongMap[Abbrev] = {
    val abbrevs = mutable.LongMap.empty[Abbrev]
    var code = read_unsigned_leb128()
    while (code != 0 && bf.position() < end) {
      val tag = read_unsigned_leb128()
      val children = bf.readByte() == 1
      val attributes = Array.newBuilder[Attribute]
      val forms = Array.newBuilder[Form]
      var attribute = read_unsigned_leb128()
      var form = read_unsigned_leb128()
      while (attribute != 0 || form != 0) {
        attributes += attribute
        forms += form
        attribute = read_unsigned_leb128()
        form = read_unsigned_leb128()
      }
      abbrevs(code) =
        new Abbrev(tag, children, attributes.result(), forms.result())
      code = read_unsigned_leb128()
    }
    abbrevs
  }

  private class PCRange {
    var lowPC = 0L
    private var high = 0L
    private var isLength = false

    /** The end is either an address, or relative to the start. */
    def highPC: Long = if (isLength) lowPC + high else high

    def read(attribute: Attribute, form: Form)(implicit
        unit: CompileUnit,
        bf: BinaryFile
    ): Boolean = attribute match {
      case Attribute.DW_AT_low_pc =>
        lowPC = readAddress(form)
        true
      case Attribute.DW_AT_high_pc =>
        isLength = form != Form.DW_FORM_addr
        high = if (isLength) readUnsigned(form) else readAddress(form)
        true
      case _ => false
    }
  }

  class DebugInfo private[DWARF] (
      file: BinaryFile,
      sections: Sections,
      subprograms: Array[Subprogram]
  ) {

    /** Finds the source position of an instruction, null if its subprogram is
     *  not known or its description is damaged.
     */
    def positionOf(address: Long): Position =
      try findPosition(address)
      catch { case NonFatal(_) => null }

    private def findPosition(address: Long): Position = {
      val subprogram = subprogramAt(address)
      if (subprogram == null) null
      else {
        implicit val bf: BinaryFile = file.reader()
        implicit val unit: CompileUnit = subprogram.unit
        bf.seek(subprogram.offset)
        val abbrev = unit.readAbbrev()
        val declaration = new Declaration
        declaration.read(abbrev, sections)
        val callLine =
          try {
            val inlined =
              if (abbrev.children) inlinedCallAt(address, declaration.file)
              else -1
            if (inlined >= 0) inlined
            else lineAt(address, subprogram.lowPC, declaration.file)
          } catch { case NonFatal(_) => 0 }
        new Position(
          linkageName = readBytes(declaration.name),
          filename =
            if (unit.name == NoString) null
            else {
              val name = readBytes(unit.name)
              new String(name, 0, name.length - 1)
            },
          line = if (callLine > 0) callLine else declaration.line
        )
      }
    }

    private def subprogramAt(address: Long): Subprogram = {
      @tailrec def search(from: Int, to: Int): Subprogram =
        if (from >= to) null
        else {
          val idx = (from + to) >>> 1
          val subprogram = subprograms(idx)
          if (address < subprogram.lowPC) search(from, idx)
          else if (address >= subprogram.highPC) search(idx + 1, to)
          else subprogram
        }
      search(0, subprograms.length)
    }

    /** The line of the call in the subprogram whose callee the compiler
     *  inlined, -1 if the instruction does not come from an inlined callee, 0
     *  if the line is not known. The first match is the outermost call.
     */
    private def inlinedCallAt(address: Long, declaredIn: Int)(implicit
        unit: CompileUnit,
        bf: BinaryFile
    ): Int = {
      var depth = 1
      while (depth > 0 && bf.position() < unit.end) {
        val abbrev = unit.readAbbrev()
        if (abbrev == null) depth -= 1
        else {
          val isInlined = abbrev.tag == Tag.DW_TAG_inlined_subroutine
          val range = new PCRange
          var ranges = -1L
          var callFile, callLine = 0
          var i = 0
          while (i < abbrev.forms.length) {
            val form = abbrev.forms(i)
            abbrev.attributes(i) match {
              case Attribute.DW_AT_ranges if isInlined =>
                ranges = readUnsigned(form)
              case Attribute.DW_AT_call_file if isInlined =>
                callFile = readUnsigned(form).toInt
              case Attribute.DW_AT_call_line if isInlined =>
                callLine = readUnsigned(form).toInt
              case attribute =>
                if (!isInlined || !range.read(attribute, form)) skip(form)
            }
            i += 1
          }
          if (isInlined && {
                if (ranges >= 0) inRanges(address, ranges)
                else range.lowPC <= address && address < range.highPC
              }) return if (callFile == declaredIn) callLine else 0
          if (abbrev.children) depth += 1
        }
      }
      -1
    }

    private def inRanges(address: Long, offset: Long)(implicit
        unit: CompileUnit,
        bf: BinaryFile
    ): Boolean = sections.ranges.exists { ranges =>
      val pos = bf.position()
      bf.seek(ranges.offset + offset)
      val baseSelection = if (unit.addressSize == 4) 0xffffffffL else -1L
      var base = unit.lowPC
      var found, atEnd = false
      while (!found && !atEnd && bf.position() < ranges.end) {
        val start = readAddress()
        val end = readAddress()
        if (start == baseSelection) base = end
        else if (start == 0 && end == 0) atEnd = true
        else found = base + start <= address && address < base + end
      }
      bf.seek(pos)
      found
    }

    /** Runs the line number program of the unit up to the instruction. The line
     *  is 0 if it is not known, or is in another file: the optimizer of Scala
     *  Native inlines methods without a record of the call.
     */
    private def lineAt(address: Long, lowPC: Long, declaredIn: Int)(implicit
        unit: CompileUnit,
        bf: BinaryFile
    ): Int = {
      if (unit.lineProgram < 0 || sections.line.isEmpty) return 0
      val section = sections.line.get
      bf.seek(section.offset + unit.lineProgram)
      val length32 = readUInt32()
      val is64 = length32 == 0xffffffffL
      val length = if (is64) uint64() else length32
      val end = bf.position() + length
      val version = uint16().toInt
      if (version < 2 || version > 4 || end > section.end) return 0

      val headerLength = readOffset(is64)
      val programStart = bf.position() + headerLength
      val minInstructionLength = uint8().toInt
      if (version >= 4)
        skipBytes(1) // operations per instruction, 1 but on VLIW
      skipBytes(1) // default_is_stmt
      val lineBase = bf.readByte().toInt
      val lineRange = uint8().toInt
      val opcodeBase = uint8().toInt
      val operands = new Array[Int](opcodeBase)
      var i = 1
      while (i < opcodeBase) {
        operands(i) = uint8().toInt
        i += 1
      }
      bf.seek(programStart)

      var pc = 0L
      var file, line = 1
      // The previous row, which describes the instructions up to this one
      var rowPC = -1L
      var rowFile, rowLine = 0
      while (bf.position() < end) {
        var isRow, isEnd = false
        val opcode = uint8().toInt
        if (opcode >= opcodeBase) {
          val adjusted = opcode - opcodeBase
          pc += (adjusted / lineRange) * minInstructionLength
          line += lineBase + adjusted % lineRange
          isRow = true
        } else
          opcode match {
            case 0 =>
              val length =
                Integer.toUnsignedLong(read_unsigned_leb128())
              val next = bf.position() + length
              uint8().toInt match {
                case LineOpcode.DW_LNE_end_sequence =>
                  isRow = true
                  isEnd = true
                case LineOpcode.DW_LNE_set_address => pc = readAddress()
                case _                             => ()
              }
              bf.seek(next)
            case LineOpcode.DW_LNS_copy       => isRow = true
            case LineOpcode.DW_LNS_advance_pc =>
              pc += Integer.toUnsignedLong(read_unsigned_leb128()) *
                minInstructionLength
            case LineOpcode.DW_LNS_advance_line => line += read_signed_leb128()
            case LineOpcode.DW_LNS_set_file     => file = read_unsigned_leb128()
            case LineOpcode.DW_LNS_const_add_pc =>
              pc += ((255 - opcodeBase) / lineRange) * minInstructionLength
            case LineOpcode.DW_LNS_fixed_advance_pc => pc += uint16().toInt
            case _                                  =>
              var i = 0
              while (i < operands(opcode)) {
                skip_leb128()
                i += 1
              }
          }
        if (isRow) {
          if (rowPC != -1L && rowPC <= address && address < pc)
            return if (rowFile == declaredIn) rowLine else 0
          rowPC = pc
          rowFile = file
          rowLine = line
          if (isEnd) {
            rowPC = -1L
            pc = 0L
            file = 1
            line = 1
          }
        }
      }
      0
    }

    /** What is known of a subprogram, some of it from the entry an out-of-line
     *  copy of an inlined subprogram refers to.
     */
    private class Declaration {
      var name = NoString
      var file, line = 0

      def read(abbrev: Abbrev, sections: Sections, depth: Int = 0)(implicit
          unit: CompileUnit,
          bf: BinaryFile
      ): Unit = {
        var linkageName, plainName = NoString
        var origin = -1L
        var i = 0
        while (i < abbrev.forms.length) {
          val form = abbrev.forms(i)
          abbrev.attributes(i) match {
            case Attribute.DW_AT_linkage_name =>
              linkageName = readString(form, sections)
            case Attribute.DW_AT_name => plainName = readString(form, sections)
            case Attribute.DW_AT_decl_file if file == 0 =>
              file = readUnsigned(form).toInt
            case Attribute.DW_AT_decl_line if line == 0 =>
              line = readUnsigned(form).toInt
            case Attribute.DW_AT_abstract_origin | Attribute.DW_AT_specification
                if form != Form.DW_FORM_ref_addr =>
              origin = unit.offset + readUnsigned(form)
            case _ => skip(form)
          }
          i += 1
        }
        if (name == NoString)
          name = if (linkageName != NoString) linkageName else plainName
        if (origin >= 0 && depth < 4) {
          val pos = bf.position()
          bf.seek(origin)
          val abbrev = unit.readAbbrev()
          if (abbrev != null) read(abbrev, sections, depth + 1)
          bf.seek(pos)
        }
      }
    }

    /** The 0-terminated string, null if there is none. */
    private def readBytes(
        offset: Long
    )(implicit bf: BinaryFile): Array[Byte] =
      if (offset == NoString) null
      else {
        bf.seek(offset)
        bf.readWhile(_ != 0) :+ 0.toByte
      }
  }

  private def readUInt32()(implicit bf: BinaryFile): Long =
    Integer.toUnsignedLong(uint32().toInt)

  private def readOffset(is64: Boolean)(implicit bf: BinaryFile): Long =
    if (is64) uint64() else readUInt32()

  private def readAddress(form: Form)(implicit
      unit: CompileUnit,
      bf: BinaryFile
  ): Long = {
    if (form != Form.DW_FORM_addr) damaged(s"address form $form")
    readAddress()
  }

  private def readAddress()(implicit
      unit: CompileUnit,
      bf: BinaryFile
  ): Long =
    if (unit.addressSize == 4) readUInt32() else uint64()

  private def readString(form: Form, sections: Sections)(implicit
      unit: CompileUnit,
      bf: BinaryFile
  ): Long = form match {
    case Form.DW_FORM_strp   => sections.str.offset + readOffset(unit.is64)
    case Form.DW_FORM_string =>
      val offset = bf.position()
      skip(form)
      offset
    case _ =>
      skip(form)
      NoString
  }

  /** Reads a constant, a reference or an offset. */
  private def readUnsigned(
      form: Form
  )(implicit unit: CompileUnit, bf: BinaryFile): Long = form match {
    case Form.DW_FORM_data1 | Form.DW_FORM_ref1      => uint8().toLong
    case Form.DW_FORM_data2 | Form.DW_FORM_ref2      => uint16().toLong
    case Form.DW_FORM_data4 | Form.DW_FORM_ref4      => readUInt32()
    case Form.DW_FORM_data8 | Form.DW_FORM_ref8      => uint64()
    case Form.DW_FORM_udata | Form.DW_FORM_ref_udata =>
      Integer.toUnsignedLong(read_unsigned_leb128())
    case Form.DW_FORM_sdata      => read_signed_leb128().toLong
    case Form.DW_FORM_sec_offset => readOffset(unit.is64)
    case _                       => damaged(s"constant form $form")
  }

  private def skip(
      form: Form
  )(implicit unit: CompileUnit, bf: BinaryFile): Unit = {
    import Form._
    form match {
      case DW_FORM_flag_present                              =>
      case DW_FORM_data1 | DW_FORM_ref1 | DW_FORM_flag       => skipBytes(1)
      case DW_FORM_data2 | DW_FORM_ref2                      => skipBytes(2)
      case DW_FORM_data4 | DW_FORM_ref4                      => skipBytes(4)
      case DW_FORM_data8 | DW_FORM_ref8 | DW_FORM_ref_sig8   => skipBytes(8)
      case DW_FORM_udata | DW_FORM_sdata | DW_FORM_ref_udata =>
        skip_leb128()
      case DW_FORM_strp | DW_FORM_sec_offset =>
        skipBytes(if (unit.is64) 8 else 4)
      case DW_FORM_addr     => skipBytes(unit.addressSize)
      case DW_FORM_ref_addr =>
        // The size of an address in version 2
        if (unit.version == 2) skipBytes(unit.addressSize)
        else skipBytes(if (unit.is64) 8 else 4)
      case DW_FORM_string                  => while (bf.readByte() != 0) {}
      case DW_FORM_exprloc | DW_FORM_block =>
        skipBytes(Integer.toUnsignedLong(read_unsigned_leb128()))
      case DW_FORM_block1   => skipBytes(uint8().toLong)
      case DW_FORM_block2   => skipBytes(uint16().toLong)
      case DW_FORM_block4   => skipBytes(readUInt32())
      case DW_FORM_indirect => skip(read_unsigned_leb128())
      case _                => damaged(s"unsupported form $form")
    }
  }

  def skip_leb128()(implicit bf: BinaryFile): Unit =
    while ((bf.readByte() & 0x80) != 0) {}

  def read_unsigned_leb128()(implicit bf: BinaryFile): Int = {
    var result = 0
    var shift = 0
    var byte = 0
    while ({
      byte = bf.readByte().toInt
      if (shift < 32) result |= (byte & 0x7f) << shift
      shift += 7
      (byte & 0x80) != 0
    }) {}
    result
  }

  def read_signed_leb128()(implicit bf: BinaryFile): Int = {
    var result = 0
    var shift = 0
    var byte = 0
    while ({
      byte = bf.readByte().toInt
      if (shift < 32) result |= (byte & 0x7f) << shift
      shift += 7
      (byte & 0x80) != 0
    }) {}
    if (shift < 32 && (byte & 0x40) != 0) result |= -(1 << shift)
    result
  }

  private object LineOpcode {
    final val DW_LNS_copy = 1
    final val DW_LNS_advance_pc = 2
    final val DW_LNS_advance_line = 3
    final val DW_LNS_set_file = 4
    final val DW_LNS_const_add_pc = 8
    final val DW_LNS_fixed_advance_pc = 9

    final val DW_LNE_end_sequence = 1
    final val DW_LNE_set_address = 2
  }

  type Attribute = Int
  object Attribute {
    final val DW_AT_sibling = 0x01
    final val DW_AT_location = 0x02
    final val DW_AT_name = 0x03
    final val DW_AT_ordering = 0x09
    final val DW_AT_byte_size = 0x0b
    final val DW_AT_bit_offset = 0x0c
    final val DW_AT_bit_size = 0x0d
    final val DW_AT_stmt_list = 0x10
    final val DW_AT_low_pc = 0x11
    final val DW_AT_high_pc = 0x12
    final val DW_AT_language = 0x13
    final val DW_AT_discr_value = 0x15
    final val DW_AT_visibility = 0x16
    final val DW_AT_import = 0x17
    final val DW_AT_string_length = 0x19
    final val DW_AT_common_reference = 0x1a
    final val DW_AT_comp_dir = 0x1b
    final val DW_AT_const_value = 0x1c
    final val DW_AT_containing_type = 0x1d
    final val DW_AT_default_value = 0x1e
    final val DW_AT_inline = 0x20
    final val DW_AT_is_optional = 0x21
    final val DW_AT_lower_bound = 0x22
    final val DW_AT_producer = 0x25
    final val DW_AT_prototyped = 0x27
    final val DW_AT_return_addr = 0x2a
    final val DW_AT_start_scope = 0x2c
    final val DW_AT_stride_size = 0x2e
    final val DW_AT_upper_bound = 0x2f
    final val DW_AT_abstract_origin = 0x31
    final val DW_AT_accessibility = 0x32
    final val DW_AT_address_class = 0x33
    final val DW_AT_artificial = 0x34
    final val DW_AT_base_types = 0x35
    final val DW_AT_calling_convention = 0x36
    final val DW_AT_count = 0x37
    final val DW_AT_data_member_location = 0x38
    final val DW_AT_decl_column = 0x39
    final val DW_AT_decl_file = 0x3a
    final val DW_AT_decl_line = 0x3b
    final val DW_AT_declaration = 0x3c
    final val DW_AT_specification = 0x47
    final val DW_AT_ranges = 0x55
    final val DW_AT_call_file = 0x58
    final val DW_AT_call_line = 0x59
    final val DW_AT_linkage_name = 0x6e
  }

  // DWARF v4 specification 7.5.4 describes

  type Form = Int
  object Form {
    final val DW_FORM_addr = 0x01
    final val DW_FORM_block2 = 0x03
    final val DW_FORM_block4 = 0x04
    final val DW_FORM_data2 = 0x05
    final val DW_FORM_data4 = 0x06
    final val DW_FORM_data8 = 0x07
    final val DW_FORM_string = 0x08
    final val DW_FORM_block = 0x09
    final val DW_FORM_block1 = 0x0a
    final val DW_FORM_data1 = 0x0b
    final val DW_FORM_flag = 0x0c
    final val DW_FORM_sdata = 0x0d
    final val DW_FORM_strp = 0x0e
    final val DW_FORM_udata = 0x0f
    final val DW_FORM_ref_addr = 0x10
    final val DW_FORM_ref1 = 0x11
    final val DW_FORM_ref2 = 0x12
    final val DW_FORM_ref4 = 0x13
    final val DW_FORM_ref8 = 0x14
    final val DW_FORM_ref_udata = 0x15
    final val DW_FORM_indirect = 0x16
    final val DW_FORM_sec_offset = 0x17
    final val DW_FORM_exprloc = 0x18
    final val DW_FORM_flag_present = 0x19
    final val DW_FORM_ref_sig8 = 0x20
  }

  type Tag = Int
  object Tag {
    final val DW_TAG_array_type = 0x01
    final val DW_TAG_class_type = 0x02
    final val DW_TAG_entry_point = 0x03
    final val DW_TAG_enumeration_type = 0x04
    final val DW_TAG_formal_parameter = 0x05
    final val DW_TAG_imported_declaration = 0x08
    final val DW_TAG_label = 0x0a
    final val DW_TAG_lexical_block = 0x0b
    final val DW_TAG_member = 0x0d
    final val DW_TAG_pointer_type = 0x0f
    final val DW_TAG_reference_type = 0x10
    final val DW_TAG_compile_unit = 0x11
    final val DW_TAG_string_type = 0x12
    final val DW_TAG_structure_type = 0x13
    final val DW_TAG_subroutine_type = 0x15
    final val DW_TAG_typedef = 0x16
    final val DW_TAG_union_type = 0x17
    final val DW_TAG_unspecified_parameters = 0x18
    final val DW_TAG_variant = 0x19
    final val DW_TAG_common_block = 0x1a
    final val DW_TAG_common_inclusion = 0x1b
    final val DW_TAG_inheritance = 0x1c
    final val DW_TAG_inlined_subroutine = 0x1d
    final val DW_TAG_module = 0x1e
    final val DW_TAG_ptr_to_member_type = 0x1f
    final val DW_TAG_set_type = 0x20
    final val DW_TAG_subrange_type = 0x21
    final val DW_TAG_with_stmt = 0x22
    final val DW_TAG_access_declaration = 0x23
    final val DW_TAG_base_type = 0x24
    final val DW_TAG_catch_block = 0x25
    final val DW_TAG_const_type = 0x26
    final val DW_TAG_constant = 0x27
    final val DW_TAG_enumerator = 0x28
    final val DW_TAG_file_type = 0x29
    final val DW_TAG_friend = 0x2a
    final val DW_TAG_namelist = 0x2b
    final val DW_TAG_namelist_item = 0x2c
    final val DW_TAG_packed_type = 0x2d
    final val DW_TAG_subprogram = 0x2e
    final val DW_TAG_template_type_param = 0x2f
  }
}
