package scala.scalanative.nio.fs.windows

import java.nio.charset.StandardCharsets

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorCodes.ERROR_SUCCESS
import scala.scalanative.windows.WinRegApi._
import scala.scalanative.windows.WinRegApiExt._
import scala.scalanative.windows.{DWord, WChar}

/** Content types registered in `HKEY_CLASSES_ROOT\.ext`. */
private[fs] object RegistryContentTypes {
  // A content type has at most 255 characters (RFC 6838)
  private final val MaxLength = 256

  def contentTypeOf(fileName: String): String = {
    val dot = fileName.lastIndexOf('.')
    if (dot < 0 || dot == fileName.length() - 1) null
    else
      Zone.acquire { implicit z =>
        val value = stackalloc[WChar](MaxLength)
        val size = stackalloc[DWord]()
        !size = (MaxLength * 2).toUInt
        val status = RegGetValueW(
          HKEY_CLASSES_ROOT,
          toCWideStringUTF16LE(fileName.substring(dot)),
          toCWideStringUTF16LE("Content Type"),
          RRF_RT_REG_SZ,
          null,
          value.asInstanceOf[CVoidPtr],
          size
        )
        if (status == ERROR_SUCCESS)
          fromCWideString(value, StandardCharsets.UTF_16LE)
        else null
      }
  }
}
