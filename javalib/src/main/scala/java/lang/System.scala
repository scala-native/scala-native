package java.lang

import java.io._
import java.nio.charset.StandardCharsets
import java.util.WindowsHelperMethods
import java.{util => ju}

import scala.scalanative.ffi.time
import scala.scalanative.javalib.io.Terminal
import scala.scalanative.libc.string
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.pwdOps._
import scala.scalanative.posix.{pwd, stdlib => posixStdlib, unistd}
import scala.scalanative.runtime.javalib.Proxy
import scala.scalanative.runtime.{Intrinsics, Platform}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorCodes.ERROR_ENVVAR_NOT_FOUND
import scala.scalanative.windows.ErrorHandlingApi.GetLastError
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.ProcessEnvApi._
import scala.scalanative.windows.UserEnvApi._
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.WinNlsApi._
import scala.scalanative.windows.winnt.AccessToken

final class System private ()

object System {
  def arraycopy(
      src: Object,
      srcPos: scala.Int,
      dest: Object,
      destPos: scala.Int,
      length: scala.Int
  ): Unit =
    scalanative.runtime.Array.copy(src, srcPos, dest, destPos, length)

  def exit(status: Int): Unit =
    Runtime.getRuntime().exit(status)

  def identityHashCode(x: Object): scala.Int =
    java.lang.Long
      .hashCode(Intrinsics.castRawPtrToLong(Intrinsics.castObjectToRawPtr(x)))

  def lineSeparator(): String = {
    if (isWindows) "\r\n"
    else "\n"
  }

  // Custom accessor instead of vars
  def in: InputStream = Streams.in
  def in_=(v: InputStream): Unit = Streams.in = v

  def out: PrintStream = Streams.out
  def out_=(v: PrintStream) = Streams.out = v

  def err: PrintStream = Streams.err
  def err_=(v: PrintStream) = Streams.err = v

  def getProperties(): ju.Properties = SystemProperties.getProperties()

  def setProperties(props: ju.Properties): Unit =
    SystemProperties.setProperties(props)

  def clearProperty(key: String): String =
    SystemProperties.remove(key).asInstanceOf[String]

  def getProperty(key: String): String =
    SystemProperties.getProperty(key)

  def getProperty(key: String, default: String): String =
    SystemProperties.getProperty(key, default)

  def setProperty(key: String, value: String): String =
    SystemProperties.setProperty(key, value).asInstanceOf[String]

  def nanoTime(): scala.Long = time.scalanative_nano_time()
  def currentTimeMillis(): scala.Long = time.scalanative_current_time_millis()

  def getenv(): ju.Map[String, String] = EnvVars.getenv()
  def getenv(key: String): String =
    EnvVars.getenv(ju.Objects.requireNonNull(key))

  /** The console attached to the process, or null if standard input or standard
   *  output is not a terminal.
   */
  def console(): Console = Console.system

  def setIn(in: InputStream): Unit =
    this.in = in

  def setOut(out: PrintStream): Unit =
    this.out = out

  def setErr(err: PrintStream): Unit =
    this.err = err

  def gc(): Unit = Proxy.GC_collect()

  // Logger interface
  def getLogger(name: String): Logger = {
    ju.Objects.requireNonNull(name)
    LoggerFinder
      .getLoggerFinder()
      .getLogger(
        name,
        ClassLoader.getSystemClassLoader().getUnnamedModule()
      )
  }
  def getLogger(name: String, bundle: java.util.ResourceBundle): Logger = {
    ju.Objects.requireNonNull(name)
    ju.Objects.requireNonNull(bundle)
    LoggerFinder
      .getLoggerFinder()
      .getLocalizedLogger(
        name,
        bundle,
        ClassLoader.getSystemClassLoader().getUnnamedModule()
      )
  }
  trait Logger {
    def getName(): String
    def isLoggable(level: Logger.Level): scala.Boolean

    def log(
        level: Logger.Level,
        bundle: java.util.ResourceBundle,
        format: String,
        params: scala.Array[Object]
    ): Unit
    def log(
        level: Logger.Level,
        bundle: java.util.ResourceBundle,
        msg: String,
        thrown: Throwable
    ): Unit

