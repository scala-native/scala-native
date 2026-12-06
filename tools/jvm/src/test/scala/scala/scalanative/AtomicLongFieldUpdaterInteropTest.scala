package scala.scalanative

import java.io.File
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.TimeUnit.SECONDS
import javax.tools.ToolProvider

import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.Duration

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.build.{
  Build, Config, Discover, IO, Logger, Mode, NativeConfig, Platform,
  TargetTriple
}
import scala.scalanative.buildinfo.ScalaNativeBuildInfo
import scala.scalanative.util.Scope

class AtomicLongFieldUpdaterInteropTest {
  private val backingSources = Map(
    "Owner.scala" ->
      """|package alfuinterop.owner
         |
         |class Owner {
         |  @volatile var value: Long = 17L
         |  def readBacking(): Long = value
         |}
         |""".stripMargin
  )

  private val callerSources = Map(
    "Owner.java" ->
      """|package alfuinterop.owner;
         |
         |public class Owner {
         |  public volatile long value;
         |  public long readBacking() { throw new AssertionError("typing only"); }
         |}
         |""".stripMargin,
    "Main.scala" ->
      """|package alfuinterop.caller
         |
         |import java.util.concurrent.atomic.AtomicLongFieldUpdater
         |import alfuinterop.owner.Owner
         |
         |object Reader {
         |  def updater(): AtomicLongFieldUpdater[Owner] =
         |    AtomicLongFieldUpdater.newUpdater(classOf[Owner], "value")
         |}
         |
         |final class Subclass extends Owner {
         |  def updater(): AtomicLongFieldUpdater[Owner] =
         |    AtomicLongFieldUpdater.newUpdater(classOf[Owner], "value")
         |}
         |
         |object Main {
         |  private def check(ok: Boolean, detail: String): Unit =
         |    if (!ok) throw new AssertionError(detail)
         |
         |  private def checkReceiver(
         |      updater: AtomicLongFieldUpdater[Owner],
         |      receiver: Owner
         |  ): Unit = {
         |    val written = 0x100000001L
         |    val updated = 0x200000002L
         |    check(updater.get(receiver) == 17L, "initial value")
         |    updater.set(receiver, written)
         |    check(receiver.readBacking() == written, "set did not change field")
         |    check(!updater.compareAndSet(receiver, 17L, updated), "CAS succeeded unexpectedly")
         |    check(receiver.readBacking() == written, "failed CAS changed field")
         |    check(updater.compareAndSet(receiver, written, updated), "CAS failed")
         |    check(receiver.readBacking() == updated, "successful CAS did not change field")
         |    check(updater.get(receiver) == updated, "get after CAS")
         |  }
         |
         |  def main(args: Array[String]): Unit = {
         |    val mode = args.head
         |    val updater = mode match {
         |      case "reader" =>
         |        val updater = Reader.updater()
         |        checkReceiver(updater, new Owner)
         |        updater
         |      case "subclass" =>
         |        val receiver = new Subclass
         |        val updater = receiver.updater()
         |        // For a public field, a subclass caller can still update a base receiver.
         |        checkReceiver(updater, new Owner)
         |        checkReceiver(updater, receiver)
         |        updater
         |      case other => throw new AssertionError(s"Unexpected fixture mode: $other")
         |    }
         |    println(s"$mode: valid receiver checks passed")
         |
         |    try {
         |      updater.get(null)
         |      throw new AssertionError("Null receiver did not throw ClassCastException")
         |    } catch {
         |      case _: ClassCastException => ()
         |    }
         |    println(s"$mode: null receiver rejected")
         |  }
         |}
         |""".stripMargin
  )

  @Test def publicLongReceiverAcrossPackages(): Unit = {
    assumeTrue(
      "This test executes a host executable on Linux, macOS or Windows",
      Platform.isLinux || Platform.isMac || Platform.isWindows
    )
    val clang = Discover.clang()
    val target = TargetTriple.parse(Discover.targetTriple(clang))
    val hostOS =
      if (Platform.isLinux) target.os == TargetTriple.OS.Linux
      else if (Platform.isMac)
        target.os == TargetTriple.OS.Darwin || target.os == TargetTriple.OS.MacOSX
      else target.os == TargetTriple.OS.Win32
    assumeTrue(
      s"Clang target $target must match the local host",
      hostOS && target.arch == Platform.hostArch
    )

    val tmp = Files.createTempDirectory("native-atomic-long-updater-")
    try
      Scope { implicit scope =>
        val backing = Files.createDirectory(tmp.resolve("backing"))
        val caller = Files.createDirectory(tmp.resolve("caller"))

        // Compile the two sides separately, as in MissingSymbolsTest: the Java
        // declaration supplies public field metadata, not executable code.
        NIRCompiler.withSourceDir(backingSources) { sources =>
          compileScala(
            sources.resolve("Owner.scala"),
            backing,
            tmp.resolve("backing-compile.log"),
            Nil
          )
        }
        NIRCompiler.withSourceDir(callerSources) { sources =>
          compileCaller(sources, caller, tmp)
        }
        val ownerNir = "alfuinterop/owner/Owner.nir"
        assertTrue(Files.isRegularFile(backing.resolve(ownerNir)))
        assertFalse(Files.exists(caller.resolve(ownerNir)))

        val runtime = ScalaNativeBuildInfo.nativeRuntimeClasspath
          .split(File.pathSeparator)
          .map(Paths.get(_))
          .toSeq

        val config = Config.empty
          .withBaseDir(tmp.resolve("build"))
          .withModuleName("atomic-long-updater-test")
          .withMainClass(Some("alfuinterop.caller.Main"))
          .withClassPath(runtime ++ Seq(backing, caller))
          .withCompilerConfig(
            NativeConfig.empty
              .withClang(clang)
              .withClangPP(Discover.clangpp())
              .withCompileOptions(Discover.compileOptions())
              .withLinkingOptions(Discover.linkingOptions())
              .withMode(Mode.debug)
              .withOptimize(false)
              .withMultithreading(true)
              .withLinkStubs(false)
          )
          .withLogger(Logger.nullLogger)

        // Build is not cancellable. Wait for its completion before closing the
        // Scope or deleting the work directory, even if the test is interrupted.
        val build = Build.build(config)
        waitForTermination {
          Await.ready(build, Duration.Inf)
          ()
        }
        if (Thread.currentThread().isInterrupted())
          throw new InterruptedException("Interrupted during the Native build")
        val artifact = build.value.get.get
        val failures = Seq("reader", "subclass")
          .flatMap(mode => runFixture(artifact, tmp, mode))
        assertTrue(failures.mkString("\n"), failures.isEmpty)
      }
    finally IO.deleteRecursive(tmp)
  }

