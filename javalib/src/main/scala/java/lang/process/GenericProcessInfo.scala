package java.lang.process

import java.time.{Duration, Instant}
import java.util.Optional
import java.{util => ju}

private[process] object GenericProcessInfo {
  def apply(
      builder: ProcessBuilder,
      handle: GenericProcessHandle,
      createdAtMillis: Long
  ): GenericProcessInfo = {
    val cmd = builder.command()
    val size = cmd.size()
    val (cmdOpt, argsOpt) =
      if (size == 0) (Optional.empty[String](), Optional.empty[Array[String]]())
      else
        (
          Optional.of(cmd.get(0)),
          Optional.of(cmd.subList(1, size).toArray(new Array[String](size - 1)))
        )
    new GenericProcessInfo(cmdOpt, argsOpt, handle, createdAtMillis)
  }
}

/** Command and arguments as given to the builder, the rest from the OS while
 *  the process is alive.
 */
private[process] class GenericProcessInfo(
    cmdOpt: Optional[String],
    argsOpt: Optional[Array[String]],
    handle: GenericProcessHandle,
    createdAtMillis: Long
) extends ProcessHandle.Info {
  import ProcessTable._

  // Read once while alive: the pid may be reused after the child is reaped
  @volatile private var startMillis: Long = Unknown

  private def osInfo(): ProcessInfoImpl =
    if (!handle.isAlive()) null else instance.info(handle.pid())

  override def command(): Optional[String] = cmdOpt
  override def arguments(): Optional[Array[String]] =
    argsOpt.map[Array[String]](_.clone())
  override def commandLine(): Optional[String] =
    // For comprehension variant does not compile on Scala 2.12
    cmdOpt.flatMap[String] { cmd =>
      argsOpt.map[String] { args =>
        ProcessInfoImpl.commandLine(cmd, args)
      }
    }

  override def user(): Optional[String] = osInfo() match {
    case null => Optional.ofNullable(System.getProperty("user.name"))
    case info => info.user()
  }

  override def startInstant(): Optional[Instant] = {
    if (startMillis == Unknown && handle.isAlive()) {
      val start = instance.startTime(handle.pid())
      if (start >= 0) startMillis = start
    }
    val millis = if (startMillis == Unknown) createdAtMillis else startMillis
    Optional.of(Instant.ofEpochMilli(millis))
  }

  override def totalCpuDuration(): Optional[Duration] = osInfo() match {
    case null => Optional.empty()
    case info => info.totalCpuDuration()
  }

  override def toString: String = {
    val args =
      argsOpt.orElseGet(() => Array.empty[String]).asInstanceOf[Array[AnyRef]]
    s"[user: ${user()}, cmd: ${cmdOpt}, args: ${ju.Arrays.toString(args)}]"
  }
}
