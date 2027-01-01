package build

import sbt.Keys._
import sbt._
import sbt.util.DiskActionCacheStore

import java.io.File
import java.net.URI
import java.util.Locale

import scala.collection.mutable

import com.jsuereth.sbtpgp.PgpKeys
import com.jsuereth.sbtpgp.PgpKeys.publishSigned
import com.typesafe.tools.mima.core._
import com.typesafe.tools.mima.plugin.MimaPlugin.autoImport._

// Hack warning: special object mimicking build-info plugin outputs, defined in project/ScalaNativeBuildInfo
import scala.scalanative.ScalaNativeBuildInfo
import scala.scalanative.sbtplugin.ScalaNativePlugin.autoImport._

import build.ScalaVersions.sbt2Version
import sbtbuildinfo.BuildInfoPlugin.autoImport._
import xsbti.HashedVirtualFileRef

import MyScalaNativePlugin.isGeneratingForIDE
import ScriptedPlugin.autoImport._

object Settings {
  private lazy val isCI: Boolean = sys.env.contains("CI")
  private lazy val isWindows: Boolean = scala.util.Properties.isWin

  lazy val fetchScalaSource = taskKey[File](
    "Fetches the scala source for the current scala version"
  )

  lazy val publishScalalibLocal = taskKey[Unit](
    "Publish scalalib to the local Ivy cache for scala3lib dependency resolution"
  )

  lazy val shouldPartest = settingKey[Boolean](
    "Whether we should partest the current scala version: the latest one in its binary version"
  )

  lazy val javaVersion = settingKey[Int](
    "The major Java SDK version that should be assumed for compatibility. " +
      "Defaults to what sbt is running with."
  )

  // JDK version we are running with
  lazy val thisBuildSettings = Def.settings(
    organization := "org.scala-native",
    version := ScalaNativeBuildInfo.version,
    Global / javaVersion := {
      val fullVersion = System.getProperty("java.version")
      val v = fullVersion.stripPrefix("1.").takeWhile(_.isDigit).toInt
      sLog.value.info(s"Detected JDK version $v")
      if (v < 8)
        throw new MessageOnlyException(
          "This build requires JDK 8 or later. Aborting."
        )
      v
    },
    // Windows: Disk ActionCache rewrites same-digest jars into CAS symlinks; skip that
    // when the compiler still holds exportJars plugin jars open.
    Global / cacheStores := {
      if (isWindows) {
        val converter = fileConverter.value
        val disk =
          DiskActionCacheStore(localCacheDirectory.value.toPath, converter)
        Seq(new SameDigestSafeActionCacheStore(disk, converter))
      } else (Global / cacheStores).value
    },
    Global / concurrentRestrictions += Tags.limit(Tags.Publish, 1),
    Global / concurrentRestrictions ++= {
      if (isCI && isWindows) Seq(Tags.limitAll(1))
      else if (isCI) Seq(Tags.limit(Tags.Compile, 1))
      else Nil
    },
    Global / onLoad ~= { prev =>
      if (!isWindows) try {
        import java.nio.file._
        val gitPath = Paths.get(".git")
        // git worktrees expose `.git` as a file pointing at the real git dir
        if (Files.isDirectory(gitPath)) {
          val hooksDir = gitPath.resolve("hooks")
          val preCommit = hooksDir.resolve("pre-commit")
          Files.createDirectories(hooksDir)
          Files.write(
            preCommit,
            """|#!/bin/sh
               |set -eux
               |CHECK_MODIFIED_ONLY=1 ./scripts/check-lint.sh
               |""".stripMargin.getBytes()
          )
          preCommit.toFile.setExecutable(true)
        }
      } catch {
        case e: Exception =>
          System.err.println(s"Error checking git hooks: ${e.getMessage}")
      }
      prev
    }
  )

// Generate project name from project id.
  private[build] def projectName(id: String): String = {
    // Convert "SomeName" to "some-name".
    id.replaceAll(
      "([a-z])([A-Z]+)",
      "$1-$2"
    ).toLowerCase
  }

  lazy val commonSettings = Def.settings(
    name := projectName(thisProject.value.id),
    scalacOptions ++= Seq(
      "-deprecation",
      "-unchecked",
      "-feature"
    ) ++ CrossVersion
      .partialVersion(scalaVersion.value)
      .fold(Seq.empty[String]) {
        case (2, _) =>
          Seq("-encoding", "utf8", "-Xsource:3")
        case _ =>
          Seq(
            "-encoding:utf8",
            // Tests intentionally use expressions like `-1.toUByte`
            "-Wconf:msg=Illegal literal:s",
            // Test names ported from JVM testsuites encode JVM method signatures,
            // e.g. test_write_$CII, which requires `$` in identifiers
            "-Wconf:msg=which is reserved for internal compiler use:s",
            "-Wconf:msg=Catching Throwable:s"
          )
      },
    scalacOptions ++= fatalWarningsOptions(scalaVersion.value),
    javaReleaseSettings,
    mimaSettings,
    docsSettings,
    scalacOptions ++= ignoredScalaDeprecations(scalaVersion.value),
    publishLocal := publishLocal.tag(Tags.Publish).value
  )

  /** Fatal warnings only for the default Scala versions, not for cross or
   *  backport builds.
   */
  def fatalWarningsEnabled(scalaVersion: String): Boolean =
    sys.env.get("BACKPORT_RELEASE").isEmpty &&
      Set(
        ScalaVersions.scala212,
        ScalaVersions.scala213,
        ScalaVersions.scala3,
        // sbt 2.x plugin
        ScalaVersions.sbt2ScalaVersion
      ).contains(scalaVersion)

  def fatalWarningsOptions(scalaVersion: String): Seq[String] =
    if (!fatalWarningsEnabled(scalaVersion)) Nil
    else Seq("-Werror")

  def targetJDKVersion(scalaVersion: String) =
    CrossVersion.partialVersion(scalaVersion) match {
      case Some((3, minor)) if minor >= 8 => 17
      case _                              => 8
    }
  // Target version as a string, for javac -target and -source flags - jdk 8 compatible
  def targetJDKVersionString(jdkVersion: Int) =
    jdkVersion match {
      case 8       => "1.8"
      case version => version.toString
    }

  def javaReleaseSettings = {
    def patchVersion(prefix: String, scalaVersion: String): Int =
      scalaVersion.stripPrefix(prefix).takeWhile(_.isDigit).toInt
    Def.settings(
      Compile / scalacOptions += {
        val jdkVersion = targetJDKVersion(scalaVersion.value)
        s"-release:$jdkVersion"
      },
      // Otherwise javac targets the JDK running the build
      Compile / javacOptions ++= Seq(
        "--release",
        targetJDKVersion(scalaVersion.value).toString
      ),
      noJavaReleaseSettings(Test)
    )
  }

