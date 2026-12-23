package java.lang.process

import java.io._

import scala.scalanative.meta.LinktimeInfo.isWindows

/* Used to set up input/output streams for a child process spawned by
 * a ProcessBuilder using the Redirect info for the stream.
 */

private[process] final class PipeIO[T](
    val nullStream: T,
    val fdStream: FileDescriptor => T
)

private[process] object PipeIO {
  def streamClosed(): IOException = new IOException("Stream closed")

  def apply[T](
      childFd: => FileDescriptor,
      redirect: ProcessBuilder.Redirect
  )(implicit ioStream: PipeIO[T]): T = {
    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.PIPE =>
        val fd = childFd // could specify INVALID if PIPE is not needed
        if (fd.valid()) ioStream.fdStream(fd) else ioStream.nullStream
      case _ =>
        ioStream.nullStream
    }
  }

  trait Stream extends InputStream {
    def drain(): Unit = {}
  }

  /* The parent's pipe ends are owned by the UnixPipe*Stream classes on POSIX
   * (non-blocking, waiting for readiness) and by the WindowsPipe*Stream
   * classes on Windows (overlapped, waiting for completions).
   */
  implicit val InputPipeIO: PipeIO[Stream] =
    new PipeIO(
      NullInput,
      fd =>
        if (isWindows) new WindowsPipeInputStream(handleOf(fd))
        else new UnixPipeInputStream(fd.fd)
    )

  implicit val OutputPipeIO: PipeIO[OutputStream] =
    new PipeIO(
      NullOutput,
      fd =>
        if (isWindows) new WindowsPipeOutputStream(handleOf(fd))
        else new UnixPipeOutputStream(fd.fd)
    )

  private def handleOf(fd: FileDescriptor): Long = fd.handle.toLong

  private[process] object NullInput extends Stream {
    override def available(): Int = 0
    override def close(): Unit = {}
    override def read(): Int = -1
    override def read(buf: Array[scala.Byte], offset: Int, len: Int) =
      if (len == 0) 0 else -1
  }

  private object NullOutput extends OutputStream {
    override def close(): Unit = {}
    override def write(b: Int): Unit = {}
  }
}
