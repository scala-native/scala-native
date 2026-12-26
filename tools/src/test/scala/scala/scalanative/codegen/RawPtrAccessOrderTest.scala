package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.nir

/** Memory orders of lowered raw pointer accesses: `Intrinsics` loads and
 *  stores, and `Ptr` dereferences.
 */
class RawPtrAccessOrderTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|import scala.scalanative.runtime.{RawPtr, toRawPtr}
         |import scala.scalanative.runtime.Intrinsics.{stackalloc => _, _}
         |import scala.scalanative.unsafe._
         |
         |class Box { @volatile var v: Int = 0 }
         |object Main {
         |  @noinline def touch(
         |      raw: RawPtr,
         |      longs: Ptr[Long],
         |      ptrs: Ptr[Ptr[Byte]],
         |      b: Box
         |  ): Int = {
         |    storeInt(raw, loadInt(raw) + 1)
         |    storeByte(elemRawPtr(raw, castIntToRawSize(4)), 1)
         |    storeBoolean(raw, !loadBoolean(raw))
         |    storeDouble(raw, loadDouble(raw) * 2)
         |    storeRawSize(raw, loadRawSize(raw))
         |    !longs = !longs * 3L
         |    longs(1) = longs(2)
         |    storeRawPtr(raw, loadRawPtr(raw))
         |    !ptrs = ptrs(1)
         |    storeObject(raw, loadObject(raw))
         |    b.v = b.v + 1
         |    loadInt(raw)
         |  }
         |  def main(args: Array[String]): Unit = {
         |    val longs = stackalloc[Long](4)
         |    val ptrs = stackalloc[Ptr[Byte]](2)
         |    println(touch(toRawPtr(longs), longs, ptrs, new Box))
         |  }
         |}""".stripMargin
  )

  /** (type, memory order) of every load and store of `Main.touch`. */
  private def accesses: Seq[(nir.Type, Option[nir.MemoryOrder])] =
    lowered("Main", source, _.withMultithreading(true)) { defns =>
      val touch = defns.collectFirst {
        case defn: nir.Defn.Define if defn.name.show.contains("touch") => defn
      }
      assertTrue("Main.touch not found", touch.isDefined)
      touch.get.insts.collect {
        case nir.Inst.Let(_, nir.Op.Load(ty, _, order), _)     => (ty, order)
        case nir.Inst.Let(_, nir.Op.Store(ty, _, _, order), _) => (ty, order)
      }
    }

  /** The LLVM IR lines of `Main.touch`. */
  private def touchIR(multithreading: Boolean): Seq[String] =
    codegen(
      entry = "Main",
      sources = source,
      setupConfig = _.withMultithreading(multithreading)
    ) {
      case (_, _, outfiles) =>
        val lines = outfiles
          .filter(_.toString.endsWith(".ll"))
          .flatMap(p => new String(Files.readAllBytes(p), UTF_8).linesIterator)
        val body = lines
          .dropWhile(l => !(l.startsWith("define ") && l.contains("touch")))
          .takeWhile(_ != "}")
        assertTrue("Main.touch not found in IR", body.nonEmpty)
        body
    }

  @Test def primitivesAndPointersArePlainReferencesUnordered(): Unit = {
    val all = accesses
    val plain = Seq(
      nir.Type.Byte,
      nir.Type.Int,
      nir.Type.Long,
      nir.Type.Double,
      nir.Type.Size,
      nir.Type.Ptr
    )
    for (ty <- plain) assertTrue(ty.show, all.contains((ty, None)))
    // Only `loadObject` and `storeObject`
    val unordered = all.collect {
      case (ty, Some(nir.MemoryOrder.Unordered)) => ty
    }
    assertEquals(all.mkString("\n"), 2, unordered.size)
    assertTrue(unordered.forall(_.isInstanceOf[nir.Type.RefKind]))
    // The load and the store of the volatile field
    assertEquals(
      2,
      all.count(_ == ((nir.Type.Int, Some(nir.MemoryOrder.SeqCst))))
    )
    // Raw booleans are still accessed as bytes
    assertFalse(all.exists(_._1 == nir.Type.Bool))
  }

  @Test def multithreadedIRHasAtomicsOnlyForReferencesAndVolatiles(): Unit = {
    val atomics = touchIR(multithreading = true)
      .filter(l => l.contains("load atomic") || l.contains("store atomic"))
    // Only `loadObject` and `storeObject`
    val unordered = atomics.filter(_.contains(" unordered"))
    assertEquals(atomics.mkString("\n"), 2, unordered.size)
    for (l <- unordered)
      assertTrue(
        l,
        l.contains("load atomic ptr") || l.contains("store atomic ptr")
      )
    // The load and the store of the volatile field
    assertEquals(
      atomics.mkString("\n"),
      2,
      atomics.count(_.contains(" seq_cst"))
    )
  }

  @Test def singleThreadedIRHasNoAtomics(): Unit = {
    val ir = touchIR(multithreading = false)
    assertTrue(ir.mkString("\n"), ir.exists(_.contains(" load ")))
    assertFalse(ir.mkString("\n"), ir.exists(_.contains("atomic")))
  }
}