  def isScalacJDKTargetOption(scalacOption: String): Boolean = {
    def isFlag(name: String) =
      scalacOption == name || scalacOption.startsWith(s"$name:")
    isFlag("-target") || isFlag("-Xtarget") || isFlag("-release")
  }

  def noJavaReleaseSettings(scope: Configuration) = Def.settings(
    scope / scalacOptions ~= {
      _.filterNot(isScalacJDKTargetOption)
    },
    scope / javacOptions := {
      val prev = javacOptions.value
      val targetVersion =
        targetJDKVersionString(targetJDKVersion(scalaVersion.value))
      prev.filterNot { opt =>
        opt == targetVersion ||
        opt == "-source" || opt.startsWith("-source") ||
        opt == "-target" || opt.startsWith("-target")
      }
    }
  )

  // Docs and API settings
  lazy val docsSettings: Seq[Setting[_]] = {
    val javaDocBaseURL: String = "https://docs.oracle.com/javase/8/docs/api/"
    // partially ported from Scala.js
    Def.settings(
      autoAPIMappings := true,
      exportJars := true, // required so ScalaDoc linking works
      // Don't fail on Scaladoc warnings (e.g., unresolved links to Java classes)
      Compile / doc / scalacOptions --= Seq("-Werror"),
      // Add Java Scaladoc mapping
      apiMappings ++= Def.uncached {
        val optRTJar = {
          val bootClasspath = System.getProperty("sun.boot.class.path")
          if (bootClasspath != null) {
            val jars = bootClasspath.split(java.io.File.pathSeparator)

            def matches(path: String, name: String): Boolean =
              path.endsWith(s"${java.io.File.separator}$name.jar")

            jars
              .find(matches(_, "rt")) // most JREs
              .map(file)
          } else {
            val scalaExtDirs = Option(System.getProperty("scala.ext.dirs"))
            scalaExtDirs.map(extDirs => file(extDirs) / "rt.jar")
          }
        }

        optRTJar.fold(Map.empty[HashedVirtualFileRef, URI]) { rtJar =>
          assert(rtJar.exists(), s"$rtJar does not exist")
          Map(
            fileConverter.value.toVirtualFile(rtJar.toPath) -> uri(
              javaDocBaseURL
            )
          )
        }
      },
      /* Add a second Java Scaladoc mapping for cases where Scala actually
       * understands the jrt:/ filesystem of Java 9.
       */
      apiMappings += Def.uncached {
        val docsPath = file("/modules/java.base").toPath
        fileConverter.value.toVirtualFile(docsPath) -> uri(javaDocBaseURL)
      },
      Compile / doc / sources := {
        val prev = (Compile / doc / sources).value
        val isWindows = System
          .getProperty("os.name", "unknown")
          .toLowerCase(Locale.ROOT)
          .startsWith("windows")
        if (isWindows && isCI) Nil
        else prev
      }
    )
  }

  lazy val disabledDocsSettings = Def.settings(
    Compile / doc / sources := Nil
  )

  /** Scaladoc 3 prefers JDK classes over the ones defined in javalib and fails
   *  on members missing in the JDK, so it is run by a dedicated launcher, see
   *  https://github.com/scala/scala3/issues/16709
   *
   *  Generated only for the published artifacts. The launcher does not work
   *  since Scala 3.8.2, which always reads the classes of the running JDK
   *  first.
   */
  lazy val javalibScala3DocsSettings: Seq[Setting[_]] = Def.settings(
    Compile / doc / sources := {
      val prev = (Compile / doc / sources).value
      if (scalaVersion.value == ScalaVersions.scala3PublishVersion) prev
      else Nil
    },
    Compile / doc := Def.uncached {
      val log = streams.value.log
      val converter = fileConverter.value
      val out = (Compile / doc / target).value
      val hasSources = (Compile / doc / sources).value.nonEmpty
      val launcher =
        (ThisBuild / baseDirectory).value / "project" / "scaladoc" / "JavalibScaladoc.scala"
      val scaladocJars = (Compile / doc / scalaInstance).value.allJars.toSeq
      val classpath = (Compile / dependencyClasspath).value
        .map(entry => converter.toPath(entry.data).toFile)
      val classes = (Compile / classDirectory).value
      val _ = (Compile / compile).value
      val apiOptions = Opts.doc.externalAPIScala3(
        (Compile / doc / apiMappings).value.map {
          case (ref, api) => converter.toPath(ref).toFile -> api
        }
      )
      // Not used when reading TASTy
      val ignoredOptions = Seq("-Xplugin", "-P:", "-Wconf")
      val options = (Compile / doc / scalacOptions).value
        .filterNot(opt => ignoredOptions.exists(opt.startsWith(_)))

      IO.delete(out)
      IO.createDirectory(out)
      if (hasSources) IO.withTemporaryDirectory { tmp =>
        val exitCode = Fork.java(
          ForkOptions()
            .withOutputStrategy(LoggedOutput(log))
            .withRunJVMOptions(
              Vector("-Xmx2G", "-Xss4M", "-cp", Path.makeString(scaladocJars))
            ),
          Seq(
            "dotty.tools.scripting.Main",
            "-usejavacp",
            "-script",
            launcher.getAbsolutePath,
            classes.getAbsolutePath,
            (tmp / "java.base.jar").getAbsolutePath,
            "-d",
            out.getAbsolutePath,
            "-classpath",
            Path.makeString(classpath)
          ) ++ options ++ apiOptions
        )
        if (exitCode != 0)
          sys.error(s"Scaladoc for javalib failed with exit code $exitCode")
      }
      out
    }
  )

  /** Leaves out javalib packages that are not a part of the JDK API */
  lazy val javalibDocsSkipInternals: Seq[Setting[_]] = Def.settings(
    Compile / doc / scalacOptions ++= {
      if (scalaVersion.value.startsWith("3."))
        // -skip-by-id does not skip nested packages
        Seq("-skip-by-regex:(niocharset|scala\\.scalanative)(\\..*)?")
      else Seq("-skip-packages", "niocharset:scala.scalanative")
    }
  )

  // MiMa
  lazy val mimaSettings = Seq(
    mimaFailOnNoPrevious := false,
    mimaBinaryIssueFilters ++= BinaryIncompatibilities.moduleFilters
      .getOrElse(name.value, Nil),
    mimaPreviousArtifacts ++= {
      // The previous releases of Scala Native with which this version is binary compatible.
      val binCompatVersions = Set("0.5.11", "0.5.12")
      binCompatVersions
        .map { version =>
          ModuleID(organization.value, moduleName.value, version)
            .cross(crossVersion.value)
        }
    }
  )
  lazy val disableMimaSettings = Seq(
    mimaPreviousArtifacts := Set.empty
  )

