/*
 *  Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  See the NOTICE file distributed with
 *  this work for additional information regarding copyright ownership.
 *  The ASF licenses this file to You under the Apache License, Version 2.0
 *  (the "License"); you may not use this file except in compliance with
 *  the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package java.security

// Ported from Apache Harmony. Messages follow JDK 25.

import java.nio.ByteBuffer
import java.util.Objects

abstract class MessageDigest protected (algorithm: String)
    extends MessageDigestSpi {

  private[security] var mdAlgorithm: String = algorithm
  private[security] var mdProvider: Provider = null

  /** The provider of the digest, null for a built-in one. */
  final def getProvider(): Provider = mdProvider

  final def getAlgorithm(): String = mdAlgorithm

  def update(input: Byte): Unit = engineUpdate(input)

  def update(input: Array[Byte], offset: Int, len: Int): Unit = {
    if (input == null)
      throw new IllegalArgumentException("No input buffer given")
    if (input.length - offset < len)
      throw new IllegalArgumentException("Input buffer too short")
    if (offset < 0 || len < 0)
      throw new ArrayIndexOutOfBoundsException(
        "Range [" + offset + ", " + offset + " + " + len +
          ") out of bounds for length " + input.length
      )
    engineUpdate(input, offset, len)
  }

  def update(input: Array[Byte]): Unit = engineUpdate(input, 0, input.length)

  final def update(input: ByteBuffer): Unit =
    engineUpdate(Objects.requireNonNull(input))

  def digest(): Array[Byte] = engineDigest()

  @throws[DigestException]
  def digest(buf: Array[Byte], offset: Int, len: Int): Int = {
    if (buf == null)
      throw new IllegalArgumentException("No output buffer given")
    if (buf.length - offset < len)
      throw new IllegalArgumentException(
        "Output buffer too small for specified offset and length"
      )
    engineDigest(buf, offset, len)
  }

  def digest(input: Array[Byte]): Array[Byte] = {
    update(input)
    digest()
  }

  def reset(): Unit = engineReset()

  override def toString(): String =
    if (mdProvider == null) mdAlgorithm + " Message Digest"
    else mdAlgorithm + " Message Digest from " + mdProvider.getName()

  /** The digest length, or 0 if the digest neither knows it nor can be cloned.
   */
  final def getDigestLength(): Int = {
    val n = engineGetDigestLength()
    if (n != 0) n
    else
      try clone().asInstanceOf[MessageDigest].digest().length
      catch { case _: CloneNotSupportedException => 0 }
  }

  @throws[CloneNotSupportedException]
  override def clone(): Object = super.clone()
}

object MessageDigest {

  /** A digest of the algorithm, by its standard name, an alias or an OID, in
   *  any case. The built-in digests come first: MD5, SHA-1, SHA-224, SHA-256,
   *  SHA-384, SHA-512, SHA-512/224 and SHA-512/256. Other algorithms come from
   *  the first installed provider which can create them.
   */
  @throws[NoSuchAlgorithmException]
  def getInstance(algorithm: String): MessageDigest = {
    Objects.requireNonNull(algorithm, "null algorithm name")
    val builtin = Digests.create(algorithm)
    if (builtin == null)
      Security.fromProviders("MessageDigest", algorithm)(create(_, algorithm))
    else {
      builtin.mdAlgorithm = algorithm
      builtin
    }
  }

  /** A digest of the installed provider of that name. */
  @throws[NoSuchAlgorithmException]
  @throws[NoSuchProviderException]
  def getInstance(algorithm: String, provider: String): MessageDigest = {
    Objects.requireNonNull(algorithm, "null algorithm name")
    if (provider == null || provider.isEmpty())
      throw new IllegalArgumentException("missing provider")
    val installed = Security.getProvider(provider)
    if (installed == null)
      throw new NoSuchProviderException("no such provider: " + provider)
    getInstance(algorithm, installed)
  }

  /** A digest of the provider, which does not need to be installed. */
  @throws[NoSuchAlgorithmException]
  def getInstance(algorithm: String, provider: Provider): MessageDigest = {
    Objects.requireNonNull(algorithm, "null algorithm name")
    if (provider == null) throw new IllegalArgumentException("missing provider")
    val service = provider.getService("MessageDigest", algorithm)
    if (service == null)
      throw new NoSuchAlgorithmException(
        "no such algorithm: " + algorithm + " for provider " +
          provider.getName()
      )
    create(service, algorithm)
  }

  private def create(
      service: Provider.Service,
      algorithm: String
  ): MessageDigest = {
    val md = service.newInstance(null) match {
      case md: MessageDigest     => md
      case spi: MessageDigestSpi => new Delegate(spi, algorithm)
      case _                     =>
        throw new NoSuchAlgorithmException(s"$service is not a MessageDigest")
    }
    md.mdProvider = service.getProvider()
    md
  }

  /** Compares in time which depends only on the lengths. */
  def isEqual(digesta: Array[Byte], digestb: Array[Byte]): Boolean = {
    if (digesta eq digestb) true
    else if (digesta == null || digestb == null) false
    else if (digesta.length != digestb.length) false
    else {
      var diff = 0
      var i = 0
      while (i < digesta.length) {
        diff |= digesta(i) ^ digestb(i)
        i += 1
      }
      diff == 0
    }
  }

  /** A digest around an implementation which is only a `MessageDigestSpi`. */
  private final class Delegate(spi: MessageDigestSpi, algorithm: String)
      extends MessageDigest(algorithm) {
    override protected[security] def engineGetDigestLength(): Int =
      spi.engineGetDigestLength()
    override protected[security] def engineUpdate(input: Byte): Unit =
      spi.engineUpdate(input)
    override protected[security] def engineUpdate(
        input: Array[Byte],
        offset: Int,
        len: Int
    ): Unit = spi.engineUpdate(input, offset, len)
    override protected[security] def engineUpdate(input: ByteBuffer): Unit =
      spi.engineUpdate(input)
    override protected[security] def engineDigest(): Array[Byte] =
      spi.engineDigest()
    override protected[security] def engineDigest(
        buf: Array[Byte],
        offset: Int,
        len: Int
    ): Int = spi.engineDigest(buf, offset, len)
    override protected[security] def engineReset(): Unit = spi.engineReset()

    override def clone(): Object =
      // Not scala.Cloneable, which is a type of its own on Scala 2.12
      if (spi.isInstanceOf[java.lang.Cloneable]) {
        val copy =
          new Delegate(spi.clone().asInstanceOf[MessageDigestSpi], algorithm)
        copy.mdProvider = mdProvider
        copy
      } else throw new CloneNotSupportedException()
  }
}
