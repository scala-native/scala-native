import java.io.File

// Shared by java-io-file-1 and java-io-file-2, copied in by scriptedDependencies.
// Restores permissions changed by the native tests so that scripted can remove
// its temporary directories.
object JavaIoFilePermissionCleanup {
  def restore(dir: File): Unit = {
    val files = Option(dir.listFiles()).toSeq.flatten
    files.foreach { file =>
      file.setReadable(true, false)
      file.setWritable(true, false)
      file.setExecutable(true, false)
    }
  }
}
