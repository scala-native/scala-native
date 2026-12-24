// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import scala.scalanative.codegen.llvm.ir.{BitcodeCodes => Code}

/** A growable array of bytes. */
private[ir] final class ByteBuf(initial: Int = 256) {
  private var data = new Array[Byte](math.max(initial, 16))
  private var count = 0

  def size: Int = count
  def array: Array[Byte] = data
  def apply(i: Int): Byte = data(i)

  def ensure(extra: Int): Unit =
    if (count + extra > data.length)
      data = java.util.Arrays.copyOf(data, math.max(data.length * 2, count + extra))

  def +=(b: Int): Unit = {
    if (count == data.length) ensure(1)
    data(count) = b.toByte
    count += 1
  }

  def ++=(bytes: Array[Byte], offset: Int, length: Int): Unit = {
    ensure(length)
    System.arraycopy(bytes, offset, data, count, length)
    count += length
  }

  /** Appends `s` in UTF-8, unpaired surrogates as `?` as Java's encoder writes them; returns the number of bytes. */
  def utf8(s: String): Int = {
    val n = s.length
    ensure(n)
    var i = 0
    while (i < n && s.charAt(i) < 0x80) {
      data(count + i) = s.charAt(i).toByte
      i += 1
    }
    if (i == n) { count += n; n }
    else {
      count += i
      val rest = s.substring(i).getBytes(java.nio.charset.StandardCharsets.UTF_8)
      this ++= (rest, 0, rest.length)
      i + rest.length
    }
  }

  /** Appends the 4 bytes of `word`, least significant first. */
  def putIntLE(word: Int): Unit = {
    ensure(4)
    data(count) = word.toByte
    data(count + 1) = (word >>> 8).toByte
    data(count + 2) = (word >>> 16).toByte
    data(count + 3) = (word >>> 24).toByte
    count += 4
  }

  def clear(): Unit = count = 0
}

/** Writes LLVM's bitstream container: fixed-width, VBR and char6 fields, blobs, abbreviations, the BLOCKINFO block and
 *  nested blocks whose length is patched in when they end. It knows nothing about LLVM IR.
 *
 *  Records are built in [[record]], then emitted; nothing is allocated per record.
 */