  // Publishing
  lazy val basePublishSettings: Seq[Setting[_]] = Seq(
    homepage := Some(uri("http://www.scala-native.org")),
    startYear := Some(2015),
    licenses := Seq(
      License(
        "BSD-like",
        uri("http://www.scala-lang.org/downloads/license.html")
      )
    ),
    developers := List(
      Developer(
        email = "denys.shabalin@epfl.ch",
        id = "densh",
        name = "Denys Shabalin",
        url = uri("http://den.sh")
      ),
      Developer(
        id = "wojciechmazur",
        name = "Wojciech Mazur",
        email = "wmazur@virtuslab.com",
        url = uri("https://github.com/WojciechMazur")
      )
    ),
    scmInfo := Some(
      ScmInfo(
        browseUrl = uri("https://github.com/scala-native/scala-native"),
        connection = "scm:git:git@github.com:scala-native/scala-native.git"
      )
    ),
    pomExtra := (
      <issueManagement>
        <system>GitHub Issues</system>
        <url>https://github.com/scala-native/scala-native/issues</url>
      </issueManagement>
    ),
    Compile / publishArtifact := true,
    Test / publishArtifact := false
  ) ++ mimaSettings

  def publishSettings(verScheme: Option[String]): Seq[Setting[_]] =
    Def.settings(
      basePublishSettings,
      mavenPublishSettings,
      versionScheme := verScheme
    )

  /** Based on Scala.js versioning policy Constants for the `verScheme`
   *  parameter of `publishSettings`.
   *
   *  sbt does not define constants in its API for `versionScheme`. It specifies
   *  some strings instead. We use the following version schemes, depending on
   *  the artifacts and the versioning policy in `VERSIONING.md`:
   *
   *    - `"strict"` for artifacts whose public API can break in patch releases
   *    - `"pvp"` for artifacts whose public API can break in minor releases
   *    - `"semver-spec"` for artifacts whose public API can only break in major
   *      releases (e.g., `nativelib`)
   *
   *  At the moment, we only set the version scheme for artifacts in the
   *  "library ecosystem", i.e., javalib nativelib etc. Artifacts of the "tools
   *  ecosystem" do not have a version scheme set.
   *
   *  See also https://www.scala-sbt.org/1.x/docs/Publishing.html#Version+scheme
   */
  object VersionScheme {
    final val BreakOnPatch = "strict"
    final val BreakOnMinor = "pvp"
    final val BreakOnMajor = "early-semver"
  }

  lazy val mavenPublishSettings = Def.settings(
    publishMavenStyle := true,
    pomIncludeRepository := (_ => false),
    publishTo := {
      val centralSnapshots =
        "https://central.sonatype.com/repository/maven-snapshots/"
      if (isSnapshot.value) Some("central-snapshots" at centralSnapshots)
      else localStaging.value
    },
    credentials ++= {
      for {
        user <- sys.env.get("SONATYPE_USER")
        password <- sys.env.get("SONATYPE_PASSWORD")
      } yield Credentials(
        realm = "Sonatype Nexus Repository Manager",
        host = "central.sonatype.com",
        userName = user,
        passwd = password
      )
    }.toSeq
  )

  lazy val noPublishSettings = Def.settings(
    disabledDocsSettings,
    publishArtifact := false,
    packagedArtifacts := Def.uncached(Map.empty),
    publish := Def.uncached(()),
    publishLocal := Def.uncached(()),
    publish / skip := true
  )

  // Tests
  /* sbt 2.1.3 on Windows can lose the last results a forked test JVM sends
   * right before it exits, and then fails the run as exiting with code 0
   * before completion. Delaying the exit lets sbt read them first.
   */
  lazy val forkedJUnitSettings = Def.settings(
    Test / fork := true,
    Test / sourceGenerators += Def.task {
      val file = (Test / sourceManaged).value / "ForkExitDelay.java"
      IO.write(
        file,
        """package scala.scalanative.build;
          |
          |public final class ForkExitDelay
          |    extends org.junit.runner.notification.RunListener {
          |  static {
          |    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
          |      try { Thread.sleep(500); } catch (InterruptedException e) {}
          |    }));
          |  }
          |}
          |""".stripMargin
      )
      Seq(file)
    }.taskValue,
    Test / testOptions += Tests.Argument(
      TestFrameworks.JUnit,
      "--run-listener=scala.scalanative.build.ForkExitDelay"
    )
  )

  private val unicodeEnvValue = 0x2192.toChar.toString

  /* The charset used for the environment of a child process depends on the
   * locale, the JDK version and -Dfile.encoding, so no single system property
   * tells it. Start a child process to see if the value arrives as UTF-8.
   */
  private lazy val canPassUnicodeEnvValue: Boolean =
    scala.util.Properties.isWin || scala.util
      .Try {
        val builder =
          new ProcessBuilder(
            "sh",
            "-c",
            "printf %s \"$SCALA_NATIVE_ENV_PROBE\""
          )
        builder.environment().put("SCALA_NATIVE_ENV_PROBE", unicodeEnvValue)
        val process = builder.start()
        val received = process.getInputStream().readAllBytes()
        // A failed shell says nothing about the encoding
        process.waitFor() != 0 ||
          java.util.Arrays.equals(received, unicodeEnvValue.getBytes("UTF-8"))
      }
      .getOrElse(true) // Without an answer let the test tell

  lazy val testsCommonSettings = Def.settings(
    // Tests use deprecated JDK APIs on purpose, the set depends on the build JDK
    scalacOptions ++= {
      if (!fatalWarningsEnabled(scalaVersion.value)) Nil
      else Seq("-Wconf:cat=deprecation&origin=java\\..*:s")
    },
    Test / testOptions ++= Seq(
      Tests.Argument(TestFrameworks.JUnit, "-a", "-s")
    ),
    Test / envVars ++= Def.uncached {
      Map(
        "USER" -> System.getProperty("user.name"),
        "HOME" -> System.getProperty("user.home"),
        "SCALA_NATIVE_ENV_WITH_EQUALS" -> "1+1=2",
        "SCALA_NATIVE_ENV_WITHOUT_VALUE" -> "",
        "SCALA_NATIVE_ENV_WITH_UNICODE" -> unicodeEnvValue,
        "SCALA_NATIVE_ENV_WITH_UNICODE_ENCODABLE" ->
          canPassUnicodeEnvValue.toString,
        "Scala_Native_Env_Mixed_Case" -> "mixed",
        "SCALA_NATIVE_USER_DIR" -> System.getProperty("user.dir")
      )
    },
    // Some of the tests are designed with an assumptions about default encoding
    // Make sure that tests run on JVM are using default defaults
    Test / javaOptions ++= Seq(
      "-Dfile.encoding=UTF-8" // Windows uses Cp1250 as default
    )
  )

  lazy val testsExtCommonSettings = Def.settings(
    Test / testOptions ++= Seq(
      Tests.Argument(TestFrameworks.JUnit, "-a", "-s")
    )
  )

