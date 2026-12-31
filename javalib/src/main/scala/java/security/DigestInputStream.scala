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
