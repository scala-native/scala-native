package java.lang.process

import scala.scalanative.javalib.io.ObjectHandle
import scala.scalanative.unsafe.CInt

private[process] class UnixProcessHandle(_pid: CInt)(
    override val builder: ProcessBuilder
) extends GenericProcessHandle(ObjectHandle(_pid)) {

  override final def pid(): Long = _pid.toLong
  override final def supportsNormalTermination(): Boolean = true

  override protected final def destroyImpl(force: Boolean): Boolean =
    ProcessTable.instance.terminate(_pid, ProcessTable.Unknown, force)

  override protected def getExitCodeImpl: Option[Int] =
    UnixProcess.waitpidNoECHILD(_pid) match {
      case Right((_, ec)) => Some(ec)
      case _              => None
    }

}