  lazy val disabledTestsSettings = {
    def testsTaskUnsupported[T] = Def.task[T] {
      throw new MessageOnlyException(
        s"""|Usage of this task in ${(thisProject / name).value} project is not supported in this build.
            |To run tests use explicit syntax containing name of project: <project_name>/<task>.
            |You can also use one of predefined aliases: test-all, test-tools, test-runtime, test-scripted.
            |""".stripMargin
      )
    }

    Def.settings(
      inConfig(Test) {
        Seq(
          test / aggregate := false,
          test := testsTaskUnsupported.value,
          testOnly / aggregate := false,
          testOnly := testsTaskUnsupported.value,
          testQuick / aggregate := false,
          testQuick := testsTaskUnsupported.value,
          executeTests / aggregate := false,
          executeTests := Def.uncached:
            Tests.processResults(Seq.empty)
        )
      }
    )
  }

  // Get all denylisted tests from a file
  def denylistedFromFile(
      file: File,
      ignoreMissing: Boolean = false
  ): Set[String] =
    if (file.exists())
      IO.readLines(file)
        .filter(l => l.nonEmpty && !l.startsWith("#"))
        .toSet
    else {
      if (ignoreMissing) System.err.println(s"Ignore not existing file $file")
      else throw new RuntimeException(s"Missing file: $file")
      Set.empty
    }

  // Get all scala sources from a directory
  def allScalaFromDir(dir: File): Seq[(String, java.io.File)] =
    (dir ** "*.scala").get().flatMap { file =>
      file.relativeTo(dir) match {
        case Some(rel) => List((rel.toString.replace('\\', '/'), file))
        case None      => Nil
      }
    }

  // Check the coherence of the denylist against the files found.
  def checkDenylistCoherency(
      denylist: Set[String],
      sources: Seq[(String, File)]
  ) = {
    val allClasses = sources.map(_._1).toSet
    val nonexistentDenylisted = denylist.diff(allClasses)
    if (nonexistentDenylisted.nonEmpty) {
      throw new AssertionError(
        s"Sources not found for denylisted tests:\n$nonexistentDenylisted"
      )
    }
  }

  def sharedTestSource(withDenylist: Boolean) = Def.settings(
    Test / unmanagedSources ++= {
      val denylist: Set[String] =
        if (withDenylist)
          denylistedFromFile(
            (Test / resourceDirectory).value / "DenylistedTests.txt"
          )
        else Set.empty

      // start from scala to avoid jdk specific tests
      // baseDirectory = project/{native,jvm}/.{binVersion}
      val testsRootDir = baseDirectory.value.getParentFile.getParentFile
      val sharedTestsDir = testsRootDir / "shared/src/test"
      val `sources 2.12+` = Seq(sharedTestsDir / "scala-2.12+")
      val `sources 2.13+` = `sources 2.12+` :+ sharedTestsDir / "scala-2.13+"
      val extraSharedDirectories =
        scalaVersionsDependendent(scalaVersion.value)(Seq.empty[File]) {
          case (2, 12) => `sources 2.12+`
          case (2, 13) => `sources 2.13+`
          case (3, _)  => `sources 2.13+`
        }
      val sharedScalaSources =
        scalaVersionDirectories(sharedTestsDir, "scala", scalaVersion.value)
          .++(extraSharedDirectories)
          .flatMap(allScalaFromDir(_))
      // Denylist contains relative paths from inside of scala version directory (scala, scala-2, etc.)
      // List content of all scala directories when checking denylist coherency
      val allScalaSources = sharedTestsDir
        .listFiles()
        .toList
        .filter(_.getName().startsWith("scala"))
        .flatMap(allScalaFromDir(_))
      checkDenylistCoherency(denylist, allScalaSources)

      sharedScalaSources.collect {
        case (path, file) if !denylist.contains(path) => file
      }
    },
    Test / unmanagedResourceDirectories += {
      val testsRootDir = baseDirectory.value.getParentFile.getParentFile
      testsRootDir / "shared/src/test/resources"
    }
  )

  // require-{scalaX,jdkN,scalaX-jdkN} test source directories
  lazy val javaVersionTestSourceDirectories = Def.settings(
    Test / unmanagedSourceDirectories ++= {
      val testsRootDir = baseDirectory.value.getParentFile.getParentFile
      val testDirs = List(
        testsRootDir / "shared/src/test",
        baseDirectory.value.getParentFile / "src/test"
      )
      val scalaVersions = CrossVersion
        .partialVersion(scalaVersion.value)
        .collect {
          case (3, minor) => "3" :: 0.to(minor.toInt).map("3." + _).toList
          case (2, minor) => List("2", s"2.$minor")
        }
        .getOrElse(sys.error("Unsupported Scala version"))
      // Java 8 is reference so start at 9
      for {
        testDir <- testDirs
        jdkVersion <- 9 to (Global / javaVersion).value
        requireJDK = s"jdk${jdkVersion}"
        scalaVersion <- scalaVersions
        requireScala = s"scala${scalaVersion}"
        requireDir <- List(
          testDir / s"require-$requireScala",
          testDir / s"require-$requireJDK",
          testDir / s"require-$requireScala-$requireJDK"
        )
      } yield requireDir
    }.distinct
  )

  lazy val javaVersionSharedTestSources = Def.settings(
    javaVersionTestSourceDirectories,
    Test / sourceGenerators += Def.task {
      val nio = file(
        "shared/src/test/scala/org/scalanative/testsuite/javalib/nio"
      )
      // Templates for test file that are hard to decouple to jdk-specific versions
      val resolvableSources = Seq(
        nio / "BufferAdapter.scala.template",
        nio / "ByteBufferTest.scala.template"
      )

      resolvableSources.map { relativePath =>
        val baseDir =
          (Test / baseDirectory).value.getParentFile().getParentFile()
        val outFile =
          (Test / sourceManaged).value / "jdk-resolved" / relativePath
            .toString()
            .stripSuffix(".template")
        val jdkVersion = (Test / javaVersion).value
        println(
          s"Adapting ${relativePath} to JDK $jdkVersion"
        )
        IO.write(
          outFile,
          9.to(jdkVersion)
            .foldLeft(IO.read(baseDir / relativePath.toString())) {
              case (source, jdkVersion) =>
                source
                  .replace(s"/* >>REQUIRE-JDK-$jdkVersion", "")
                  .replace(s"<<REQUIRE-JDK-$jdkVersion */", "")
            }
        )
        outFile
      }
    }.taskValue
  )

  lazy val testInterfaceCommonSourcesSettings: Seq[Setting[_]] = {
    def unmanagedSources(baseDirectory: File, dir: String) = baseDirectory
      .getParentFile()
      .getParentFile() / s"test-interface-common/src/$dir/scala"
    def setSourceDirectory(scope: Configuration, dirName: String) =
      scope / unmanagedSourceDirectories += unmanagedSources(
        baseDirectory.value,
        dirName
      )

    Def.settings(
      setSourceDirectory(Compile, "main"),
      setSourceDirectory(Test, "test")
    )
  }

