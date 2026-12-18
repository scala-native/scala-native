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
import scala.scalanative.posix.{pwd, unistd}
import scala.scalanative.runtime.javalib.Proxy
import scala.scalanative.runtime.{Intrinsics, Platform}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.ProcessEnvApi._
import scala.scalanative.windows.UserEnvApi._
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.WinNlsApi._
import scala.scalanative.windows.winnt.AccessToken

final class System private ()

object System {
  import EnvVars.{envVars, envVarsByFoldedName}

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

  def getenv(): ju.Map[String, String] = envVars
  def getenv(key: String): String = {
    ju.Objects.requireNonNull(key)
    if (isWindows) envVarsByFoldedName.get(key)
    else EnvVars.getUnix(key)
  }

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
  var in: InputStream = new FileInputStream(stdin)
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

private object EnvVars {
  // Capture an immutable snapshot of environ's raw bytes once on first access
  // (skipping entries without '='). Both getenv(key) and getenv() read from
  // this snapshot so they stay consistent with each other and immune to later
  // setenv/unsetenv calls without eagerly decoding unrelated entries.
  private lazy val rawUnixEntries: Array[Array[scala.Byte]] = {
    val entries = new ju.ArrayList[Array[scala.Byte]]()
    val ptr: Ptr[CString] = unistd.environ
    var i = 0
    while (ptr(i) != null) {
      val cstr = ptr(i)
      val len = string.strlen(cstr).toInt
      val eq = string.memchr(cstr, '=', len.toCSize)
      if (eq != null) {
        val bytes = new Array[scala.Byte](len)
        if (len > 0) {
          string.memcpy(bytes.at(0), cstr, len.toCSize)
        }
        entries.add(bytes)
      }
      i += 1
    }
    entries.toArray(new Array[Array[scala.Byte]](entries.size()))
  }

  private def hasUnpairedSurrogate(s: String): Boolean = {
    val len = s.length()
    var i = 0
    while (i < len) {
      val c = s.charAt(i)
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= len || !Character.isLowSurrogate(s.charAt(i + 1)))
          return true
        i += 2
      } else if (Character.isLowSurrogate(c)) {
        return true
      } else {
        i += 1
      }
    }
    false
  }

  private def indexOfEq(bytes: Array[scala.Byte]): Int = {
    val len = bytes.length
    var i = 0
    while (i < len) {
      if (bytes(i) == '='.toByte) return i
      i += 1
    }
    -1
  }

  def getUnix(key: String): String = {
    if (key.indexOf('=') >= 0 || key.indexOf('\u0000') >= 0) return null
    if (hasUnpairedSurrogate(key)) return null
    val keyBytes =
      if (key.length() == 0) Array.emptyByteArray
      else key.getBytes(StandardCharsets.UTF_8)
    val keyLen = keyBytes.length
    val entries = rawUnixEntries
    var i = 0
    while (i < entries.length) {
      val entry = entries(i)
      if (entry.length > keyLen && entry(keyLen) == '='.toByte) {
        var j = 0
        var matched = true
        while (j < keyLen && matched) {
          if (entry(j) != keyBytes(j)) matched = false
          j += 1
        }
        if (matched) {
          return new String(
            entry,
            keyLen + 1,
            entry.length - keyLen - 1,
            StandardCharsets.UTF_8
          )
        }
      }
      i += 1
    }
    null
  }

  lazy val envVars: ju.Map[String, String] = {
    def getEnvsUnix() = {
      val map = new ju.HashMap[String, String]()
      val entries = rawUnixEntries
      var i = 0
      while (i < entries.length) {
        val entry = entries(i)
        val eq = indexOfEq(entry)
        if (eq >= 0) {
          val name = new String(entry, 0, eq, StandardCharsets.UTF_8)
          val value = new String(
            entry,
            eq + 1,
            entry.length - eq - 1,
            StandardCharsets.UTF_8
          )
          map.putIfAbsent(name, value)
        }
        i += 1
      }
      map
    }

    def getEnvsWindows(): ju.Map[String, String] = {
      val envsMap = new ju.HashMap[String, String]()
      val envBlockHead = GetEnvironmentStringsW()

      var blockPtr = envBlockHead
      var env: String = null

      while ({
        env = fromCWideString(blockPtr, StandardCharsets.UTF_16LE)
        env != null && env.nonEmpty
      }) {
        blockPtr += env.size + 1
        /// Some Windows internal variables start with =
        val eqIdx = env.indexOf('=', 1)
        val name = env.substring(0, eqIdx)
        val value = env.substring(eqIdx + 1)
        envsMap.put(name, value)
      }
      FreeEnvironmentStringsW(envBlockHead)
      envsMap
    }

    ju.Collections.unmodifiableMap {
      if (isWindows) getEnvsWindows()
      else getEnvsUnix()
    }
  }

  lazy val envVarsByFoldedName: ju.Map[String, String] = {
    val map = new ju.TreeMap[String, String](WindowsEnvNameOrder)
    envVars.forEach((k, v) => map.putIfAbsent(k, v))
    map
  }
}
