package java.security

// Ported from Apache Harmony

import java.io.{FilterOutputStream, OutputStream}

class DigestOutputStream(
    stream: OutputStream,
    protected var digest: MessageDigest
) extends FilterOutputStream(stream) {

  private var isOn = true

  def getMessageDigest(): MessageDigest = digest

  def setMessageDigest(digest: MessageDigest): Unit = this.digest = digest

  override def write(b: Int): Unit = {
    out.write(b)
    if (isOn) digest.update(b.toByte)
  }

  override def write(b: Array[Byte], off: Int, len: Int): Unit = {
    out.write(b, off, len)
    if (isOn) digest.update(b, off, len)
  }

  def on(on: Boolean): Unit = isOn = on

  override def toString(): String = "[Digest Output Stream] " + digest
}
