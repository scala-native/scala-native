package scala.scalanative.windows

import scala.scalanative.unsafe._

import HandleApi.Handle
import MinWinBaseApi.OVERLAPPED

@link("kernel32")
@extern()
object IoApiSet {
  def CancelSynchronousIo(thread: Handle): Boolean = extern

  def CancelIoEx(file: Handle, overlapped: Ptr[OVERLAPPED]): Boolean = extern

  def CreateIoCompletionPort(
      fileHandle: Handle,
      existingCompletionPort: Handle,
      completionKey: CSize,
      numberOfConcurrentThreads: DWord
  ): Handle = extern

  @blocking def GetOverlappedResult(
      file: Handle,
      overlapped: Ptr[OVERLAPPED],
      numberOfBytesTransferred: Ptr[DWord],
      wait: Boolean
  ): Boolean = extern

  @blocking def GetQueuedCompletionStatus(
      completionPort: Handle,
      numberOfBytesTransferred: Ptr[DWord],
      completionKey: Ptr[CSize],
      overlapped: Ptr[Ptr[OVERLAPPED]],
      milliseconds: DWord
  ): Boolean = extern

  def PostQueuedCompletionStatus(
      completionPort: Handle,
      numberOfBytesTransferred: DWord,
      completionKey: CSize,
      overlapped: Ptr[OVERLAPPED]
  ): Boolean = extern
}