    def log(level: Logger.Level, obj: Object): Unit = if (isLoggable(level)) {
      log(level, if (obj == null) "null" else obj.toString())
    }

    def log(level: Logger.Level, msg: String): Unit = if (isLoggable(level)) {
      log(level, null: java.util.ResourceBundle, msg, null: Throwable)
    }

    def log(
        level: Logger.Level,
        format: String,
        params: scala.Array[Object]
    ): Unit =
      if (isLoggable(level)) {
        log(level, null: java.util.ResourceBundle, format, params)
      }

    def log(level: Logger.Level, msg: String, thrown: Throwable): Unit =
      if (isLoggable(level)) {
        log(level, null: java.util.ResourceBundle, msg, thrown)
      }

    def log(
        level: Logger.Level,
        msgSupplier: java.util.function.Supplier[String]
    ): Unit = if (isLoggable(level)) {
      log(
        level,
        null: java.util.ResourceBundle,
        msgSupplier.get(),
        null: Throwable
      )
    }

    def log(
        level: Logger.Level,
        msgSupplier: java.util.function.Supplier[String],
        thrown: Throwable
    ): Unit = if (isLoggable(level)) {
      log(level, null: java.util.ResourceBundle, msgSupplier.get(), thrown)
    }
  }

  object Logger {
    final class Level private (name: String, ordinal: Int, severity: Int)
        extends java.lang._Enum[Level](name, ordinal) {
      def getName(): String = name
      def getSeverity(): Int = severity
    }

    object Level {
      val ALL: Level = new Level("ALL", 0, Int.MinValue)
      val TRACE: Level = new Level("TRACE", 1, 400)
      val DEBUG: Level = new Level("DEBUG", 2, 500)
      val INFO: Level = new Level("INFO", 3, 800)
      val WARNING: Level = new Level("WARNING", 4, 900)
      val ERROR: Level = new Level("ERROR", 5, 1000)
      val OFF: Level = new Level("OFF", 6, Int.MaxValue)

      private val values_ = Array(ALL, TRACE, DEBUG, INFO, WARNING, ERROR, OFF)
      def values(): Array[Level] = values_.clone()
      def valueOf(name: String): Level = {
        values_
          .find(_.name() == name)
          .getOrElse(
            throw new IllegalArgumentException(
              s"No enum constant java.lang.System.Logger.Level.$name"
            )
          )
      }
    }
  }

  abstract class LoggerFinder {
    def getLogger(name: String, module: Module): Logger

    def getLocalizedLogger(
        name: String,
        bundle: ju.ResourceBundle,
        module: Module
    ): Logger = {
      ju.Objects.requireNonNull(name)
      ju.Objects.requireNonNull(module)

      val logger = getLogger(name, module)
      // Return a wrapper logger that handles localization
      new Logger {
        def getName(): String = logger.getName()

        def isLoggable(level: Logger.Level): scala.Boolean =
          logger.isLoggable(level)

        override def log(level: Logger.Level, msg: String): Unit =
          logger.log(level, bundle, msg, null: Array[Object])

        override def log(
            level: Logger.Level,
            msg: String,
            thrown: Throwable
        ): Unit =
          logger.log(level, bundle, msg, thrown)

        override def log(
            level: Logger.Level,
            format: String,
            params: Array[Object]
        ): Unit =
          logger.log(level, bundle, format, params)

        override def log(
            level: Logger.Level,
            bundle: ju.ResourceBundle,
            format: String,
            params: Array[Object]
        ): Unit =
          logger.log(level, bundle, format, params)

        override def log(
            level: Logger.Level,
            bundle: ju.ResourceBundle,
            msg: String,
            thrown: Throwable
        ): Unit =
          logger.log(level, bundle, msg, thrown)
      }
    }
  }

  object LoggerFinder {
    // Default LoggerFinder implementation
    private class DefaultLoggerFinder extends LoggerFinder {
      override def getLogger(name: String, module: Module): Logger = {
        ju.Objects.requireNonNull(name)
        ju.Objects.requireNonNull(module)
        new impl.SimpleLogger(name)
      }
    }

