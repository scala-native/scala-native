package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.unsafe._

class SymbolFormatterTest {
  @Test def acceptsDecoratedAndUndecoratedMangledNames(): Unit = {
    val className = stackalloc[Byte](256)
    val methodName = stackalloc[Byte](256)
    val fileName = stackalloc[Byte](512)
    val line = stackalloc[Int]()

    Seq(c"_SM3fooD3baruEO", c"__SM3fooD3baruEO", c"SM3fooD3baruEO")
      .foreach { symbol =>
        ffi.memset(className.rawptr, 0, Intrinsics.castIntToRawSize(256))
        ffi.memset(methodName.rawptr, 0, Intrinsics.castIntToRawSize(256))
        SymbolFormatter.asyncSafeFromSymbol(
          symbol,
          className,
          methodName,
          fileName,
          line
        )
        assertEquals("foo", fromCString(className))
        assertEquals("bar", fromCString(methodName))
      }
  }

  @Test def truncatesNamesToTheBuffers(): Unit = {
    val capacity = 16
    val names = stackalloc[Byte](3 * capacity)
    val className = names
    val methodName = className + capacity
    val guard = methodName + capacity
    ffi.memset(guard.rawptr, 'g', Intrinsics.castIntToRawSize(capacity))
    val owner = "o" * 300
    val method = "m" * 300
    Zone.acquire { implicit z =>
      SymbolFormatter.fromSymbol(
        toCString(s"_SM${owner.length}${owner}D${method.length}${method}E"),
        className,
        methodName,
        capacity
      )
      assertEquals(owner.take(capacity - 1), fromCString(className))
      assertEquals(method.take(capacity - 1), fromCString(methodName))

      SymbolFormatter.fromSymbol(
        toCString("x" * 300),
        className,
        methodName,
        capacity
      )
      assertEquals("<none>", fromCString(className))
      assertEquals("x" * (capacity - 1), fromCString(methodName))
      assertTrue((0 until capacity).forall(guard(_) == 'g'))
    }
  }
}
