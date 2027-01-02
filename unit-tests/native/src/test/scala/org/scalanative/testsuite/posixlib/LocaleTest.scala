package org.scalanative.testsuite.posixlib

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{AfterClass, BeforeClass, Test}

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.errno.errno
import scala.scalanative.posix.langinfo.{CODESET, nl_langinfo_l}
import scala.scalanative.posix.locale._
import scala.scalanative.posix.localeOps._
import scala.scalanative.posix.{stdlib, string}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object LocaleTest {
  var savedLocale: Option[CString] = None

  @BeforeClass
  def beforeClass(): Unit = {
    assumeTrue(
      "locale.scala is not implemented on Windows",
      !LinktimeInfo.isWindows
    )

    if (!LinktimeInfo.isWindows) {
      ProcessLocale.acquire()
      val entryLocale = setlocale(LC_ALL, null)
      assertNotNull(
        "setlocale() could not determine locale at start of test.",
        entryLocale
      )

      // Save before setlocale() calls overwrite static buffer returned.
      savedLocale = Some(string.strdup(entryLocale)) // note: no CString

      val currentLocale = {
        // macOS and recent (circa 2024) Ubuntu Linux
        val en_US_UTF8 = setlocale(LC_ALL, c"en_US.UTF-8")

        if (en_US_UTF8 != null) en_US_UTF8
        else {
          val en_US_utf8 = setlocale(LC_ALL, c"en_US.utf8") // older Linux
          if (en_US_UTF8 != null) en_US_utf8
          else {
            setlocale(LC_ALL, c"en_US") // last chance fallback.
            // an "assumeTrue" in caller will warn, not fail, on null locale.
          }
        }
      }

      if (currentLocale == null) {
        savedLocale = None // Oops, no change! Nothing to restore.
      }
    }
  }

  @AfterClass
  def afterClass(): Unit = {
    if (!LinktimeInfo.isWindows) try {
      savedLocale.map { sl =>
        errno = 0
        // restore Locale as recorded on entry
        val restoredLocale = setlocale(LC_ALL, sl)

        stdlib.free(sl)

        if (restoredLocale == null)
          fail("setlocale() was unable to restore the locale.")
      }
    } finally ProcessLocale.release()
  }
}

// See also MonetaryTest.scala where number of locale methods are exercised.

class LocaleTest {

  import LocaleTest.savedLocale

  // Issue #5736
  @Test def lcMasksAreDistinctCategoryBits(): Unit = {
    if (!LinktimeInfo.isWindows) {
      val masks = Seq(
        "LC_COLLATE_MASK" -> LC_COLLATE_MASK,
        "LC_CTYPE_MASK" -> LC_CTYPE_MASK,
        "LC_MONETARY_MASK" -> LC_MONETARY_MASK,
        "LC_MESSAGES_MASK" -> LC_MESSAGES_MASK,
        "LC_NUMERIC_MASK" -> LC_NUMERIC_MASK,
        "LC_TIME_MASK" -> LC_TIME_MASK
      )

      for ((name, mask) <- masks) {
        assertNotEquals(s"$name is zero", 0, mask)
        assertEquals(s"$name is not a single bit", 1, Integer.bitCount(mask))
        assertEquals(
          s"LC_ALL_MASK does not include $name",
          mask,
          LC_ALL_MASK & mask
        )
      }

      assertEquals(
        "LC_*_MASK values are not distinct",
        masks.size,
        masks.map(_._2).distinct.size
      )
    }
  }

  // Issue #5736
  @Test def newlocaleWithLcCtypeMaskSetsCodeset(): Unit = {
    if (!LinktimeInfo.isWindows) {
      val locale = Seq(c"en_US.UTF-8", c"en_US.utf8", c"C.UTF-8").iterator
        .map { name =>
          errno = 0
          newlocale(LC_CTYPE_MASK, name, null)
        }
        .find(_ != null)
        .orNull

      assumeTrue("newlocale() found no UTF-8 locale", locale != null)

      def codesetOf(loc: locale_t): String =
        fromCString(nl_langinfo_l(CODESET, loc))

      val utf8Codeset = codesetOf(locale)
      assertTrue(
        s"unexpected LC_CTYPE codeset: $utf8Codeset",
        utf8Codeset.equalsIgnoreCase("UTF-8") ||
          utf8Codeset.equalsIgnoreCase("utf8")
      )

      // Replacing only LC_CTYPE of a UTF-8 base must change the codeset.
      // With a wrong mask another category is replaced and the codeset stays.
      // On success newlocale() takes ownership of the base locale.
      errno = 0
      val cLocale = newlocale(LC_CTYPE_MASK, c"C", locale)
      if (cLocale == null) {
        freelocale(locale)
        fail(s"newlocale(LC_CTYPE_MASK, C, base) failed, errno: $errno")
      }

      try {
        // musl's C locale may still report UTF-8. Bionic's nl_langinfo_l()
        // ignores its locale argument and reads the thread locale.
        if (!LinktimeInfo.isMusl && !LinktimeInfo.isAndroid) {
          val cCodeset = codesetOf(cLocale)
          assertNotEquals(
            "LC_CTYPE_MASK did not replace the LC_CTYPE category",
            utf8Codeset,
            cCodeset
          )
        }
      } finally {
        freelocale(cLocale)
      }
    }
  }