    private lazy val loggerFinder = ju.ServiceLoader
      .load(classOf[LoggerFinder])
      .findFirst()
      .orElse(new DefaultLoggerFinder())

    def getLoggerFinder(): LoggerFinder = loggerFinder
  }
}

// Extract mutable fields to custom object allowing to skip allocations of unused features
private object Streams {
  import FileDescriptor.{err => stderr, in => stdin, out => stdout}
  var in: InputStream = new StdinInputStream(new FileInputStream(stdin))
  var out: PrintStream = new PrintStream(outputStream(stdout))
  var err: PrintStream = new PrintStream(outputStream(stderr))

  private def outputStream(fd: FileDescriptor): OutputStream = {
    val file = new FileOutputStream(fd)
    if (isWindows) {
      if (WindowsConsoleOutputStream.isConsole(fd.handle))
        new WindowsConsoleOutputStream(fd.handle, file)
      else file
    } else file
  }
}

// Buffered: FileInputStream.read() is a system call per byte. Unlike a plain
// BufferedInputStream, a read returns what a single read of the descriptor
// brings instead of waiting for the whole request, as interactive input needs.
private final class StdinInputStream(in: InputStream)
    extends BufferedInputStream(in) {
  override def read(
      b: Array[scala.Byte],
      off: scala.Int,
      len: scala.Int
  ): scala.Int = synchronized {
    if (off < 0 || len < 0 || len > b.length - off)
      throw new IndexOutOfBoundsException
    val refill = len > 0 && pos >= count
    if (refill && super.read() < 0) -1
    else {
      if (refill) pos -= 1 // read() refilled the buffer; put its byte back
      super.read(b, off, Math.min(len, count - pos))
    }
  }
}