private[ir] final class BitstreamWriter(initialBytes: Int = 1 << 16) {
  import BitstreamWriter._

  private val out = new ByteBuf(initialBytes)
  // Bits not yet written, the first in the lowest bits
  private var pending = 0L
  private var pendingBits = 0
  private var codeWidth = 2
  // The abbreviations of the current block: those of BLOCKINFO for it, then its own; null if none
  private var infoAbbrevs: mutable.ArrayBuffer[Abbreviation] = null
  private var ownAbbrevs: mutable.ArrayBuffer[Abbreviation] = null

  // The enclosing blocks: where each one's length goes, its code width and abbreviations
  private val blockLengthAt = new IntBuf(8)
  private val blockCodeWidth = new IntBuf(8)
  private val blockAbbrevs = mutable.ArrayBuffer.empty[mutable.ArrayBuffer[Abbreviation]]

  // Abbreviations defined in BLOCKINFO, by block id
  private val blockInfo = mutable.LongMap.empty[mutable.ArrayBuffer[Abbreviation]]
  private var blockInfoTarget = -1

  /** The fields of the next record. */
  val record = new LongBuf(64)

  /** The position of the next bit. */
  def bitPosition: Long = out.size.toLong * 8 + pendingBits

  def emit(value: Long, width: Int): Unit = if (width > 0) {
    pending |= (value & (-1L >>> (64 - width))) << pendingBits
    pendingBits += width
    if (pendingBits >= 32) {
      writeWord(pending.toInt)
      pending >>>= 32
      pendingBits -= 32
    }
  }

  /** `value`, unsigned, in chunks of `width` - 1 bits. */
  def emitVBR(value: Long, width: Int): Unit = {
    val threshold = 1L << (width - 1)
    if (value >= 0 && value < threshold) emit(value, width)
    else {
      var v = value
      while (java.lang.Long.compareUnsigned(v, threshold) >= 0) {
        emit((v & (threshold - 1)) | threshold, width)
        v >>>= width - 1
      }
      emit(v, width)
    }
  }

  private def writeWord(word: Int): Unit = out.putIntLE(word)

  def alignToWord(): Unit = if (pendingBits > 0) {
    writeWord(pending.toInt)
    pending = 0L
    pendingBits = 0
  }

  /** ORs `value` into the 32 zero bits at `bitPos`, which must already be flushed. */
  def backpatchWord(bitPos: Long, value: Int): Unit = {
    var i = (bitPos >>> 3).toInt
    val shift = (bitPos & 7).toInt
    var v = (value & 0xffffffffL) << shift
    var remaining = 32 + shift
    while (remaining > 0) {
      out.array(i) = (out.array(i) | v.toInt).toByte
      v >>>= 8
      i += 1
      remaining -= 8
    }
  }

  // Blocks

  def enterBlock(blockId: Code.Block, newCodeWidth: Int): Unit = {
    emit(Code.Abbrev.EnterSubblock, codeWidth)
    emitVBR(blockId, Code.Width.BlockId)
    emitVBR(newCodeWidth, Code.Width.CodeLength)
    alignToWord()
    blockLengthAt += out.size
    writeWord(0)
    blockCodeWidth += codeWidth
    blockAbbrevs += infoAbbrevs
    blockAbbrevs += ownAbbrevs
    codeWidth = newCodeWidth
    infoAbbrevs = blockInfo.getOrNull(blockId)
    ownAbbrevs = null
  }

  def exitBlock(): Unit = {
    emit(Code.Abbrev.EndBlock, codeWidth)
    alignToWord()
    val at = blockLengthAt.removeLast()
    val words = (out.size - at) / 4 - 1
    backpatchWord(at.toLong * 8, words)
    codeWidth = blockCodeWidth.removeLast()
    ownAbbrevs = blockAbbrevs.remove(blockAbbrevs.size - 1)
    infoAbbrevs = blockAbbrevs.remove(blockAbbrevs.size - 1)
  }

  private def infoCount: Int = if (infoAbbrevs == null) 0 else infoAbbrevs.size

  private def abbreviation(id: Code.Abbrev): Abbreviation = {
    val i = id - Code.Abbrev.FirstApplication
    val n = infoCount
    if (i < n) infoAbbrevs(i) else ownAbbrevs(i - n)
  }

  // Abbreviations

  private def emitAbbreviation(a: Abbreviation): Unit = {
    emit(Code.Abbrev.DefineAbbrev, codeWidth)
    emitVBR(a.length, Code.Width.AbbrevOperandCount)
    var i = 0
    while (i < a.length) {
      val op = a(i)
      val kind: Op = (op >>> 32).toInt
      val v = op & 0xffffffffL
      if (kind == Op.Literal) {
        emit(1, Code.Width.AbbrevIsLiteral)
        emitVBR(v, Code.Width.AbbrevLiteral)
      } else {
        emit(0, Code.Width.AbbrevIsLiteral)
        emit(kind, Code.Width.AbbrevEncoding)
        if (kind == Op.Fixed || kind == Op.VBR) emitVBR(v, Code.Width.AbbrevEncodingData)
      }
      i += 1
    }
  }

  /** Defines an abbreviation in the current block, returns its id. */
  def defineAbbrev(a: Abbreviation): Code.Abbrev = {
    emitAbbreviation(a)
    if (ownAbbrevs == null) ownAbbrevs = mutable.ArrayBuffer.empty[Abbreviation]
    ownAbbrevs += a
    Code.Abbrev.FirstApplication + infoCount + ownAbbrevs.size - 1
  }

  def enterBlockInfo(): Unit = {
    enterBlock(Code.Block.BlockInfo, Code.Width.BlockInfoCodeLength)
    blockInfoTarget = -1
  }

  /** Defines an abbreviation for every block `blockId` entered from now on, returns its id. */
  def defineBlockInfoAbbrev(blockId: Code.Block, a: Abbreviation): Code.Abbrev = {
    if (blockId != blockInfoTarget) {
      record.clear()
      record += blockId
      emitRecord(Code.BlockInfo.SetBid)
      blockInfoTarget = blockId
    }
    emitAbbreviation(a)
    val list = blockInfo.getOrElseUpdate(blockId, mutable.ArrayBuffer.empty[Abbreviation])
    list += a
    Code.Abbrev.FirstApplication + list.size - 1
  }

  // Records

  /** Emits [[record]] as record `code`, with the abbreviation `abbrev` if not 0, and clears it. */
  def emitRecord(code: Code.Record, abbrev: Code.Abbrev = 0): Unit = {
    val r = record
    if (abbrev == 0) {
      emit(Code.Abbrev.UnabbrevRecord, codeWidth)
      emitVBR(code, Code.Width.UnabbrevField)
      emitVBR(r.size, Code.Width.UnabbrevField)
      var i = 0
      while (i < r.size) { emitVBR(r(i), Code.Width.UnabbrevField); i += 1 }
    } else {
      emit(abbrev, codeWidth)
      val ops = abbreviation(abbrev)
      emitScalar(ops(0), code)
      var i = 1
      var field = 0
      while (i < ops.length) {
        val op = ops(i)
        if ((op >>> 32).toInt == Op.Array) {
          // The rest of the fields, each as the next operand says
          val elem = ops(i + 1)
          emitVBR(r.size - field, Code.Width.ArrayLength)
          while (field < r.size) { emitScalar(elem, r(field)); field += 1 }
          i = ops.length
        } else {
          emitScalar(op, r(field))
          field += 1
          i += 1
        }
      }
      if (field != r.size)
        throw new IllegalStateException(s"record $code has ${r.size} fields, its abbreviation $field")
    }
    r.clear()
  }

  /** Emits [[record]] followed by a blob of `length` bytes from `blob` with the abbreviation `abbrev`, whose last
   *  operand is the blob, and clears it.
   */
  def emitRecordWithBlob(code: Code.Record, abbrev: Code.Abbrev, blob: Array[Byte], length: Int): Unit = {
    val r = record
    emit(abbrev, codeWidth)
    val ops = abbreviation(abbrev)
    emitScalar(ops(0), code)
    var i = 1
    while (i < ops.length - 1) {
      emitScalar(ops(i), r(i - 1))
      i += 1
    }
    emitVBR(length, Code.Width.BlobLength)
    alignToWord()
    out ++= (blob, 0, length)
    while ((out.size & 3) != 0) out += 0
    r.clear()
  }

  private def emitScalar(op: Operand, value: Long): Unit = {
    val v = (op & 0xffffffffL).toInt
    (op >>> 32).toInt match {
      case Op.Literal =>
        if (value != v) throw new IllegalStateException(s"literal $v expected, $value found")
      case Op.Fixed => emit(value, v)
      case Op.VBR   => emitVBR(value, v)
      case Op.Char6 => emit(char6(value.toInt), Code.Width.Char6)
      case other    => throw new IllegalStateException(s"operand kind $other")
    }
  }

  /** The bytes written, the last word completed with zeros. */
  def finish(): ByteBuf = {
    assert(blockLengthAt.isEmpty, "a block is not exited")
    alignToWord()
    out
  }
}