  @Test def localeconv_Using_en_US(): Unit = {

    // musl reports setlocale(en_US) as successful but populates only
    // C-equivalent locale data
    assumeFalse(
      "musl ships only C-equivalent locale data for en_US",
      LinktimeInfo.isMusl
    )

    // Multi-arch CI tests do not have an en_US locale; warn not fail
    assumeTrue(
      "setlocale() failed to set an en_US test locale",
      savedLocale.isDefined
    )

    def verifyGrouping(grouping: String, categoryName: String): Unit = {
      // pre-condition: categoryName is not null.

      val context = s"${categoryName} grouping"

      if (grouping == null)
        fail(s"${context} is null.")

      val len = grouping.length

      len match {
        case 1 | 2 =>
          val expected = 3 // e.g. 1,000,000
          for (index <- 0 until len) {
            assertEquals(
              s"${context} len: ${len} index: ${index}",
              expected,
              grouping(index).toInt
            )
          }

        case _ =>
          fail("expected length of 1 or 2, got: ${len}")
      }
    }

    // Bionic accepts en_US but provides C-equivalent numeric/monetary data.
    // Check that representation instead of assuming glibc's locale database.
    if (LinktimeInfo.isAndroid) {
      val currentLconv = localeconv()
      assertEquals(".", fromCString(currentLconv.decimal_point))
      assertEquals("", fromCString(currentLconv.thousands_sep))
      assertEquals("", fromCString(currentLconv.grouping))
      assertEquals("", fromCString(currentLconv.int_curr_symbol))
      assertEquals("", fromCString(currentLconv.currency_symbol))
    }

    // OpenBSD support of locale quite incomplete, it never changes
    // LC_NUMERIC and LC_MONETARY that means that it always returns
    // the same value with C locale.
    if (!LinktimeInfo.isWindows && !LinktimeInfo.isOpenBSD &&
        !LinktimeInfo.isAndroid) {
      val currentLconv = localeconv() // documented as always succeeds.

      assertEquals(
        "US decimal_point",
        ".",
        fromCString(currentLconv.decimal_point)
      )

      assertEquals(
        "US thousands_sep",
        ",",
        fromCString(currentLconv.thousands_sep)
      )

      /* Skip grouping testing on FreeBSD. There is some long-standing
       * discussion that FreeBSD does not use POSIX compliant values.
       * Do not test for an exact value that is known to be buggy.
       * The is to reduce them maintenance headache & cost if that
       * bug ever gets fixed.
       */

      if (!LinktimeInfo.isFreeBSD && !LinktimeInfo.isNetBSD) {
        // same as command line: "locale LC_NUMERIC"
        verifyGrouping(fromCString(currentLconv.grouping), "LC_NUMERIC")
      }

      assertEquals(
        "US int_curr_symbol",
        "USD ",
        fromCString(currentLconv.int_curr_symbol)
      )

      assertEquals(
        "US currency_symbol",
        "$",
        fromCString(currentLconv.currency_symbol)
      )

      assertEquals(
        "US mon_decimal_point",
        ".",
        fromCString(currentLconv.mon_decimal_point)
      )

      assertEquals(
        "US mon_thousands_sep",
        ",",
        fromCString(currentLconv.mon_thousands_sep)
      )

      // See "skip "FreeBSD"" comment before US grouping check above.
      if (!LinktimeInfo.isFreeBSD && !LinktimeInfo.isNetBSD) {
        // same as command line: "locale LC_MONETARY"
        verifyGrouping(fromCString(currentLconv.mon_grouping), "LC_MONETARY")
      }

      assertEquals(
        "US positive_sign",
        "",
        fromCString(currentLconv.positive_sign)
      )

      assertEquals(
        "US negative_sign",
        "-",
        fromCString(currentLconv.negative_sign)
      )

      assertEquals("US int_frac_digits", 2, currentLconv.int_frac_digits)

      assertEquals("US frac_digits", 2, currentLconv.frac_digits)

      assertEquals("US p_cs_precedes", 1, currentLconv.p_cs_precedes)

      assertEquals("US p_sep_by_space", 0, currentLconv.p_sep_by_space)

      assertEquals("US n_cs_precedes", 1, currentLconv.n_cs_precedes)

      assertEquals("US n_sep_by_space", 0, currentLconv.n_sep_by_space)

      assertEquals("US p_sign_posn", 1, currentLconv.p_sign_posn)

      assertEquals("US n_sign_posn", 1, currentLconv.n_sign_posn)

      assertEquals("US int_p_cs_precedes", 1, currentLconv.int_p_cs_precedes)

      assertEquals("US int_n_cs_precedes", 1, currentLconv.int_n_cs_precedes)

      if (LinktimeInfo.isLinux) {
        assertEquals(
          "US int_p_sep_by_space",
          1,
          currentLconv.int_p_sep_by_space
        )

        assertEquals(
          "US int_n_sep_by_space",
          1,
          currentLconv.int_n_sep_by_space
        )
      } else {
        assertEquals(
          "US int_p_sep_by_space",
          0,
          currentLconv.int_p_sep_by_space
        )
        assertEquals(
          "US int_n_sep_by_space",
          0,
          currentLconv.int_n_sep_by_space
        )
      }

      assertEquals("US int_p_sign_posn", 1, currentLconv.int_p_sign_posn)

      assertEquals("US int_n_sign_posn", 1, currentLconv.int_n_sign_posn)
    }
  }
}