private[java] object SystemProperties {
  import System.{getenv, lineSeparator}

  final val CurrentDirectoryKey = "user.dir"
  private final val UserHomeDirectoryKey = "user.home"
  private final val UserCountryKey = "user.country"
  private final val UserLanguageKey = "user.language"
  private final val UserNameKey = "user.name"

  private class PropertyState(
      val properties: ju.Properties,
      initializeDefaults: Boolean
  ) {
    private def initializeProperty(name: String, value: Option[String]): Unit =
      value.foreach(properties.setProperty(name, _))

    private lazy val initializeCurrentDirectory =
      initializeProperty(CurrentDirectoryKey, getCurrentDirectory())
    private lazy val initializeUserHomeDirectory =
      initializeProperty(UserHomeDirectoryKey, getUserHomeDirectory())
    private lazy val initializeUserCountry =
      initializeProperty(UserCountryKey, getUserCountry())
    private lazy val initializeUserLanguage =
      initializeProperty(UserLanguageKey, getUserLanguage())
    private lazy val initializeUserName =
      initializeProperty(UserNameKey, getUserName())

    def getProperties(): ju.Properties = {
      if (initializeDefaults) {
        initializeCurrentDirectory
        initializeUserHomeDirectory
        initializeUserCountry
        initializeUserLanguage
        initializeUserName
      }
      properties
    }

    def maybeInitializeProperty(name: String): Unit = {
      if (initializeDefaults) name match {
        case `CurrentDirectoryKey`  => initializeCurrentDirectory
        case `UserHomeDirectoryKey` => initializeUserHomeDirectory
        case `UserCountryKey`       => initializeUserCountry
        case `UserLanguageKey`      => initializeUserLanguage
        case `UserNameKey`          => initializeUserName
        case _                      =>
      }
    }
  }

  private val osProperties = new ju.Properties()
  Platform.setOSProps { (key: CString, value: CString) =>
    osProperties.setProperty(fromCString(key), fromCString(value))
    ()
  }

  private def defaultState(): PropertyState =
    new PropertyState(loadDefaultProperties(), true)

  @volatile private var currentState = defaultState()

  // `currentState` is still null when a property is read while this object is
  // being initialised, e.g. by a module initialiser reached from the
  // setOSProps callback. Only the OS properties exist at that point.
  private def state(): PropertyState = {
    val state = currentState
    if (state != null) state
    else new PropertyState(osProperties, false)
  }

  def getProperties(): ju.Properties = state().getProperties()

  def setProperties(properties: ju.Properties): Unit = {
    currentState =
      if (properties == null) defaultState()
      else new PropertyState(properties, false)
  }

  private def propertiesFor(name: String): ju.Properties = {
    val state = this.state()
    state.maybeInitializeProperty(name)
    state.properties
  }

  def getProperty(name: String) = propertiesFor(name).getProperty(name)

  def getProperty(name: String, default: String) =
    propertiesFor(name).getProperty(name, default)

  def setProperty(name: String, value: String) =
    propertiesFor(name).setProperty(name, value)

  def remove(name: String) = propertiesFor(name).remove(name)

  private def loadDefaultProperties(): ju.Properties = {
    val sysProps = new ju.Properties()
    sysProps.setProperty("java.version", "1.8")
    sysProps.setProperty("java.vm.specification.version", "1.8")
    sysProps.setProperty("java.vm.specification.vendor", "Oracle Corporation")
    sysProps.setProperty(
      "java.vm.specification.name",
      "Java Virtual Machine Specification"
    )
    sysProps.setProperty("java.vm.name", "Scala Native")
    sysProps.setProperty("java.specification.version", "1.8")
    sysProps.setProperty("java.specification.vendor", "Oracle Corporation")
    sysProps.setProperty(
      "java.specification.name",
      "Java Platform API Specification"
    )
    sysProps.setProperty("line.separator", System.lineSeparator())
    // System.out and System.err encode as UTF-8, also on a Windows console
    sysProps.setProperty("stdout.encoding", "UTF-8")
    sysProps.setProperty("stderr.encoding", "UTF-8")

    if (isWindows) {
      sysProps.setProperty("file.separator", "\\")
      sysProps.setProperty("path.separator", ";")
      sysProps.setProperty("stdin.encoding", Terminal.windowsStdinEncoding())
      readWideString(GetTempPathW(_, _))
        .foreach(sysProps.setProperty("java.io.tmpdir", _))
    } else {
      sysProps.setProperty("file.separator", "/")
      sysProps.setProperty("path.separator", ":")
      // MacOS uses TMPDIR to specify tmp directory, other formats are also used in the Unix system
      def env(name: String): Option[String] = Option(getenv(name))
      val tmpDirectory = env("TMPDIR")
        .orElse(env("TEMPDIR"))
        .orElse(env("TMP"))
        .orElse(env("TEMP"))
        .getOrElse("/tmp")
      sysProps.setProperty("java.io.tmpdir", tmpDirectory)
    }

    sysProps.putAll(osProperties)
    sysProps
  }

  // For Win32 calls returning the string length, or the required buffer size
  // (terminator included) when the buffer is too small
  private[java] def readWideString(
      get: (UInt, Ptr[CChar16]) => UInt
  ): Option[String] = {
    def attempt(size: UInt): Either[UInt, Option[String]] = {
      val buf: Ptr[CChar16] = stackalloc[CChar16](size)
      val len = get(size, buf)
      if (len == 0.toUInt) Right(None)
      else if (len < size)
        Right(Some(fromCWideString(buf, StandardCharsets.UTF_16LE)))
      else Left(len)
    }
    attempt(InitialWideBufferSize) match {
      case Right(result) => result
      case Left(size)    => attempt(size).toOption.flatten
    }
  }

  // For Win32 calls taking the buffer size by pointer and updating it to the
  // required size on failure
  private def readWideStringWithSize(
      get: (Ptr[CChar16], Ptr[UInt]) => Boolean
  ): Option[String] = {
    val size = stackalloc[UInt]()
    def attempt(): Option[String] = {
      val buf: Ptr[CChar16] = stackalloc[CChar16](!size)
      if (get(buf, size)) Some(fromCWideString(buf, StandardCharsets.UTF_16LE))
      else None
    }
    !size = InitialWideBufferSize
    attempt().orElse {
      if (!size > InitialWideBufferSize) attempt() else None
    }
  }

  private def InitialWideBufferSize = 261.toUInt // MAX_PATH + 1

  private def getCurrentDirectory(): Option[String] = {
    if (isWindows) readWideString(GetCurrentDirectoryW(_, _))
    else {
      val bufSize = 1024.toUInt
      val buf: Ptr[scala.Byte] = stackalloc[scala.Byte](bufSize)
      val cwd = unistd.getcwd(buf, bufSize)
      Option(cwd).map(fromCString(_))
    }
  }

  private def getUserHomeDirectory(): Option[String] = {
    if (isWindows) {
      WindowsHelperMethods.withUserToken(AccessToken.TOKEN_QUERY) { token =>
        readWideStringWithSize(GetUserProfileDirectoryW(token, _, _))
      }
    } else {
      val buf = stackalloc[pwd.passwd]()
      val uid = unistd.getuid()
      val res = pwd.getpwuid(uid, buf)
      if (res == 0 && buf.pw_dir != null)
        Some(fromCString(buf.pw_dir))
      else
        // No usable password database entry, e.g. in sandboxed iOS apps
        Option(getenv("HOME")).filter(_.nonEmpty)
    }
  }

  private def getUserLocaleInfo(
      infoCode: LCType,
      bufSize: UInt
  ): Option[String] = {
    val buf: Ptr[CChar16] = stackalloc[CChar16](bufSize)
    GetLocaleInfoEx(
      LOCALE_NAME_USER_DEFAULT,
      infoCode,
      buf,
      bufSize
    ) match {
      case 0 => None
      case _ => Some(fromCWideString(buf, StandardCharsets.UTF_16LE))
    }
  }

  private def getUserLanguage(): Option[String] = {
    if (isWindows) {
      getUserLocaleInfo(LOCALE_SISO639LANGNAME, bufSize = 9.toUInt)
    } else {
      Option(getenv("LANG")).map(_.takeWhile(_ != '_'))
    }
  }

  private def getUserCountry(): Option[String] = {
    if (isWindows) {
      getUserLocaleInfo(LOCALE_SISO3166CTRYNAME, bufSize = 9.toUInt)
    } else {
      Option(getenv("LANG")).map(
        _.dropWhile(_ != '_')
          .takeWhile(c => (c != '.') && (c != '@'))
          .drop(1)
      )
    }
  }

  private def getUserName(): Option[String] = {
    if (isWindows) {
      Option(getenv("USERNAME"))
        .filterNot(_.isEmpty())
        .orElse(readWideStringWithSize(GetUserNameW(_, _)))
    } else {
      def nonEmptyEnv(env: String) =
        Option(getenv(env)).map(_.trim()).filterNot(_.isEmpty())
      nonEmptyEnv("USER")
        .orElse(nonEmptyEnv("LOGNAME"))
        .orElse {
          val passwd = stackalloc[pwd.passwd]()
          if (pwd.getpwuid(unistd.geteuid(), passwd) != 0) None
          else Option(passwd.pw_name).map(fromCString(_))
        }
    }
  }
}

