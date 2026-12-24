package java.security

// Ported from Apache Harmony

import java.io.{FilterInputStream, InputStream}

class DigestInputStream(
    stream: InputStream,
    protected var digest: MessageDigest
) extends FilterInputStream(stream) {

  private var isOn = true

  def getMessageDigest(): MessageDigest = digest

  def setMessageDigest(digest: MessageDigest): Unit = this.digest = digest

  override def read(): Int = {
    val b = in.read()
    if (isOn && b != -1) digest.update(b.toByte)
    b
  }

  override def read(b: Array[Byte], off: Int, len: Int): Int = {
    val n = in.read(b, off, len)
    if (isOn && n > 0) digest.update(b, off, n)
    n
  }

  def on(on: Boolean): Unit = isOn = on

  override def toString(): String = "[Digest Input Stream] " + digest
}