  // Projects
  def compilerVersionSpecificSourceDirs(
      sourceDirectory: File,
      scalaVersion: String,
      log: sbt.util.Logger
  ): List[File] = {
    def parseVersionRange(dirName: String): Option[VersionsRange] =
      dirName match {
        case s"scala-since_${Version(version)}" =>
          Some:
            VersionsRange(start = version, end = Version.Max)
        case s"scala-until_${Version(version)}" =>
          Some:
            VersionsRange(start = Version.Min, end = version)
        case s"scala-between_${Version(start)}_${Version(end)}" =>
          Some:
            VersionsRange(start = start, end = end)
        case _ => None
      }
    val currentVersion = Version
      .unapply(scalaVersion)
      .getOrElse(sys.error(s"Invalid Scala version: $scalaVersion"))

    sbt.IO
      .listFiles(sourceDirectory)
      .filter(_.isDirectory)
      .filter { dir =>
        parseVersionRange(dir.name)
          .exists(_.contains(currentVersion))
      }
      .toList
      .match {
        case List(dir) => List(dir)
        case Nil       => Nil
        case dirs      =>
          log.error:
            s"Multiple Scala version ranges found for $scalaVersion: ${dirs.map(_.name).mkString(", ")}"
          Nil
      }
  }

  lazy val compilerPluginSettings = Def.settings(
    crossVersion := CrossVersion.full,
    libraryDependencies ++= Deps.compilerPluginDependencies(scalaVersion.value),
    publishSettings(None),
    mavenPublishSettings,
    exportJars := true,
    scalacOptions ++= ignoredScalaDeprecations(scalaVersion.value),
    disableMimaSettings,
    Compile / unmanagedSourceDirectories ++=
      compilerVersionSpecificSourceDirs(
        (Compile / sourceDirectory).value,
        scalaVersion.value,
        sLog.value
      )
  )

  lazy val sbtPluginSettings = Def.settings(
    toolSettings,
    publishSettings(None),
    sbtPlugin := true,
    (pluginCrossBuild / sbtVersion) := {
      scalaBinaryVersion.value match {
        case "2.12" => ScalaVersions.sbt10Version
        case "3"    => ScalaVersions.sbt2Version
      }
    },
    sbtVersion := (pluginCrossBuild / sbtVersion).value,
    sbtBinaryVersion := CrossVersion.binarySbtVersion(sbtVersion.value),
    mimaPreviousArtifacts := {
      val sbtV = (pluginCrossBuild / sbtBinaryVersion).value
      val scalaV = (update / scalaBinaryVersion).value
      mimaPreviousArtifacts.value.map { dependency =>
        sbt.Defaults.sbtPluginExtra(dependency, sbtV, scalaV)
      }
    },
    scriptedBatchExecution := {
      // Windows: one sbt process per scripted test (batch reuses one and races on named pipes).
      if (isWindows) false
      else scriptedBatchExecution.value
    },
    scriptedLaunchOpts := {
      // Nested scripted does not load this Settings; inject CI mitigations via global.sbt.
      val nestedCiMitigations = Option.when(isCI) {
        val globalBase = baseDirectory.value / "target" / "scripted-ci-global"
        val versioned = globalBase / "1.0"
        val lines =
          if (isWindows)
            """|Global / cacheStores := Seq(new sbt.util.InMemoryActionCacheStore)
               |Global / concurrentRestrictions += sbt.Tags.limit(sbt.Tags.Publish, 1)
               |Global / concurrentRestrictions += sbt.Tags.limitAll(1)
               |""".stripMargin
          else
            """|Global / cacheStores := Seq(new sbt.util.InMemoryActionCacheStore)
               |Global / concurrentRestrictions += sbt.Tags.limit(sbt.Tags.Publish, 1)
               |Global / concurrentRestrictions += sbt.Tags.limit(sbt.Tags.Compile, 1)
               |""".stripMargin
        IO.createDirectory(versioned)
        IO.write(
          versioned / "global.sbt",
          s"""|// Generated by scala-native Settings.sbtPluginSettings for CI scripted.
              |$lines""".stripMargin
        )
        s"-Dsbt.global.base=${globalBase.getAbsolutePath}"
      }
      scriptedLaunchOpts.value ++
        Seq(
          "-Xmx1024M",
          "-Dplugin.version=" + version.value,
          "-Dscala.version=" + scalaVersion.value,
          "-Dscala213.version=" + ScalaVersions.scala213,
          "-Dscala3.version=" + ScalaVersions.scriptedTestsScala3Version,
          "-Dfile.encoding=UTF-8", // Windows uses Cp1250 as default
          // Nested scripted (esp. Windows): BootServerSocket named-pipe races.
          "-Dsbt.server.autostart=false",
          "-Dsbt.server.forcestart=true"
        ) ++
        nestedCiMitigations ++
        nestedLauncherMirror(target.value) ++
        CoursierUserAgent.javaOptions ++
        ivyPaths.value.ivyHome.map(home => s"-Dsbt.ivy.home=$home").toSeq
    }
  )

  /** Nested sbt downloads itself and the test builds' dependencies from Maven
   *  Central, which rate limits CI, see project/MavenMirror.scala. `local` is
   *  the Ivy repository the plugin and runtime are published to, Maven Central
   *  is the fallback for releases the mirror has not synced yet.
   */
  private def nestedLauncherMirror(target: File): Seq[String] =
    sys.env.get("MAVEN_CENTRAL_MIRROR").filter(_.nonEmpty).toSeq.flatMap {
      url =>
        val config = target / "scripted-launcher-repositories"
        IO.write(
          config,
          s"""|[repositories]
              |  local
              |  maven-central-mirror: $url
              |  maven-central
              |""".stripMargin
        )
        Seq(
          s"-Dsbt.repository.config=${config.getAbsolutePath}",
          "-Dsbt.override.build.repos=true"
        )
    }

  lazy val toolSettings: Seq[Setting[_]] =
    Def.settings(
      publishSettings(None),
      javacOptions ++= Seq("-encoding", "utf8")
    )

  def ignoredScalaDeprecations(scalaVersion: String): Seq[String] = {
    def scala213StdLibDeprecations = Seq(
      // In 2.13 lineStream_! was replaced with lazyList_!.
      "method lineStream_!",
      // OpenHashMap is used with value class parameter type, we cannot replace it with AnyRefMap or LongMap
      // Should not be replaced with HashMap due to performance reasons.
      "class|object OpenHashMap",
      "class Stream",
      "method retain in trait SetOps",
      "object AnyRefMap.*Use `scala.collection.mutable.HashMap` "
    ).map(msg => s"-Wconf:cat=deprecation&msg=$msg:s")

    def scala3Deprecations = Seq(
      "`= _` has been deprecated",
      "`_` is deprecated for wildcard arguments of types",
      // -Wconf msg string cannot contain ':' character, it cannot be escaped
      /*The syntax `x: _* is */ "no longer supported for vararg splice",
      "The syntax `<function> _` is no longer supported",
      "with as a type operator has been deprecated",
      "Implicit parameters should be provided with a `using` clause",
      // Cross-compiled with Scala 2, which requires .asInstanceOf[...] on VarHandle calls
      "signature polymorphic method"
    ).map(msg => s"-Wconf:msg=$msg:s")

    CrossVersion
      .partialVersion(scalaVersion)
      .fold(Seq.empty[String]) {
        case (2, 13) => scala213StdLibDeprecations
        case (3, _)  => scala213StdLibDeprecations ++ scala3Deprecations
        case _       => Nil
      }
  }