// Not private: scala.scalanative.javalibintf.testkit.System edits it
object EnvVars {
  // getenv() and getenv(key) read the same map, as on the JDK (on Windows
  // getenv(key) reads `byName`, which ignores case). The environment is
  // captured once on first access, immune to later setenv/unsetenv.
  // getenv(key) searches the raw snapshot and decodes only the entry found,
  // which it adds to the map; getenv() decodes all entries.
  // set/unset change both these maps and the process environment.
  private val decoded = new ju.HashMap[String, String]()
  private val byName: ju.Map[String, String] =
    if (isWindows) new ju.TreeMap[String, String](WindowsEnvNameOrder)
    else decoded
  private val unmodifiable =
    ju.Collections.unmodifiableMap[String, String](decoded)

  // "NAME=VALUE" entries, each NUL-terminated: UTF-8 on Unix, UTF-16LE on
  // Windows. Dropped once fully decoded.
  private var snapshot: scala.Array[scala.Byte] = null
  // Offset of each entry in `snapshot`, then snapshot.length
  private var entryStarts: scala.Array[Int] = null
  @volatile private var complete = false

  def getenv(): ju.Map[String, String] = {
    if (!complete) synchronized { if (!complete) decodeAll() }
    unmodifiable
  }

  // Always under the lock: set/unset may change the maps at any time
  def getenv(key: String): String = synchronized {
    val value = byName.get(key)
    if (value != null || complete) value
    else find(key)
  }

