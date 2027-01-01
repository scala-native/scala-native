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

// Ported from Apache Harmony

import java.nio.ByteBuffer

abstract class MessageDigestSpi {

  /** The digest length in bytes, or 0 if it is not known. */
  protected[security] def engineGetDigestLength(): Int = 0

  protected[security] def engineUpdate(input: Byte): Unit

  protected[security] def engineUpdate(
      input: Array[Byte],
      offset: Int,
      len: Int
  ): Unit

  protected[security] def engineUpdate(input: ByteBuffer): Unit = {
    if (input.hasRemaining()) {
      if (input.hasArray()) {
        val position = input.position()
        val limit = input.limit()
        engineUpdate(
          input.array(),
          input.arrayOffset() + position,
          limit - position
        )
        input.position(limit)
      } else {
        val tmp = new Array[Byte](Math.min(input.remaining(), 8192))
        while (input.hasRemaining()) {
          val n = Math.min(input.remaining(), tmp.length)
          input.get(tmp, 0, n)
          engineUpdate(tmp, 0, n)
        }
      }
    }
  }

  protected[security] def engineDigest(): Array[Byte]

  /** Completes the digest into `buf`, `len` has to fit the whole digest. */
  @throws[DigestException]
  protected[security] def engineDigest(
      buf: Array[Byte],
      offset: Int,
      len: Int
  ): Int = {
    val tmp = engineDigest()
    if (len < tmp.length)
      throw new DigestException("partial digests not returned")
    if (offset < 0 || buf.length - offset < tmp.length)
      throw new DigestException(
        "insufficient space in the output buffer to store the digest"
      )
    System.arraycopy(tmp, 0, buf, offset, tmp.length)
    tmp.length
  }

  protected[security] def engineReset(): Unit

  @throws[CloneNotSupportedException]
  override def clone(): Object = super.clone()
}
