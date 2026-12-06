package org.scalanative.testsuite.javalib.lang.management

import java.io.{BufferedReader, InputStreamReader}
import java.lang.management.ManagementFactory

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class RuntimeMXBeanTestOnJDK10 {

  private def hostnameCommand(): Option[String] =
    try {
      val proc = new ProcessBuilder("hostname").start()
      val reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream()))
      val line = reader.readLine()
      reader.close()
      if (proc.waitFor() == 0 && line != null) Some(line.trim()) else None
    } catch { case _: java.io.IOException => None }

  @Test def getNameIsPidAtHostname(): Unit = {
    val bean = ManagementFactory.getRuntimeMXBean()
    val pid = bean.getPid()
    assertTrue(s"pid: $pid", pid > 0L)

    val name = bean.getName()
    val prefix = s"$pid@"
    assertTrue(s"name: $name", name.startsWith(prefix))
    assertTrue(s"name: $name", name.length > prefix.length)

    // The JVM reports localhost when the host name does not resolve
    assumeFalse("JVM", Platform.executingInJVM)
    val hostname = hostnameCommand()
    assumeTrue("hostname command not available", hostname.isDefined)
    assertEquals(prefix + hostname.get, name)
  }
}
