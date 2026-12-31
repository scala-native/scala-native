package scala.scalanative.testinterface

import java.io.{File, InputStream, OutputStream}

import scala.concurrent.{Future, Promise}

import scala.scalanative.build.Logger

private[testinterface] class ProcessRunner(
    executableFile: File,
    envVars: Map[String, String],
    workingDirectory: Option[File],
    args: Seq[String],
    logger: Logger,
    port: Int
) extends AutoCloseable {
  import ProcessRunner._

  private val process = {
    val targetRunner = TargetRunner.fromEnv()
    if (targetRunner.nonEmpty) {
      logger.info(s"Using target runner: ${targetRunner.mkString(" ")}")
    }

    val builder =
      new ProcessBuilder(
        targetRunner ++:
          executableFile.getAbsolutePath() +:
          port.toString +:
          args: _*
      )
        .redirectInput(ProcessBuilder.Redirect.INHERIT)
    workingDirectory.foreach(builder.directory(_))

    envVars.foreach {
      case (k, v) =>
        builder.environment().put(k, v)
    }

    logger.info(s"Starting process '$executableFile' on port '$port'.")
    builder.start()
  }
  private val outputThreads = List(
    PipeOutputThread.start(process.getErrorStream(), System.err),
    PipeOutputThread.start(process.getInputStream(), System.out)
  )

  private val runnerPromise: Promise[Unit] = Promise[Unit]()
  private val runner = new Thread {
    setName("TestRunner")
    override def run(): Unit = {
      val exitCode = process.waitFor()
      if (exitCode == 0) {
        outputThreads.foreach(_.join())
        runnerPromise.trySuccess(())
      } else {
        /* Print the remaining output before reporting the failure, but do not
         * wait for its end. A child of a failed launcher can outlive it and
         * keep the inherited output open.
         */
        val deadline = System.nanoTime() + FailedOutputGraceMillis * 1000000L
        outputThreads.foreach { thread =>
          val remaining = (deadline - System.nanoTime()) / 1000000L
          if (remaining > 0) thread.join(remaining)
        }
        runnerPromise.tryFailure(
          new RuntimeException(
            s"Process $executableFile finished with non-zero value $exitCode (0x${exitCode.toHexString})"
          )
        )
        ExitCodes
          .describeCrash(exitCode)
          .foreach(crash => logger.error(s"Test runner interrupted by $crash"))
      }
    }
  }
  runner.start()
  val future: Future[Unit] = runnerPromise.future

  override def close(): Unit = {
    process.destroyForcibly()
  }
}

private object ProcessRunner {
  private final val FailedOutputGraceMillis = 5000L
}

private object PipeOutputThread {
  def start(from: InputStream, to: OutputStream): Thread = {
    val thread = new Thread {
      override def run(): Unit = {
        try {
          val buffer = new Array[Byte](8192)
          var byteCount = from.read(buffer)
          while (byteCount > 0) {
            to.write(buffer, 0, byteCount)
            to.flush()
            byteCount = from.read(buffer)
          }
        } finally {
          from.close()
        }
      }
    }
    thread.start()
    thread
  }
}