private[ir] object BitstreamWriter {

  /** The kind of an abbreviation operand, as `BitCodeAbbrevOp::Encoding` numbers it */
  type Op = Int

  object Op {
    final val Literal = 0
    final val Fixed = 1
    final val VBR = 2
    final val Array = 3
    final val Char6 = 4
    final val Blob = 5
  }

  /** An operand of an abbreviation: its [[Op]] in the high word, its value (the literal, or the width) in the low one
   */
  type Operand = Long

  /** An abbreviation: how the fields of a record are encoded, the first operand being the record code */
  type Abbreviation = Array[Operand]

  def literal(v: Int): Operand = v & 0xffffffffL
  def fixed(width: Int): Operand = Op.Fixed.toLong << 32 | width
  def vbr(width: Int): Operand = Op.VBR.toLong << 32 | width
  val array: Operand = Op.Array.toLong << 32
  val char6Op: Operand = Op.Char6.toLong << 32
  val blob: Operand = Op.Blob.toLong << 32

  def abbrev(ops: Operand*): Abbreviation = ops.toArray

  /** Whether `c` is in char6's alphabet, `[a-zA-Z0-9._]`: names made of it take 6 bits a character, not 8. */
  def isChar6(c: Int): Boolean =
    (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '_'

  /** The 6-bit code of the char6 character: a-z are 0-25, A-Z 26-51, 0-9 52-61, `.` 62 and `_` 63. */
  def char6(c: Int): Int =
    if (c >= 'a' && c <= 'z') c - 'a'
    else if (c >= 'A' && c <= 'Z') c - 'A' + 26
    else if (c >= '0' && c <= '9') c - '0' + 52
    else if (c == '.') 62
    else if (c == '_') 63
    else throw new IllegalArgumentException(s"not a char6: $c")

  /** The number of bits of values up to `n` (`Log2_32_Ceil(n + 1)`). */
  def bitsFor(n: Long): Int = 64 - java.lang.Long.numberOfLeadingZeros(n)
}
