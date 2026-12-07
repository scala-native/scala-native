package java.lang.process

private[process] object WindowsUtils {

  // https://learn.microsoft.com/en-us/windows/win32/api/shellapi/nf-shellapi-commandlinetoargvw#remarks
  def argvToCommand(argv: java.util.Iterator[String]): String = {
    val sb = new java.lang.StringBuilder
    val sbBackslash = new java.lang.StringBuilder
    def appendBackslashes(double: Boolean): Unit = {
      val cnt = sbBackslash.length()
      if (cnt != 0) {
        sb.append(sbBackslash, 0, cnt)
        if (double) sb.append(sbBackslash, 0, cnt)
        sbBackslash.setLength(0)
      }
    }

    argv.forEachRemaining { arg =>
      if (sb.length() != 0) sb.append(' ')
      if (arg.isEmpty || arg.exists(c => c.isWhitespace || c == '"')) {
        sb.append('"')
        arg.foreach { c =>
          if (c == '\\') sbBackslash.append(c)
          else {
            val isQuote = c == '"'
            appendBackslashes(double = isQuote) // double them before a quote
            if (isQuote) sb.append('\\') // escape the quote
            sb.append(c)
          }
        }
        appendBackslashes(double = true) // if trailing
        sb.append('"')
      } else sb.append(arg)
    }

    sb.toString
  }

  // CreateProcess ignores trailing dots and spaces when matching the extension
  def isBatchFile(program: String): Boolean = {
    val name = stripTrailingDotsAndSpaces(program)
    val ext = name.length() - 4
    name.regionMatches(true, ext, ".bat", 0, 4) ||
      name.regionMatches(true, ext, ".cmd", 0, 4)
  }

  def stripTrailingDotsAndSpaces(name: String): String = {
    var end = name.length()
    while (end > 0 && { val c = name.charAt(end - 1); c == '.' || c == ' ' })
      end -= 1
    name.substring(0, end)
  }

  /* Throws IllegalArgumentException for arguments cmd.exe cannot receive
   * literally.
   */
  def batchCommand(
      cmdExe: String,
      batchFile: String,
      argv: java.util.Iterator[String]
  ): String = {
    val sb = new java.lang.StringBuilder()
    sb.append('"').append(cmdExe).append("\" /d /e:ON /v:OFF /s /c \"")
    appendBatchArg(sb, batchFile, forceQuotes = true)
    argv.forEachRemaining { arg =>
      sb.append(' ')
      appendBatchArg(sb, arg, forceQuotes = false)
    }
    sb.append('"').toString()
  }

  private final val SafeBatchChars = "\\/.:_-+@#$~*?[]{}'`"

  private def appendBatchArg(
      sb: java.lang.StringBuilder,
      arg: String,
      forceQuotes: Boolean
  ): Unit = {
    val preQuoted =
      arg.length() >= 2 && arg.charAt(0) == '"' && arg.last == '"'
    val value = if (preQuoted) arg.substring(1, arg.length() - 1) else arg
    value.foreach {
      case '"' =>
        throw new IllegalArgumentException(
          "Argument has embedded quote, use the explicit CMD.EXE call."
        )
      case '\n' | '\r' =>
        throw new IllegalArgumentException(
          "Argument has embedded line break, use the explicit CMD.EXE call."
        )
      case '\u0000' =>
        throw new IllegalArgumentException("invalid null character in command")
      case _ => ()
    }
    def isSafe(c: Char) =
      (c < 128 && Character.isLetterOrDigit(c)) ||
        SafeBatchChars.indexOf(c) >= 0
    if (value.nonEmpty && value.forall(isSafe) && !forceQuotes && !preQuoted)
      sb.append(value)
    else {
      sb.append('"')
      // cmd.exe has no escape for '%'; the empty %cd:~,% keeps it from
      // starting a variable reference
      value.foreach { c =>
        if (c == '%') sb.append("%%cd:~,%") else sb.append(c)
      }
      sb.append('"')
    }
  }

}