  lazy val recompileAllOrNothingSettings = Def.settings(
    /* Recompile all sources when at least 1/10,000 of the source files have
     * changed, i.e., as soon as at least one source file changed.
     */
    incOptions ~= { _.withRecompileAllFraction(0.0001) }
  )

  lazy val NIROnlySettings = Def.settings(
    // Don't include classfiles for javalib in the packaged jar.
    Compile / packageBin / mappings := {
      val previous = (Compile / packageBin / mappings).value
      val ignoredExtensions = Set(".class", ".tasty")
      previous.filter {
        case (_, path) => !ignoredExtensions.exists(path.endsWith(_))
      }
    },
    exportJars := true,
    mimaPreviousArtifacts := Set.empty // No bytecode, so no point to check MiMa
  )
  lazy val commonJavalibSettings = Def.settings(
    recompileAllOrNothingSettings,
    noJavaReleaseSettings(Compile), // we don't emit classfiles
    Compile / scalacOptions ++= scalaNativeCompilerOptions(
      "genStaticForwardersForNonTopLevelObjects"
    ),
    NIROnlySettings
  )

  // Calculates all prefixes of the current Scala version
  // (including the empty prefix) to construct Scala version depenent
  // directories like the following:
  // - override-2.13.0-RC1
  // - override-2.13.0
  // - override-2.13
  // - override-2
  // - override
  def scalaVersionDirectories(
      base: File,
      name: String,
      scalaVersion: String
  ): Seq[File] = {
    val parts = scalaVersion.split(Array('.', '-'))
    val verList = parts.inits.map { ps =>
      val len = ps.mkString(".").length
      // re-read version, since we lost '.' and '-'
      scalaVersion.substring(0, len)
    }
    def dirStr(v: String) =
      if (v.isEmpty) name else s"$name-$v"
    val dirs = verList.map(base / dirStr(_)).filter(_.exists)
    dirs.toSeq // most specific shadow less specific
  }

  def usesSelfContainedStdlib(scalaVersion: String): Boolean =
    CrossVersion.partialVersion(scalaVersion) match {
      // Scala 3.8+ uses self-contained stdlib, previously it was using Scala 2.13 stdlib
      case Some((3, minor)) => minor >= 8
      case _                => true // all Scala 2 stdlibs are self-contained
    }

  /** Source with the entries of library.properties, used by the patched
   *  scala.util.Properties.
   */
  private def generateLibraryProperties(
      libraryJars: Seq[File],
      output: File
  ): File = {
    val libraryJar = libraryJars
      .find(_.getName.startsWith("scala-library"))
      .getOrElse(throw new Exception(s"No scala-library in $libraryJars"))
    val props = new java.util.Properties()
    val jar = new java.util.jar.JarFile(libraryJar)
    try props.load(jar.getInputStream(jar.getEntry("library.properties")))
    finally jar.close()

    def literal(value: String): String = value
      .flatMap {
        case '\n'             => "\\n"
        case '\r'             => "\\r"
        case c @ ('"' | '\\') => s"\\$c"
        case c                => c.toString
      }
      .mkString("\"", "", "\"")
    val setProperties =
      props.stringPropertyNames().toArray(Array.empty[String]).sorted.map {
        key =>
          s"    props.setProperty(${literal(key)}, ${literal(props.getProperty(key))})"
      }
    IO.write(
      output,
      s"""package scala.util
         |
         |private[util] object LibraryProperties {
         |  def load(): java.util.Properties = {
         |    val props = new java.util.Properties()
         |${setProperties.mkString("\n")}
         |    props
         |  }
         |}
         |""".stripMargin
    )
    output
  }