  private def compileCaller(sources: Path, caller: Path, tmp: Path): Unit = {
    // Use javac's ACC_VOLATILE classfile flag. A Java source passed directly to
    // scalac does not expose the same volatile field metadata on both axes.
    val stub = Files.createDirectory(tmp.resolve("java-stub"))
    val javac = ToolProvider.getSystemJavaCompiler()
    assertNotNull("A JDK is needed to compile the Java symbol fixture", javac)
    assertEquals(
      "javac failed to compile the Java symbol fixture",
      0,
      javac.run(
        null,
        null,
        null,
        "-proc:none",
        "-d",
        stub.toString,
        sources.resolve("Owner.java").toString
      )
    )

    // The classfile directory is only a typing input, not a link input.
    compileScala(
      sources.resolve("Main.scala"),
      caller,
      tmp.resolve("caller-compile.log"),
      Seq(stub)
    )
  }

  private def compileScala(
      source: Path,
      out: Path,
      logFile: Path,
      compileOnlyClasspath: Seq[Path]
  ): Unit = {
    // Match NIRCompiler's normal compiler/plugin setup. Use its source-dir
    // helper, but launch both compilers here so the typing-only classpath
    // and a bounded, drained subprocess stay local to this test.
    val compiler =
      if (ScalaNativeBuildInfo.scalaVersion.startsWith("3"))
        "dotty.tools.dotc.Main"
      else "scala.tools.nsc.Main"
    val classpath = (compileOnlyClasspath.map(_.toString) ++ Seq(
      ScalaNativeBuildInfo.compileClasspath,
      ScalaNativeBuildInfo.nativeRuntimeClasspath
    )).mkString(File.pathSeparator)
    val java = Paths.get(
      sys.props("java.home"),
      "bin",
      if (Platform.isWindows) "java.exe" else "java"
    )
    val command = Seq(
      java.toString,
      "-cp",
      ScalaNativeBuildInfo.scalacJars,
      compiler,
      "-d",
      out.toString,
      "-cp",
      classpath,
      s"-Xplugin:${ScalaNativeBuildInfo.pluginJar}",
      source.toString
    )
    val (exit, log) = runProcess(command, logFile, 60)
    assertEquals(
      s"$source compilation failed or timed out:\n$log",
      Some(0),
      exit
    )
  }

  private def runFixture(
      executable: Path,
      tmp: Path,
      mode: String
  ): Option[String] = {
    val command = Seq(executable.toAbsolutePath.toString, mode)
    val (exit, log) = runProcess(command, tmp.resolve(s"$mode.log"), 20)
    val lines = log.split("\n").map(_.trim)
    exit match {
      case None => Some(s"$mode timed out:\n$log")
      case Some(code)
          if code != 0 ||
            !lines.contains(s"$mode: valid receiver checks passed") ||
            !lines.contains(s"$mode: null receiver rejected") =>
        Some(s"$mode exited with $code:\n$log")
      case _ => None
    }
  }

  private def runProcess(
      command: Seq[String],
      output: Path,
      timeoutSeconds: Long
  ): (Option[Int], String) = {
    val process = new ProcessBuilder(command: _*)
      .directory(output.getParent.toFile)
      .redirectErrorStream(true)
      .redirectOutput(output.toFile)
      .start()
    val finished =
      try process.waitFor(timeoutSeconds, SECONDS)
      finally {
        if (process.isAlive()) {
          process.destroyForcibly()
          waitForTermination {
            process.waitFor()
            ()
          }
        }
      }

    val exit = if (finished) Some(process.exitValue()) else None
    (exit, new String(Files.readAllBytes(output), UTF_8))
  }

  private def waitForTermination(waitOnce: => Unit): Unit = {
    var complete = false
    var interrupted = false
    try {
      while (!complete) {
        try {
          waitOnce
          complete = true
        } catch {
          case _: InterruptedException => interrupted = true
        }
      }
    } finally {
      if (interrupted) Thread.currentThread().interrupt()
    }
  }
}
