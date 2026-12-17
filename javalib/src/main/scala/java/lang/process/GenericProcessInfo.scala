package java.lang.process

import java.time.{Duration, Instant}
import java.{util => ju}

import ju.Optional

private[process] object GenericProcessInfo {
  def apply(
      builder: ProcessBuilder,
      handle: GenericProcessHandle,
      createdAtMillis: Long
  ): GenericProcessInfo = {
    val cmd = builder.command()
    if (cmd.isEmpty())
      new GenericProcessInfo(
        cmdOpt = Optional.empty[String](),
        argsOpt = Optional.empty[Array[String]](),
        handle,
        createdAtMillis
      )
    else {
      val size = cmd.size()
      new GenericProcessInfo(
        cmdOpt = Optional.of(cmd.get(0)),
        argsOpt = Optional.of(
          cmd.subList(1, size).toArray(new Array[String](size - 1))
        ),
        handle,
        createdAtMillis
      )
    }
  }
}

/** Command and arguments as given to the builder, the rest from the OS. */
private[process] class GenericProcessInfo(
    cmdOpt: Optional[String],
    argsOpt: Optional[Array[String]],
    handle: GenericProcessHandle,
    createdAtMillis: Long
) extends ProcessHandle.Info {

  // Read while the process is alive, the pid may be reused later
  @volatile private var startMillis: Long = ProcessTable.Unknown

  private def osInfo(): ProcessHandle.Info = {
    val info =
      if (handle.isAlive()) ProcessTable.instance.info(handle.pid())
      else ProcessInfoImpl.empty
    if (startMillis == ProcessTable.Unknown)
      info.startInstant().ifPresent(i => startMillis = i.toEpochMilli())
    info
  }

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

  override def user(): Optional[String] = {
    val user = osInfo().user()
    if (user.isPresent()) user
    else Optional.ofNullable(System.getProperty("user.name"))
  }

  override def startInstant(): Optional[Instant] = {
    if (startMillis == ProcessTable.Unknown) osInfo()
    val millis =
      if (startMillis == ProcessTable.Unknown) createdAtMillis else startMillis
    Optional.of(Instant.ofEpochMilli(millis))
  }

  override def totalCpuDuration(): Optional[Duration] =
    osInfo().totalCpuDuration()

  override def toString: String = {
    val args =
      argsOpt.orElseGet(() => Array.empty[String]).asInstanceOf[Array[AnyRef]]
    s"[user: ${user()}, cmd: ${cmdOpt}, args: ${ju.Arrays.toString(args)}]"
  }
}