  def commonScalalibSettings(
      scalaStdLibraryName: String,
      shouldAddDependencyForVersion: String => Boolean = { _ => true }
  ): Seq[Setting[_]] = {
    Def.settings(
      version := scalalibVersion(scalaVersion.value, version.value),
      mavenPublishSettings,
      disabledDocsSettings,
      recompileAllOrNothingSettings,
      // Code to fetch scala sources adapted, with gratitude, from
      // Scala.js Build.scala at the suggestion of @sjrd.
      // https://github.com/scala-js/scala-js/blob/\
      //    1761f94ee31902b61c579d5cb121117c9dc08295/\
      //    project/Build.scala#L1125-L1233
      //
      // By intent, the Scala Native code below is as identical as feasible.
      // Scala Native build.sbt uses a slightly different baseDirectory
      // than Scala.js. See commented starting with "SN Port:" below.
      libraryDependencies ++= {
        Option.when(shouldAddDependencyForVersion(scalaVersion.value)) {
          ("org.scala-lang" % scalaStdLibraryName % scalaVersion.value classifier "sources")
        }
      },
      fetchScalaSource / artifactPath := fileConverter.value.toVirtualFile(
        baseDirectory.value.getParentFile
          .toPath() / "target" / "scalaSources" / scalaVersion.value
      ),
      // Create nir.SourceFile relative to Scala sources dir instead of root dir
      // It should use -sourcepath for both, but it fails to compile under Scala 2
      // Placeholder paths keep the options, and so compilation outputs, machine independent
      scalacOptions ++= Def.uncached {
        val patched =
          fileConverter.value.toVirtualFile(
            (crossTarget.value / "patched").toPath
          )
        Seq(patched.id, (fetchScalaSource / artifactPath).value.id)
          .flatMap(path =>
            scalaNativeCompilerOptions(s"positionRelativizationPaths:$path")
          )
      },
      // Foreign sources, ignore all warnings and don't try to use custom -source version
      scalacOptions --= Seq(
        "-deprecation",
        "-Werror",
        "-Xsource:3"
      ),
      // Scala.js original comment modified to clarify issue is Scala.js.
      /* Work around for https://github.com/scala-js/scala-js/issues/2649
       * We would like to always use `update`, but
       * that fails if the scalaVersion we're looking for happens to be the
       * version of Scala used by sbt itself. This is clearly a bug in sbt,
       * which we work around here by using `updateClassifiers` instead in
       * that case.
       */
      fetchScalaSource / update := Def.uncached {
        Def.taskDyn {
          val version = scalaVersion.value
          val usedScalaVersion = scala.util.Properties.versionNumberString
          if (version == usedScalaVersion) updateClassifiers
          else update
        }.value
      },
      // Scala.js always uses the same version of sources as used in the runtime
      // In Scala Native to 0.4.x we don't make a full cross version of Scala standard library
      // This means we need to have only 1 version of scalalib to not break current build tools
      // We cannot publish artifacts with 3.4.x or newer, because it would not be usable from 3.3.x projects
      // Because of that we compile Scala 3.4.x or newer sources with the 3.3.x compiler
      // In theory we can enforce usage of latest version of Scala for compiling only scalalib module,
      // as we don't store .tasty or .class files. This solution however might be more complicated and usnafe
      fetchScalaSource := Def.uncached {
        val version = scalaVersion.value
        val trgDir = fileConverter.value
          .toPath((fetchScalaSource / artifactPath).value)
          .toFile()
        val s = streams.value
        val cacheDir = s.cacheDirectory
        val report = (fetchScalaSource / update).value
        val scalaLibSourcesJar = report
          .select(
            configuration = configurationFilter(Compile.name),
            module = moduleFilter(
              organization = "org.scala-lang",
              name = scalaStdLibraryName,
              revision = version
            ),
            artifact = artifactFilter(classifier = "sources")
          )
          .headOption
          .getOrElse {
            throw new Exception(
              s"Could not fetch ${scalaStdLibraryName} sources for version $version"
            )
          }

        FileFunction.cached(
          cacheDir / s"fetchScalaSource-$version",
          FilesInfo.lastModified,
          FilesInfo.exists
        ) { _ =>
          s.log.info(s"Unpacking Scala library sources to $trgDir...")

          if (trgDir.exists())
            IO.delete(trgDir)
          IO.createDirectory(trgDir)
          IO.unzip(scalaLibSourcesJar, trgDir)
        }(Set(scalaLibSourcesJar))

        trgDir
      },
      Compile / unmanagedSourceDirectories := scalaVersionDirectories(
        (ThisBuild / baseDirectory).value / "scalalib",
        "overrides",
        scalaVersion.value
      ),
      // Compute sources
      // Files in earlier src dirs shadow files in later dirs
      Compile / sources := {
        // Sources coming from the sources of Scala
        val scalaSrcDir = fetchScalaSource.value

        // All source directories (overrides shadow scalaSrcDir)
        val sourceDirectories =
          (Compile / unmanagedSourceDirectories).value :+ scalaSrcDir

        // Filter sources with overrides
        def normPath(f: File): String =
          f.getPath.replace(java.io.File.separator, "/")

        val s = streams.value
        val cacheDir =
          s.cacheDirectory / s"scalalib-sources-${scalaVersion.value}"
        val manifestFile = crossTarget.value / "sources-manifest"
        val patchedRoot = crossTarget.value / "patched"
        val skippedRoot = crossTarget.value / "patched-skipped"

        def listScalaAndPatches(srcDir: File): Seq[java.nio.file.Path] = {
          if (!srcDir.isDirectory) Nil
          else {
            import scala.jdk.CollectionConverters.*
            val root = srcDir.toPath
            val all = java.nio.file.Files
              .walk(root)
              .iterator()
              .asScala
              .filter(java.nio.file.Files.isRegularFile(_))
              .toSeq
              .sortBy(_.toString)
            val scalaFiles = all.filter { p =>
              val path = normPath(p.toFile)
              path.endsWith(".scala") && !path.endsWith(".scala.patch")
            }
            val patchFiles =
              all.filter(p => normPath(p.toFile).endsWith(".scala.patch"))
            scalaFiles ++ patchFiles
          }
        }

        def allFilesUnder(dir: File): Set[File] =
          if (dir.isDirectory) dir.allPaths.get().filter(_.isFile).toSet
          else Set.empty

        val inputFiles =
          sourceDirectories.flatMap(listScalaAndPatches).map(_.toFile).toSet ++
            allFilesUnder(scalaSrcDir)

        FileFunction.cached(
          cacheDir,
          FilesInfo.lastModified,
          FilesInfo.exists
        ) { _ =>
          val sources = mutable.ListBuffer.empty[File]
          val paths = mutable.Set.empty[String]

          /* Exclude files coming from Scala's `library-aux` directory, as they are not
           * meant to be compiled. They are part of the source jar since Scala 2.13.14.
           */
          val ignoredSourceFiles = Set(
            "Any.scala",
            "AnyRef.scala",
            "Singleton.scala",
            "Nothing.scala",
            "Null.scala",
            // Since 3.5.1
            "AnyKind.scala",
            "Matchable.scala"
          ).map(java.nio.file.Paths.get("scala", _))
          var failedToApplyPatches = false
          val claimedPatchSources = mutable.Set.empty[String]
          val stalePatchWork = crossTarget.value / "patch-work"
          if (stalePatchWork.exists()) {
            IO.delete(stalePatchWork)
          }
          for {
            srcDir <- sourceDirectories
            normSrcDir = normPath(srcDir)
            sourcePath <- listScalaAndPatches(srcDir)
            if !ignoredSourceFiles.exists(sourcePath.endsWith(_))
            path = normPath(sourcePath.toFile).substring(normSrcDir.length)
          } {
            def addSource(path: String)(optSource: => Option[File]): Unit = {
              if (paths.contains(path)) s.log.debug(s"not including $path")
              else {
                optSource.foreach { source =>
                  paths += path
                  sources += source
                }
              }
            }

            def copy(source: File, destination: File) = {
              import java.nio.file.Files
              import java.nio.file.StandardCopyOption.*
              Files.copy(
                source.toPath(),
                destination.toPath(),
                COPY_ATTRIBUTES,
                REPLACE_EXISTING
              )
            }

            def tryApplyPatch(sourceName: String): Option[File] = {
              val scalaSourcePath = scalaSrcDir / sourceName
              val patchFile = sourcePath.toFile
              val patchLabel = patchFile.relativeTo(srcDir.getParentFile)
              if (!scalaSourcePath.exists()) {
                val skipStamp = skippedRoot / sourceName
                if (!skipStamp.exists() ||
                    skipStamp.lastModified() < patchFile.lastModified()) {
                  s.log.warn(
                    s"Not found matching source file $sourceName for patch in Scala ${scalaVersion.value} sources, skipped"
                  )
                  IO.createDirectory(skipStamp.getParentFile)
                  IO.touch(skipStamp)
                }
                return None
              }
              val outputFile = patchedRoot / sourceName
              val outputDir = outputFile.getParentFile
              if (!outputDir.exists()) {
                IO.createDirectory(outputDir)
              }
              if (outputFile.exists() &&
                  outputFile.lastModified() >= patchFile.lastModified() &&
                  outputFile.lastModified() >= scalaSourcePath.lastModified()) {
                s.log.debug(
                  s"Reusing cached patched source for $sourceName from $patchLabel"
                )
                return Some(outputFile)
              }
              // There is not a single JVM library for diff that can apply
              // patches in a fuzzy way (using context lines). We also
              // canot use jgit to apply patches - it fails due to "invalid hunk headers".
              // Becouse of that we use git apply instead.
              // Each patch uses its own temp tree so fetched Scala sources are never
              // mutated and concurrent or sequential patches cannot interfere.
              import java.nio.file.{Files => JFiles}
              val patchWorkRoot =
                JFiles
                  .createTempDirectory(crossTarget.value.toPath, "patch-work-")
                  .toFile()
              try {
                import scala.sys.process.*
                def gitApply(args: String*)(cwd: File): Int =
                  Process(
                    Seq("git", "apply") ++ args ++ Seq(
                      patchFile.getAbsolutePath()
                    ),
                    cwd = cwd
                  ).!(ProcessLogger(s.log.debug(_), s.log.debug(_)))

                val workSourcePath = patchWorkRoot / sourceName
                val workSourceParent = workSourcePath.getParentFile
                if (!workSourceParent.exists()) {
                  IO.createDirectory(workSourceParent)
                }
                if (workSourcePath.exists()) {
                  IO.delete(workSourcePath)
                }
                copy(scalaSourcePath, workSourcePath)
                val canApplyForward =
                  0 == gitApply("--check", "--whitespace=fix", "--recount")(
                    patchWorkRoot
                  )
                val alreadyPatched =
                  !canApplyForward &&
                    gitApply(
                      "--reverse",
                      "--check",
                      "--whitespace=fix",
                      "--recount"
                    )(patchWorkRoot) == 0
                if (canApplyForward) {
                  val exitCode =
                    gitApply("--whitespace=fix", "--recount")(patchWorkRoot)
                  if (exitCode != 0) {
                    failedToApplyPatches = true
                    s.log.error(
                      s"Cannot apply patch for $patchLabel (git apply exit $exitCode)"
                    )
                    return None
                  }
                } else if (!alreadyPatched) {
                  failedToApplyPatches = true
                  s.log.error(
                    s"Cannot apply patch for $patchLabel - source is neither pristine nor already patched"
                  )
                  return None
                } else {
                  s.log.debug(
                    s"Patch for $sourceName already applied, reusing patched source"
                  )
                }
                copy(workSourcePath, outputFile)
                Some(outputFile)
              } catch {
                case ex: Exception =>
                  // Postpone failing to check which other patches do not apply
                  failedToApplyPatches = true
                  s.log.error(s"Cannot apply patch for $patchLabel - $ex")
                  None
              } finally {
                IO.delete(patchWorkRoot)
              }
            }

            if (!normPath(sourcePath.toFile).endsWith(".scala.patch"))
              addSource(path)(Some(sourcePath.toFile))
            else {
              val sourceName = path.stripSuffix(".patch")
              if (!claimedPatchSources.contains(sourceName)) {
                claimedPatchSources += sourceName
                addSource(sourceName)(
                  tryApplyPatch(sourceName)
                )
              }
            }
          }

          if (failedToApplyPatches) {
            throw new Exception(
              "Failed to apply some of scalalib patches, check logs for more information"
            )
          }

          val resolved = sources.result()
          IO.writeLines(manifestFile, resolved.map(_.getAbsolutePath))
          resolved.filter { file =>
            val path = file.getAbsolutePath
            path.startsWith(patchedRoot.getAbsolutePath) ||
              path.startsWith(skippedRoot.getAbsolutePath)
          }.toSet + manifestFile
        }(inputFiles)

        val sources = IO.readLines(manifestFile).map(file => new File(file))
        // Otherwise scala.util.Properties comes from the Scala 2.13 library
        if (!usesSelfContainedStdlib(scalaVersion.value)) sources
        else
          sources :+ generateLibraryProperties(
            scalaInstance.value.libraryJars.toSeq,
            patchedRoot / "scala" / "util" / "LibraryProperties.scala"
          )
      },
      // Don't include classfiles/tasty for scalalib in the packaged jar.
      Compile / packageBin / mappings := {
        val previous = (Compile / packageBin / mappings).value
        val ignoredExtensions = Set(".class", ".tasty")
        previous.filter {
          case (file, path) => !ignoredExtensions.exists(path.endsWith)
        }
      },
      // Sources in scalalib are only internal overrides, we don't include them in the resulting sources jar
      Compile / packageSrc / mappings := Seq.empty,
      exportJars := true
    )
  }

