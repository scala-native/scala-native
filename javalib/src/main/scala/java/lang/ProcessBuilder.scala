package java.lang

import java.io.{File, IOException}
import java.util.{ArrayList, Arrays, List, Map}

import scala.scalanative.meta.LinktimeInfo

final class ProcessBuilder(private var _command: List[String]) {

  import ProcessBuilder.Redirect

  def this(command: Array[String]) = {
    this(Arrays.asList(command))
  }
  def command(): List[String] = _command

  def command(command: Array[String]): ProcessBuilder =
    set { _command = Arrays.asList(command) }

  def command(command: List[String]): ProcessBuilder = set {
    _command = command
  }

  def environment(): Map[String, String] = _environment

  private[lang] def getEnvironmentAsList(): List[String] = {
    val list = new ArrayList[String]
    environment().forEach { (k, v) => list.add(s"$k=$v") }
    list
  }

  private[lang] def getWindowsEnvironmentAsList(): List[String] = {
    val names = new ArrayList[String](environment().keySet())
    names.sort(WindowsEnvNameOrder)
    val list = new ArrayList[String](names.size())
    names.forEach { k => list.add(s"$k=${environment().get(k)}") }
    list
  }

  def directory(): File = _directory

  def directory(dir: File): ProcessBuilder =
    set {
      if (dir == null) {
        _directory = ProcessBuilder.cwd
        _isCwd = true
      } else {
        _directory = dir
        _isCwd = !ProcessBuilder.hasNulChar(dir.getPath()) &&
          dir.getCanonicalFile() == ProcessBuilder.cwd
      }
    }

  private[java] def isCwd: Boolean = _isCwd

  def inheritIO(): ProcessBuilder = {
    redirectInput(Redirect.INHERIT)
    redirectOutput(Redirect.INHERIT)
    redirectError(Redirect.INHERIT)
  }

  def redirectError(destination: Redirect): ProcessBuilder = destination match {
    case null => set { _redirectOutput = Redirect.PIPE }
    case d    =>
      d.`type`() match {
        case Redirect.Type.READ =>
          throw new IllegalArgumentException(
            s"Redirect.READ cannot be used for error."
          )
        case _ =>
          set { _redirectError = destination }
      }
  }

  def redirectInput(source: Redirect): ProcessBuilder = source match {
    case null => set { _redirectInput = Redirect.PIPE }
    case s    =>
      s.`type`() match {
        case Redirect.Type.WRITE | Redirect.Type.APPEND =>
          throw new IllegalArgumentException(s"$s cannot be used for input.")
        case _ =>
          set { _redirectInput = source }
      }
  }

  def redirectOutput(destination: Redirect): ProcessBuilder =
    destination match {
      case null => set { _redirectOutput = Redirect.PIPE }
      case s    =>
        s.`type`() match {
          case Redirect.Type.READ =>
            throw new IllegalArgumentException(
              s"Redirect.READ cannot be used for output."
            )
          case _ =>
            set { _redirectOutput = destination }
        }
    }

  def redirectInput(file: File): ProcessBuilder = {
    redirectInput(Redirect.from(file))
  }

  def redirectOutput(file: File): ProcessBuilder = {
    redirectOutput(Redirect.to(file))
  }

  def redirectError(file: File): ProcessBuilder = {
    redirectError(Redirect.to(file))
  }

  def redirectInput(): Redirect = _redirectInput

  def redirectOutput(): Redirect = _redirectOutput

  def redirectError(): Redirect = _redirectError

  def redirectErrorStream(): scala.Boolean = _redirectErrorStream

  def redirectErrorStream(redirectErrorStream: scala.Boolean): ProcessBuilder =
    set { _redirectErrorStream = redirectErrorStream }

  def start(): Process = {
    if (_command.isEmpty()) throw new IndexOutOfBoundsException()
    if (_command.contains(null)) throw new NullPointerException()
    _command.forEach { arg =>
      if (ProcessBuilder.hasNulChar(arg))
        throw new IOException("invalid null character in command")
    }
    Array(
      _redirectInput.file(),
      _redirectOutput.file(),
      _redirectError.file()
    ).foreach { file =>
      if (file != null && ProcessBuilder.hasNulChar(file.getPath()))
        throw new IOException("Invalid file path")
    }
    process.GenericProcess(this)
  }