  private def takeSnapshot(): Unit =
    if (snapshot == null) {
      if (isWindows) copyWindowsBlock() else copyEnviron()
    }

  // Encoding of the snapshot, and bytes per code unit: an entry ends with
  // one NUL unit, and '=' is one unit
  private def charset =
    if (isWindows) StandardCharsets.UTF_16LE else StandardCharsets.UTF_8
  private def unitSize: Int = if (isWindows) 2 else 1
  // Where the '=' ending a name may start: some Windows internal variables
  // start with '='
  private def nameStart: Int = if (isWindows) 1 else 0

  // Decodes every entry into the maps and drops the snapshot; call with the
  // lock held and `complete` false. The first of duplicate names wins, as in
  // libc getenv. Entries cached by `find` are decoded again, so that names
  // decoding alike (malformed UTF-8) resolve in snapshot order.
  private def decodeAll(): Unit = {
    takeSnapshot()
    decoded.clear()
    byName.clear()
    var i = 0
    while (i < entryStarts.length - 1) {
      val start = entryStarts(i)
      val end = entryStarts(i + 1) - unitSize
      val entry = new String(snapshot, start, end - start, charset)
      val eq = entry.indexOf('=', nameStart)
      if (eq >= 0) {
        val name = entry.substring(0, eq)
        val value = entry.substring(eq + 1)
        decoded.putIfAbsent(name, value)
        byName.putIfAbsent(name, value) // no-op on Unix: the same map
      }
      i += 1
    }
    snapshot = null
    entryStarts = null
    complete = true
  }

  // Finds the first entry named `key` without decoding the others, adds it to
  // the maps and returns its value; call with the lock held and `complete`
  // false
  private def find(key: String): String = {
    if (key.isEmpty() || key.indexOf('=', nameStart) >= 0) return null
    takeSnapshot()
    // Raw bytes compared on Unix; Windows compares names ignoring case
    val keyBytes = if (isWindows) null else key.getBytes(charset)
    val n = if (isWindows) 2 * key.length() else keyBytes.length
    var i = 0
    while (i < entryStarts.length - 1) {
      val start = entryStarts(i)
      val end = entryStarts(i + 1) - unitSize
      if (end - start > n && snapshot(start + n) == '=' &&
          (if (isWindows) snapshot(start + n + 1) == 0
           else ju.Arrays.equals(snapshot, start, start + n, keyBytes, 0, n))) {
        val name = new String(snapshot, start, n, charset)
        // getBytes replaces unpaired surrogates: compare the decoded name
        if (if (isWindows) WindowsEnvNameOrder.compare(name, key) == 0
            else name == key) {
          val valueStart = start + n + unitSize
          val value =
            new String(snapshot, valueStart, end - valueStart, charset)
          decoded.putIfAbsent(name, value)
          byName.putIfAbsent(name, value) // no-op on Unix: the same map
          return value
        }
      }
      i += 1
    }
    null
  }

  /** Sets `name` to `value` in the process environment and in getenv. */
  def set(name: String, value: String): Unit = {
    checkName(name)
    ju.Objects.requireNonNull(value, "value")
    if (value.indexOf('\u0000') >= 0 || hasUnpairedSurrogate(value))
      // The value may be a secret: keep it out of the message
      throw new IllegalArgumentException(
        s"Invalid value for '$name': contains NUL or an unpaired surrogate"
      )
    edit(name, value)
  }

  /** Removes `name` from the process environment and from getenv. */
  def unset(name: String): Unit = {
    checkName(name)
    edit(name, null)
  }