  lazy val commonJUnitTestOutputsSettings = Def.settings(
    noPublishSettings,
    Compile / publishArtifact := false,
    Test / parallelExecution := false,
    Test / unmanagedSourceDirectories +=
      baseDirectory.value
        .getParentFile()
        .getParentFile() / "shared/src/test/scala",
    Test / testOptions ++= Seq(
      Tests.Argument(TestFrameworks.JUnit, "-a", "-s"),
      Tests.Filter(_.endsWith("Assertions"))
    )
  )

// Partests
  def partestSettings: Seq[Def.Setting[_]] = Def.settings(
    shouldPartest := MultiScalaProject.scalaVersions
      .get(scalaBinaryVersion.value)
      .contains(scalaVersion.value)
  )

  /** Lists of disabled tests match a single version of Scala, recorded in the
   *  `scala-version.txt` file
   */
  def checkPartestScalaVersion(configDir: File, scalaVersion: String): Unit = {
    val versionFile = configDir / "scala-version.txt"
    val expected = IO.read(versionFile).trim
    if (expected != scalaVersion)
      throw new MessageOnlyException(
        s"""|Partests are configured for Scala $expected, but the build uses Scala $scalaVersion.
            |Set the version in $versionFile and review the disabled tests
            |and expected outputs of scalaPartestTests and scalaPartestJunitTests""".stripMargin
      )
  }

  def scalaNativeCompilerOptions(options: String*): Seq[String] = {
    if (isGeneratingForIDE) Nil
    else options.map(opt => s"-P:scalanative:$opt")
  }

  def scalaVersionsDependendent[T](scalaVersion: String)(default: T)(
      matching: PartialFunction[(Long, Long), T]
  ): T =
    CrossVersion
      .partialVersion(scalaVersion)
      .collect(matching)
      .getOrElse(default)
}

case class Version(major: Int, minor: Int, patch: Int)
object Version {
  val Min = Version(0, 0, 0)
  val Max = Version(Byte.MaxValue, Byte.MaxValue, Byte.MaxValue)
  given ordering: Ordering[Version] =
    Ordering.by(v => (v.major, v.minor, v.patch))
  def unapply(str: String): Option[Version] =
    str
      .split("[.\\-]")
      .take(3)
      .filter(_.forall(_.isDigit))
      .map(_.toInt) match {
      case Array(major, minor, patch) => Some(Version(major, minor, patch))
      case Array(major, minor)        => Some(Version(major, minor, 0))
      case Array(major)               => Some(Version(major, 0, 0))
      case _                          => None
    }
}
case class VersionsRange(start: Version, end: Version) {
  def contains(version: Version): Boolean =
    Version.ordering.compare(version, start) >= 0 &&
      Version.ordering.compare(version, end) <= 0
}
