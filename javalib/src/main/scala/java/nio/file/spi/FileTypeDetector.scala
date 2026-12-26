package java.nio.file.spi

import java.io.IOException
import java.nio.file.Path

abstract class FileTypeDetector protected () {
  @throws[IOException]
  def probeContentType(path: Path): String
}