  @inline private def set(f: => Unit): ProcessBuilder = {
    f
    this
  }
  private var _isCwd = true
  private var _directory = ProcessBuilder.cwd
  private val _environment: Map[String, String] =
    if (LinktimeInfo.isWindows)
      new ProcessBuilder.WindowsEnvironment(System.getenv())
    else new java.util.HashMap[String, String](System.getenv())
  private var _redirectInput = Redirect.PIPE
  private var _redirectOutput = Redirect.PIPE
  private var _redirectError = Redirect.PIPE
  private var _redirectErrorStream = false

}

object ProcessBuilder {

  private[java] lazy val cwd =
    new File(System.getProperty(SystemProperties.CurrentDirectoryKey))
      .getCanonicalFile()

  private def hasNulChar(value: String): Boolean = value.indexOf(0) >= 0

  val nullFile = new File(if (LinktimeInfo.isWindows) "NUL" else "/dev/null")

  private final class WindowsEnvironment(env: Map[String, String])
      extends java.util.HashMap[String, String] {
    env.forEach((k, v) => super.put(k, v))

    // A leading '=' is allowed, Windows uses it for per-drive directories.
    private def checkName(name: String): String = {
      if (name.indexOf('=', 1) != -1 || name.indexOf(0) != -1)
        throw new IllegalArgumentException(
          "Invalid environment variable name: \"" + name + "\""
        )
      name
    }

    private def checkValue(value: String): String = {
      if (value.indexOf(0) != -1)
        throw new IllegalArgumentException(
          "Invalid environment variable value: \"" + value + "\""
        )
      value
    }

    override def put(name: String, value: String): String =
      super.put(checkName(name), checkValue(value))

    override def putIfAbsent(name: String, value: String): String =
      super.putIfAbsent(checkName(name), checkValue(value))

    override def putAll(m: Map[_ <: String, _ <: String]): Unit =
      m.forEach((k, v) => put(k, v))

    override def replace(name: String, value: String): String =
      super.replace(name, checkValue(value))

    override def replace(
        name: String,
        oldValue: String,
        newValue: String
    ): scala.Boolean =
      super.replace(name, oldValue, checkValue(newValue))
  }

  abstract class Redirect {
    def file(): File = null

    def `type`(): Redirect.Type

    override def equals(other: Any): scala.Boolean = other match {
      case that: Redirect => file() == that.file() && `type`() == that.`type`()
      case _              => false
    }

    override def hashCode(): Int = {
      var hash = 1
      hash = hash * 31 + file().hashCode()
      hash = hash * 31 + `type`().hashCode()
      hash
    }
  }

  object Redirect {
    private class RedirectImpl(tpe: Redirect.Type, redirectFile: File)
        extends Redirect {
      override def `type`(): Type = tpe

      override def file(): File = redirectFile

      override def toString =
        s"Redirect.$tpe${if (redirectFile != null) s": ${redirectFile}" else ""}"
    }

    val INHERIT: Redirect = new RedirectImpl(Type.INHERIT, null)

    val PIPE: Redirect = new RedirectImpl(Type.PIPE, null)

    val DISCARD: Redirect = new RedirectImpl(Type.WRITE, nullFile)

    def appendTo(file: File): Redirect = {
      if (file == null) throw new NullPointerException()
      new RedirectImpl(Type.APPEND, file)
    }

    def from(file: File): Redirect = {
      if (file == null) throw new NullPointerException()
      new RedirectImpl(Type.READ, file)
    }

    def to(file: File): Redirect = {
      if (file == null) throw new NullPointerException()
      new RedirectImpl(Type.WRITE, file)
    }

    class Type private (name: String, ordinal: Int)
        extends _Enum[Type](name, ordinal)

    object Type {
      final val PIPE = new Type("PIPE", 0)
      final val INHERIT = new Type("INHERIT", 1)
      final val READ = new Type("READ", 2)
      final val WRITE = new Type("WRITE", 3)
      final val APPEND = new Type("APPEND", 4)

      def valueOf(name: String): Type = {
        if (name == null) throw new NullPointerException()
        _values.toSeq.find(_.name() == name) match {
          case Some(t) => t
          case None    =>
            throw new IllegalArgumentException(
              s"$name is not a valid Type name"
            )
        }
      }

      def values(): Array[Type] = _values.clone()

      private val _values = Array(PIPE, INHERIT, READ, WRITE, APPEND)
    }
  }
}
