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