  private def checkName(name: String): Unit = {
    ju.Objects.requireNonNull(name, "name")
    // As in ProcessBuilder.environment(), a leading '=' is allowed on Windows
    if (name.isEmpty() || name.indexOf('=', nameStart) >= 0 ||
        name.indexOf('\u0000') >= 0 || hasUnpairedSurrogate(name))
      throw new IllegalArgumentException(s"Invalid name: '$name'")
  }

  // Not encodable: the native environment would get a replacement character
  private def hasUnpairedSurrogate(s: String): Boolean = {
    var i = 0
    while (i < s.length()) {
      val c = s.charAt(i)
      if (Character.isHighSurrogate(c) && i + 1 < s.length() &&
          Character.isLowSurrogate(s.charAt(i + 1))) i += 2
      else if (Character.isSurrogate(c)) return true
      else i += 1
    }
    false
  }

  private def edit(name: String, value: String): Unit = synchronized {
    if (!complete) decodeAll()
    val done = Zone.acquire { implicit z =>
      if (isWindows)
        SetEnvironmentVariableW(
          toCWideStringUTF16LE(name),
          if (value == null) null else toCWideStringUTF16LE(value)
        ) ||
          // Removing a missing variable does nothing, as with unsetenv
          (value == null && GetLastError() == ERROR_ENVVAR_NOT_FOUND)
      else {
        val cName = toCString(name, StandardCharsets.UTF_8)
        if (value == null) posixStdlib.unsetenv(cName) == 0
        else
          posixStdlib.setenv(
            cName,
            toCString(value, StandardCharsets.UTF_8),
            1
          ) == 0
      }
    }
    if (!done)
      throw new IllegalStateException(
        s"Cannot change environment variable '$name'"
      )
    // A replaced variable is put over the old entry, never removed first, so
    // readers of the getenv() map do not see it missing meanwhile
    if (isWindows) {
      // Names ignore case: drop the other spellings of `name`
      decoded
        .keySet()
        .removeIf(k => k != name && WindowsEnvNameOrder.compare(k, name) == 0)
      if (value == null) {
        decoded.remove(name)
        byName.remove(name)
      } else {
        decoded.put(name, value)
        byName.put(name, value)
      }
    } else if (value == null) decoded.remove(name)
    else decoded.put(name, value)
  }

  private def copyEnviron(): Unit = {
    val env: Ptr[CString] = unistd.environ
    var count = 0
    while (env(count) != null) count += 1
    val starts = new scala.Array[Int](count + 1)
    var size = 0
    var i = 0
    while (i < count) {
      starts(i) = size
      // environ may shrink meanwhile: a missing entry stays empty
      val entry = env(i)
      if (entry != null) size += string.strlen(entry).toInt
      size += 1
      i += 1
    }
    starts(count) = size
    // Zero-filled: copy at most the measured length, every entry stays
    // NUL-terminated
    val bytes = new scala.Array[scala.Byte](size)
    i = 0
    while (i < count && env(i) != null) {
      val len = Math.min(
        string.strlen(env(i)).toInt,
        starts(i + 1) - starts(i) - 1
      )
      if (len > 0) string.memcpy(bytes.at(starts(i)), env(i), len.toCSize)
      i += 1
    }
    snapshot = bytes
    entryStarts = starts
  }

  private def copyWindowsBlock(): Unit = {
    val block = GetEnvironmentStringsW()
    // Entries end at an empty one
    var count = 0
    var units = 0
    if (block != null) while (block(units) != 0.toUShort) {
      while (block(units) != 0.toUShort) units += 1
      units += 1
      count += 1
    }
    val starts = new scala.Array[Int](count + 1)
    var unit = 0
    var i = 0
    while (i < count) {
      starts(i) = 2 * unit
      while (block(unit) != 0.toUShort) unit += 1
      unit += 1
      i += 1
    }
    starts(count) = 2 * units
    val bytes = new scala.Array[scala.Byte](2 * units)
    if (units > 0) string.memcpy(bytes.at(0), block, (2 * units).toCSize)
    if (block != null) FreeEnvironmentStringsW(block)
    snapshot = bytes
    entryStarts = starts
  }
}
