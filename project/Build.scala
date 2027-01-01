// scalafmt: { maxColumn = 120}
package build

import sbt.util.Digest
import sbt.{given, *}

import java.io.File.pathSeparator

import scala.language.implicitConversions

import com.jsuereth.sbtpgp.PgpKeys.publishSigned

import scala.scalanative.ScalaNativeBuildInfo
import scala.scalanative.build._
import scala.scalanative.sbtplugin.ScalaNativePlugin.autoImport._

import pl.project13.scala.sbt.JmhPlugin
import sbtbuildinfo.BuildInfoKeys._
import sbtbuildinfo._

import Keys._

object Build {
  import Deps._
  import JmhPlugin.JmhKeys._
  import MyScalaNativePlugin.{ideScalaVersion, isGeneratingForIDE}
  import ScalaVersions._
  import ScriptedPlugin.autoImport._
  import Settings._

// format: off
  lazy val compilerPlugins: List[MultiScalaProject] =  List(nscPlugin, junitPlugin)
  lazy val sbtPlugins: List[MultiScalaProject] = List(sbtScalaNative)
  lazy val noCrossProjects: List[Project] = List(javalibintf)
  // Libraries used by Scala Native applications
  lazy val runtimeMultiScalaProjects = List(
    nativelib, clib, posixlib, windowslib,
    auxlib, javalib, scalalib, scala3lib,
    testInterface, testInterfaceSbtDefs,
    junitRuntime
  )
  lazy val publishedMultiScalaProjects =
    compilerPlugins ++ sbtPlugins ++ runtimeMultiScalaProjects ++ List(
      nir, util, tools,
      nirJVM, utilJVM, toolsJVM,
      cliJVM,
      testRunner
    )
  lazy val testMultiScalaProjects = List(
      javalibExtDummies,
      testingCompiler,
      junitAsyncNative, junitAsyncJVM,
      junitTestOutputsJVM, junitTestOutputsNative,
      tests, testsJVM, testsExt, testsExtJVM, sandbox, cli,
      scalaPartest, scalaPartestRuntime,
      scalaPartestTests, scalaPartestJunitTests,
      toolsBenchmarks
    )
  lazy val testNoCrossProject = List(testingCompilerInterface)
// format: on
  lazy val allMultiScalaProjects =
    publishedMultiScalaProjects ::: testMultiScalaProjects
  lazy val crossPublishedMultiScalaProjects =
    scalalib :: scala3lib :: compilerPlugins
  lazy val publishedProjects =
    noCrossProjects ::: publishedMultiScalaProjects.flatMap(_.componentProjects)
  lazy val testProjects =
    testMultiScalaProjects.flatMap(_.componentProjects) ::: testNoCrossProject
  lazy val allProjects = publishedProjects ::: testProjects

  /** Path of the scalalib jar that `publishLocal` writes for a scala3lib dependency.
   *
   *  Scala 3.8+ depends on a self-contained scalalib artifact; older Scala 3 versions depend on the Scala 2.13
   *  cross-built artifact instead.
   */
  private def expectedLocalScalalibJar(
      org: String,
      ivyHome: File,
      selfContained: Boolean,
      scalaVersion: String,
      scalaBinVersion: String,
      nativeVersion: String
  ): File =
    val (depScalaVersion, platformSuffix, artifactSuffix) =
      if selfContained then (scalaVersion, scalaBinVersion, s"_$scalaBinVersion")
      else (ScalaVersions.scala213, "2.13", "_2.13")
    val revision = scalalibVersion(depScalaVersion, nativeVersion)
    ivyHome / "local" / org / s"scalalib_native0.5_$platformSuffix" / revision / "jars" / s"scalalib$artifactSuffix.jar"

  private def checkoutScalaUpstreamSources(
      log: sbt.util.Logger,
      trgDir: File,
      repoURL: String,
      ref: String
  ): Unit =
    import org.eclipse.jgit.api._
    import org.eclipse.jgit.transport.TagOpt

    // Only the sources of a single tag are needed, the full history takes minutes to download
    val tagRef = s"refs/tags/$ref"

    def incompleteClone(dir: File): Boolean =
      val objectsDir = dir / ".git" / "objects"
      objectsDir.exists &&
        Option(objectsDir.listFiles()).exists(_.exists(_.getName.startsWith("incoming_")))

    if !trgDir.exists() || incompleteClone(trgDir) then
      if trgDir.exists() then
        log.warn(s"Removing incomplete Scala source checkout at $trgDir")
        IO.delete(trgDir)
      log.info(s"Cloning Scala sources from $repoURL, ref $ref")
      IO.createDirectory(trgDir)
      new CloneCommand()
        .setDirectory(trgDir)
        .setURI(repoURL)
        .setBranch(tagRef)
        .setBranchesToClone(java.util.List.of(tagRef))
        .setNoTags()
        .setDepth(1)
        .call()
        .close()

    val git = Git.open(trgDir)
    if git.getRepository.findRef(ref) == null then
      log.info(s"Fetching Scala source ref $ref from $repoURL")
      git
        .fetch()
        .setRemote("origin")
        .setRefSpecs(s"+$tagRef:$tagRef")
        .setTagOpt(TagOpt.NO_TAGS)
        .setDepth(1)
        .call()

    log.info(s"Checking out Scala source ref $ref")
    git.checkout().setName(ref).call()

  private def setDependency[T](key: TaskKey[T], projects: Seq[Project]) = {
    key := Def.uncached {
      key.dependsOn(projects.map(_ / key): _*).value
    }
  }

  private def setDependencyForCurrentBinVersion[T](
      key: TaskKey[T],
      projects: Seq[MultiScalaProject],
      includeNoCrossProjects: Boolean = true
  ) = {
    key := Def.uncached {
      Def.taskDyn {
        val binVersion = scalaBinaryVersion.value
        // There is only 1 not cross build project, it can be compiled with any version,
        // We choose 2.12 for historical reasons and to ensure during release only 1 package published these:
        // javalib-intf which contains only Java code and can be compiled with any version
        val optNoCrossProjects = noCrossProjects.filter(_ => includeNoCrossProjects && binVersion == "2.12")
        val dependencies =
          optNoCrossProjects ++ projects.flatMap(_.forBinaryVersionIfDefined(binVersion))
        val prev = key.value
        Def
          .task { prev }
          .dependsOn(dependencies.map(_ / key): _*)
      }.value
    }
  }

  lazy val root: Project =
    Project(id = "scala-native", base = file("."))
      .settings(
        name := "Scala Native",
        scalaVersion := ScalaVersions.scala212,
        crossScalaVersions := ScalaVersions.libCrossScalaVersions,
        commonSettings,
        noPublishSettings,
        disabledTestsSettings,
        setDependency(clean, allProjects),
        mavenPublishSettings,
        Seq(Compile / compile, Test / compile).map(
          setDependencyForCurrentBinVersion(_, allMultiScalaProjects)
        ),
        Seq(publish, publishSigned, publishLocal, Compile / doc).map(
          setDependencyForCurrentBinVersion(_, publishedMultiScalaProjects)
        )
      )

  // Compiler plugins
  lazy val nscPlugin: MultiScalaProject = MultiScalaProject(
    "nscplugin",
    additionalIDEScalaVersions = List("2.13")
  ).withBuildInfo(Test)
    .settings(
      compilerPluginSettings,
      scalacOptions ++= scalaVersionsDependendent(scalaVersion.value)(
        Seq.empty[String]
      ) {
        case (2, _) => Seq("-Xno-patmat-analysis")
      },
      scalacOptions --= ignoredScalaDeprecations(scalaVersion.value),
      libraryDependencies ++= Deps.JUnitJvm,
      forkedJUnitSettings
    )
    .mapBinaryVersions {
      // Scaladoc for Scala 2.12 does not handle literal constants correctly
      // It does not allow integer constant < 255 to be passed as arugment of function taking byte
      case "2.12" => _.settings(disabledDocsSettings)
      case _      => identity
    }
    .settings(
      Test / unmanagedSourceDirectories ++= (testingCompilerInterface / Compile / unmanagedSourceDirectories).value
    )
    .dependsOnSource(nirJVM)
    .dependsOnSource(utilJVM)
    .settings(targetFeatureNames)
    .zippedSettings(Seq("testingCompiler", "nativelib")) {
      case Seq(testingCompiler, nativelib) =>
        Test / javaOptions ++= Def.uncached {
          val nscCompilerJar =
            fileConverter.value.toPath((Compile / Keys.`package`).value).toAbsolutePath.toString
          val testingCompilerCp =
            (testingCompiler / Compile / fullClasspath).value
              .map(attr => fileConverter.value.toPath(attr.data).toAbsolutePath.toString)
              .mkString(pathSeparator)
          val nativelibCp =
            (nativelib / Compile / fullClasspath).value
              .map(attr => fileConverter.value.toPath(attr.data).toAbsolutePath.toString)
              .mkString(pathSeparator)
          Seq(
            "-Dscalanative.nscplugin.jar=" + nscCompilerJar,
            "-Dscalanative.testingcompiler.cp=" + testingCompilerCp,
            "-Dscalanative.nativeruntime.cp=" + nativelibCp,
            "-Dscalanative.scalaversion=" + scalaVersion.value
          )
        }
    }

  lazy val junitPlugin = MultiScalaProject("junitPlugin", base = "junit-plugin")
    .settings(
      compilerPluginSettings,
      scalacOptions --= ignoredScalaDeprecations(scalaVersion.value),
      libraryDependencies ++= Deps.JUnitJvm,
      Test / unmanagedSourceDirectories ++=
        compilerVersionSpecificSourceDirs((Test / sourceDirectory).value, scalaVersion.value, sLog.value),
      forkedJUnitSettings,
      Test / javaOptions += Def.uncached {
        "-Dscalanative.scalalibrary.cp=" + scalaInstance.value.libraryJars.mkString(pathSeparator)
      }
    )

  // NIR compiler
  lazy val util = MultiScalaProject("util", platform = MultiScalaProject.Native, idNoSuffix = true)
    .settings(
      toolSettings
    )
    .withNativeCompilerPlugin
    .withScalaStandardLibrary

  lazy val utilJVM =
    MultiScalaProject("util", platform = MultiScalaProject.JVM)
      .settings(
        toolSettings
      )

  lazy val nir = MultiScalaProject("nir", platform = MultiScalaProject.Native, idNoSuffix = true)
    .mapBinaryVersions {
      // Scaladoc for Scala 2.12 is not compliant with normal compiler (see nscPlugin)
      case "2.12" => _.settings(disabledDocsSettings)
      case _      => identity
    }
    .withNativeCompilerPlugin
    .withCommonTools
    .withBuildInfo(Compile, Some("scala.scalanative.nir"))
    .withJUnitPlugin
    .dependsOn(util)
    .dependsOn(testInterface % "test", junitRuntime % "test")

  /** nir uses the names of CPU features from nativelib. On the JVM it can't depend on nativelib and compiles their
   *  source.
   */
  private lazy val targetFeatureNames =
    Compile / unmanagedSources += (LocalRootProject / baseDirectory).value /
      "nativelib/src/main/scala/scala/scalanative/annotation/TargetFeature.scala"

  lazy val nirJVM = MultiScalaProject("nir", platform = MultiScalaProject.JVM)
    .settings(
      libraryDependencies ++= Deps.JUnitJvm,
      targetFeatureNames
    )
    .withCommonTools
    .withBuildInfo(Compile, Some("scala.scalanative.nir"))
    .mapBinaryVersions {
      // Scaladoc for Scala 2.12 is not compliant with normal compiler (see nscPlugin)
      case "2.12" => _.settings(disabledDocsSettings)
      case _      => identity
    }
    .dependsOn(utilJVM)

  private val scalalibProjectSelect: Map[String, Map[String, String]] = Map(
    "3" -> Map("scalalib" -> "scala3lib")
  )

  /** Settings of programs that run the tools on Native. */
  private lazy val nativeToolsConfig = Def.settings(
    nativeConfig ~= {
      // LLDB formatter script, see `build.LLVM.embedLLDBScript`
      _.withEmbedResources(true)
        // Jars on the classpath are read through the zip file system
        .withServiceProviders(
          Map(
            "java.nio.file.spi.FileSystemProvider" -> Seq(
              "scala.scalanative.nio.fs.zip.ZipFileSystemProvider"
            )
          )
        )
    },
    // The heap grows up to the limit, by default the memory of the machine, which the tests share with sbt
    Test / envVars += Def.uncached {
      "GC_MAXIMUM_HEAP_SIZE" -> sys.env.getOrElse("GC_MAXIMUM_HEAP_SIZE", "4G")
    }
  )

  lazy val tools = MultiScalaProject("tools", platform = MultiScalaProject.Native, idNoSuffix = true)
    .settings(
      nativeToolsConfig
    )
    .withJUnitPlugin
    .withNativeCompilerPlugin
    .withCommonTools
    .withBuildInfo(Test)
    .dependsOn(nir, util)
    .dependsOn(testInterface % "test", junitRuntime % "test")
    .zippedSettings(
      Seq("nscplugin", "javalib", "scalalib"),
      versionsProjectReplacement = scalalibProjectSelect
    ) {
      case Seq(nscPlugin, javalib, scalalib) =>
        toolsBuildInfoSettings(nscPlugin, javalib, scalalib)
    }

  lazy val toolsJVM =
    MultiScalaProject("tools", platform = MultiScalaProject.JVM)
      .settings(
        libraryDependencies ++= Deps.JUnitJvm,
        forkedJUnitSettings
      )
      .withCommonTools
      .withBuildInfo(Test)
      .zippedSettings(Seq("nscplugin", "javalib", "scalalib"), versionsProjectReplacement = scalalibProjectSelect) {
        case Seq(nscPlugin, javalib, scalalib) =>
          toolsBuildInfoSettings(nscPlugin, javalib, scalalib)
      }
      .settings(
        scalacOptions ++= {
          // Don’t enable the optimizer during development: it breaks incremental compilation
          val enableOptimizer = sys.env.get("CI").isDefined ||
            sys.env.get("ENABLE_JVM_OPTIMIZER").contains("1")

          val inlineFrom = Seq(
            "scala.scalanative.**"
          ).mkString(",")

          CrossVersion
            .partialVersion(scalaVersion.value)
            .collect {
              case (2, 12)                  => Seq("-opt:inline", s"-opt-inline-from:${inlineFrom}")
              case (2, 13)                  => Seq(s"-opt:inline:${inlineFrom}")
              case (3, minor) if minor >= 9 => Seq("-opt", s"-opt-inline:${inlineFrom}")
            }
            .filter(_ => enableOptimizer)
            .getOrElse(Nil)
        }
      )
      .dependsOn(nirJVM, utilJVM)

  // Command line interface of the linker running on Native
  lazy val cli = MultiScalaProject("cli", platform = MultiScalaProject.Native, idNoSuffix = true)
    .settings(
      toolSettings,
      noPublishSettings,
      Compile / mainClass := Some("scala.scalanative.cli.ScalaNativeLd"),
      nativeToolsConfig,
      Test / parallelExecution := false,
      Test / unmanagedResourceDirectories += (ThisBuild / baseDirectory).value / "cli" / "interface",
      // Used to run the linked program in a separate process
      Test / envVars += Def.uncached {
        val program = fileConverter.value.toPath((Compile / nativeLink).value)
        "SCALANATIVE_LD" -> program.toAbsolutePath.toString
      }
    )
    .withJUnitPlugin
    .withNativeCompilerPlugin
    .withBuildInfo(Compile, Some("scala.scalanative.cli"))
    .dependsOn(tools % "compile->compile;test->test", javalib)
    .dependsOn(testInterface % "test", junitRuntime % "test")

  // Command line interface of the linker, used by scala-cli
  lazy val cliJVM =
    MultiScalaProject("cli", platform = MultiScalaProject.JVM)
      .settings(
        toolSettings,
        disableMimaSettings,
        name := "scala-native-cli",
        Compile / run / mainClass := Some("scala.scalanative.cli.ScalaNativeLd"),
        libraryDependencies ++= Deps.JUnitJvm,
        forkedJUnitSettings,
        Test / parallelExecution := false,
        // Released command line interface, see InterfaceCompatibilityTest
        Test / unmanagedResourceDirectories += (ThisBuild / baseDirectory).value / "cli" / "interface",
        // Used to run the entry points in a separate process
        Test / javaOptions += Def.uncached {
          val classpath = (Runtime / fullClasspath).value
            .map(attr => fileConverter.value.toPath(attr.data).toAbsolutePath.toString)
            .mkString(pathSeparator)
          s"-Dscalanative.cli.classpath=$classpath"
        }
      )
      .withBuildInfo(Compile, Some("scala.scalanative.cli"))
      .dependsOn(toolsJVM % "compile->compile;test->test")

  private def toolsBuildInfoSettings(
      nscPlugin: LocalProject,
      javalib: LocalProject,
      scalalib: LocalProject
  ) = {
    buildInfoKeys ++= Seq(
      BuildInfoKey.map(BuildInfoKey(scalaInstance)) {
        case (_, instance) =>
          "scalacJars" -> instance.allJars
            .map(_.getAbsolutePath())
            .mkString(pathSeparator)
      },
      BuildInfoKey.map(BuildInfoKey(Compile / managedClasspath)) {
        case (_, classpath) =>
          "compileClasspath" ->
            classpath
              .map(_.data)
              .map(fileConverter.value.toPath(_).toAbsolutePath)
              .mkString(pathSeparator)
      },
      BuildInfoKey.map(BuildInfoKey(nscPlugin / Compile / Keys.`package`)) {
        case (_, jar) =>
          "pluginJar" -> fileConverter.value.toPath(jar).toAbsolutePath
      },
      BuildInfoKey.map(
        sbtbuildinfo.Entry.TaskValue(
          for {
            scalalibCp <- (scalalib / Compile / fullClasspath).taskValue
            javalibCp <- (javalib / Compile / fullClasspath).taskValue
          } yield scalalibCp ++ javalibCp
        )
      ) {
        case (_, classpath) =>
          "nativeRuntimeClasspath" ->
            classpath
              .map(_.data)
              .map(fileConverter.value.toPath(_).toAbsolutePath)
              .distinct
              .mkString(pathSeparator)
      }
    )
  }

  lazy val toolsBenchmarks =
    MultiScalaProject("toolsBenchmarks", base = "tools-benchmarks")
      .enablePlugins(JmhPlugin, BuildInfoPlugin)
      .dependsOn(toolsJVM % "compile->test")
      .settings(
        toolSettings,
        noPublishSettings,
        inConfig(Jmh)(
          Def.settings(
            sourceDirectory := (Compile / sourceDirectory).value,
            classDirectory := Def.uncached { (Compile / classDirectory).value },
            dependencyClasspath := Def.uncached { (Compile / dependencyClasspath).value },
            compile := Def.uncached { (Jmh / compile).dependsOn(Compile / compile).value },
            run := (Jmh / run).dependsOn(Jmh / compile).evaluated
          )
        )
      )
      .zippedSettings(Seq("testInterface")) {
        case Seq(testInterface) =>
          Def.settings(
            // Only generate build info for test configuration
            // Compile / buildInfoObject := "TestSuiteBuildInfo",
            Compile / buildInfoPackage := "scala.scalanative.benchmarks",
            Compile / buildInfoKeys := List(
              BuildInfoKey.map(BuildInfoKey(testInterface / Test / fullClasspath)) {
                case (_, classpath) =>
                  "fullTestSuiteClasspath" -> classpath
                    .map(_.data)
                    .map(fileConverter.value.toPath(_).toAbsolutePath)
                    .mkString(pathSeparator)
              }
            )
          )
      }

  lazy val sbtScalaNative = MultiScalaProject(
    "sbtScalaNative",
    base = Some(file("sbt-scala-native")),
    crossVersions = Some(
      ScalaVersions.sbtScalaVersions.map { case (k, v) => k -> Seq(v) }
    )
  )
    .enablePlugins(ScriptedPlugin)
    .settings(
      sbtPluginSettings,
      disabledDocsSettings
    )
    .mapBinaryVersions {
      case "2.12" =>
        _.settings(
          addSbtPlugin(Deps.SbtPlatformDeps)
        )
      case _ => identity
    }
    .settings(
      sbtTestDirectory := (ThisBuild / baseDirectory).value / "scripted-tests",
      scriptedLaunchOpts += "-Dexternal.threads.results.dir=" +
        ((ThisBuild / baseDirectory).value / "target" / "external-thread-results").getAbsolutePath,
      // Loaded into LLDB by platform-specific/lldb-formatter
      scriptedLaunchOpts += "-Dscalanative.lldb.formatter=" +
        ((ThisBuild / baseDirectory).value / "ScalaNativeLLDBFormatter.py").getAbsolutePath,
      // Refresh fixture sources even when sbt's task cache is warm.
      scriptedDependencies := Def.uncached {
        import sbt.io.{IO, CopyOptions}
        val replaceExisting = CopyOptions().withOverwrite(true)
        def copy(source: File, destination: File): Unit =
          IO.copyFile(source, destination, replaceExisting)

        val sourceTests = sbtTestDirectory.value
        // Scripted runs each fixture in isolation, so shared sources must be copied in.
        copy(
          (javalib.v2_12 / Compile / scalaSource).value / "java/net/SocketHelpers.scala",
          sourceTests / "platform-specific/java-net-socket/SocketHelpers.scala"
        )
        Seq("java-io-file-1", "java-io-file-2").foreach { fixture =>
          val name = "JavaIoFilePermissionCleanup.scala"
          val platformTests = sourceTests / "platform-specific"
          copy(platformTests / name, platformTests / fixture / "project" / name)
        }
        val externalThreads = sourceTests / "platform-specific"
        val runtimeSources = externalThreads / "external-threads-runtime/src"
        copy(
          (nativelib.v2_12 / Compile / resourceDirectory).value / "scala-native/externalThreads.h",
          runtimeSources / "main/resources/scala-native/externalThreads.h"
        )
        Seq("main/native", "main/resources/scala-native").foreach { directory =>
          copy(
            externalThreads / "external-thread-platform.h",
            runtimeSources / directory / "external-thread-platform.h"
          )
        }
        copy(externalThreads / "external-thread-host.h", runtimeSources / "main/native/external-thread-host.h")
        // Hosts include the public header as shipped
        copy(
          (nativelib.v2_12 / Compile / resourceDirectory).value / "scala-native/exceptions.h",
          runtimeSources / "main/native/exceptions.h"
        )

        Seq("runtime", "shared-library").foreach { name =>
          val fixture = externalThreads / s"external-threads-$name"
          (externalThreads * "ExternalThread*.scala").get().foreach { source =>
            copy(source, fixture / "project" / source.getName)
          }
          if (name != "runtime") {
            val sources = fixture / "src"
            IO.delete(sources)
            (runtimeSources ** "*").get().filter(_.isFile).foreach { source =>
              copy(source, sources / IO.relativize(runtimeSources, source).get)
            }
          }
        }
        locally {
          val crossVersionCompatDir = sourceTests / "build" / "scala3-cross-version-compat"
          val buildTemplate = crossVersionCompatDir / "build.sbt.template"
          val buildSbt = crossVersionCompatDir / "build.sbt"
          copy(buildTemplate, buildSbt)
          sbtBinaryVersion.value match {
            case "2" =>
              val patchedBuild = IO
                .read(buildSbt)
                .replace(" %%% ", " %% ")
                .replace("//:sbt2-only ", "")
              IO.write(buildSbt, patchedBuild)
            case _ => ()
          }
        }
        scriptedDependencies.value
      }
    )
    .dependsOn(toolsJVM, testRunner)

// Native modules ------------------------------------------------
  lazy val nativelib =
    MultiScalaProject("nativelib")
      .settings(
        publishSettings(Some(VersionScheme.BreakOnMajor)),
        docsSettings,
        libraryDependencies ++= Deps.NativeLib(scalaVersion.value)
      )
      .withNativeCompilerPlugin
      .mapBinaryVersions(_ => _.dependsOn(javalibintf % Provided))
      .mapBinaryVersions {
        // issue with Zinc does not detect changes
        case "2.13" => _.settings(recompileAllOrNothingSettings)
        case _      => identity
      }
      .mapBinaryVersions {
        // Cannot suppress package object inheritence warning
        case "2.12" | "2.13" =>
          _.settings(
            scalacOptions += "-Wconf:msg=package object inheritance is deprecated:silent"
          )
        case _ => identity
      }

  lazy val clib = MultiScalaProject("clib")
    .settings(publishSettings(Some(VersionScheme.BreakOnMajor)))
    .dependsOn(nativelib)
    .withNativeCompilerPlugin

  lazy val posixlib = MultiScalaProject("posixlib")
    .settings(publishSettings(Some(VersionScheme.BreakOnMajor)))
    .dependsOn(nativelib, clib)
    .withNativeCompilerPlugin

  lazy val windowslib =
    MultiScalaProject("windowslib")
      .settings(publishSettings(Some(VersionScheme.BreakOnMajor)))
      .dependsOn(nativelib, clib)
      .withNativeCompilerPlugin

// Language standard libraries ------------------------------------------------
  lazy val javalib = MultiScalaProject("javalib")
    .settings(
      publishSettings(Some(VersionScheme.BreakOnMajor)),
      commonJavalibSettings
    )
    .mapBinaryVersions {
      case "3" => _.settings(javalibScala3DocsSettings, javalibDocsSkipInternals)
      case _   => _.settings(docsSettings, javalibDocsSkipInternals)
    }
    .dependsOn(posixlib, windowslib, clib)
    .withNativeCompilerPlugin

  lazy val javalibintf: Project = Project(
    id = "javalibintf",
    base = file("javalib-intf")
  ).settings(
    commonSettings,
    publishSettings(Some(VersionScheme.BreakOnMajor)),
    name := "javalib-intf",
    crossPaths := false,
    autoScalaLibrary := false,
    scalaVersion := scala3,
    // Java only, used from every Scala version
    Compile / javacOptions := Seq("--release", "8")
  )

  lazy val javalibExtDummies =
    MultiScalaProject("javalibExtDummies", base = "javalib-ext-dummies")
      .settings(noPublishSettings, commonJavalibSettings, disabledDocsSettings)
      .dependsOn(nativelib)
      .withNativeCompilerPlugin

  lazy val auxlib = MultiScalaProject("auxlib")
    .settings(
      publishSettings(Some(VersionScheme.BreakOnMajor)),
      NIROnlySettings,
      recompileAllOrNothingSettings,
      disabledDocsSettings
    )
    .dependsOn(nativelib, clib)
    .withNativeCompilerPlugin

  lazy val scalalib: MultiScalaProject =
    MultiScalaProject("scalalib")
      .settings(
        publishSettings(Some(VersionScheme.BreakOnMajor)),
        disabledDocsSettings,
        scalacOptions --= ignoredScalaDeprecations(scalaVersion.value),
        NIROnlySettings,
        commonScalalibSettings(
          "scala-library",
          shouldAddDependencyForVersion = usesSelfContainedStdlib(_)
        )
      )
      .withNativeCompilerPlugin
      .withJUnitPlugin // no actual tests, used only in the CI
      .mapBinaryVersions {
        case "2.12" | "2.13" =>
          _.settings(
            scalacOptions ++= Seq(
              "-deprecation:false",
              "-language:postfixOps",
              "-language:implicitConversions",
              "-language:existentials",
              "-language:higherKinds"
            ),
            /* Used to disable fatal warnings due to problems with compilation of `@nowarn` annotation */
            scalacOptions --= {
              scalaVersionsDependendent(scalaVersion.value)(
                List.empty[String]
              ) {
                case (2, 12)
                    if scalaVersion.value
                      .stripPrefix("2.12.")
                      .takeWhile(_.isDigit)
                      .toInt >= 13 =>
                  List("-Werror")
              }
            }
          )
        case "3" =>
          _.settings(
            Compile / sources := {
              if (usesSelfContainedStdlib(scalaVersion.value)) (Compile / sources).value
              else Seq.empty[File]
            },
            scalacOptions ++= Seq(
              "-language:implicitConversions",
              "-Wconf:any:silent"
            ),
            scalacOptions ++= {
              if (!usesSelfContainedStdlib(scalaVersion.value)) Nil
              else Seq("-Yexplicit-nulls")
            },
            Compile / packageBin / mappings := Def.taskDyn {
              val currentMappings = (Compile / packageBin / mappings).value
              Def.task {
                if (!usesSelfContainedStdlib(scalaVersion.value)) currentMappings
                else {
                  // Scala 3 does not emit specialized classes, it's solved by copying them from Scala 2.13 jar
                  // We need to do the same to ensure binary compatibility of Scala Native scalalib
                  val newMappings = (scalalib.v2_13 / Compile / packageBin / mappings).value

                  // Keep in sync with Scala 3 compiler logic
                  // https://github.com/scala/scala3/blob/f3ee08dd6c4208bf424b2d81eb610e0d86c62742/project/ScalaLibraryPlugin.scala#L360-L410
                  val overridenFiles = Set(
                    "scala/Function0",
                    "scala/Function1",
                    "scala/Function2",
                    "scala/Product1",
                    "scala/Product2",
                    "scala/Tuple1",
                    "scala/Tuple2",
                    "scala/collection/ArrayOps",
                    "scala/collection/Stepper",
                    "scala/collection/DoubleStepper",
                    "scala/collection/IntStepper",
                    "scala/collection/LongStepper",
                    "scala/collection/immutable/DoubleVectorStepper",
                    "scala/collection/immutable/IntVectorStepper",
                    "scala/collection/immutable/LongVectorStepper",
                    "scala/collection/immutable/Range",
                    "scala/jdk/Accumulator",
                    "scala/jdk/DoubleAccumulator",
                    "scala/jdk/IntAccumulator",
                    "scala/jdk/LongAccumulator",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleBinaryOperator",
                    "scala/jdk/FunctionWrappers$FromJavaBooleanSupplier",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleConsumer",
                    "scala/jdk/FunctionWrappers$FromJavaDoublePredicate",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleSupplier",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleToIntFunction",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleToLongFunction",
                    "scala/jdk/FunctionWrappers$FromJavaIntBinaryOperator",
                    "scala/jdk/FunctionWrappers$FromJavaDoubleUnaryOperator",
                    "scala/jdk/FunctionWrappers$FromJavaIntPredicate",
                    "scala/jdk/FunctionWrappers$FromJavaIntConsumer",
                    "scala/jdk/FunctionWrappers$FromJavaIntSupplier",
                    "scala/jdk/FunctionWrappers$FromJavaIntToDoubleFunction",
                    "scala/jdk/FunctionWrappers$FromJavaIntToLongFunction",
                    "scala/jdk/FunctionWrappers$FromJavaIntUnaryOperator",
                    "scala/jdk/FunctionWrappers$FromJavaLongBinaryOperator",
                    "scala/jdk/FunctionWrappers$FromJavaLongConsumer",
                    "scala/jdk/FunctionWrappers$FromJavaLongPredicate",
                    "scala/jdk/FunctionWrappers$FromJavaLongSupplier",
                    "scala/jdk/FunctionWrappers$FromJavaLongToDoubleFunction",
                    "scala/jdk/FunctionWrappers$FromJavaLongToIntFunction",
                    "scala/jdk/FunctionWrappers$FromJavaLongUnaryOperator",
                    "scala/runtime/AbstractFunction0",
                    "scala/runtime/AbstractFunction1",
                    "scala/runtime/AbstractFunction2",
                    "scala/runtime/AbstractPartialFunction",
                    "scala/runtime/NonLocalReturnControl",
                    "scala/util/Sorting",
                    "scala/util/hashing/MurmurHash3"
                  )
                  def normalizedPath(path: String) =
                    path.toString().replace("\\", "/").stripSuffix(".class").stripSuffix(".nir")
                  val mappingOverrides = newMappings.collect {
                    // Only Override Some Very Specific Files
                    case mapping @ (_, file) if {
                          val path = normalizedPath(file)
                          overridenFiles.exists(s => path == s || path.startsWith(s + '$'))
                        } =>
                      file -> mapping
                  }.toMap
                  val unmappedPaths = overridenFiles -- mappingOverrides.keySet.map(normalizedPath)
                  assert(
                    unmappedPaths.isEmpty,
                    s"Some specialized files are missing: ${unmappedPaths.mkString(", ")}"
                  )
                  val currentPaths = currentMappings.map(_._2).toSet
                  val scala213ExtraFiles = newMappings.filter {
                    case (file, path) => !currentPaths.contains(path)
                  }
                  val maybeReplacedScala3Files = currentMappings.map {
                    case mapping @ (_, path) => mappingOverrides.getOrElse(path, mapping)
                  }
                  maybeReplacedScala3Files ++ scala213ExtraFiles
                }
              }
            }.value
          )
      }
      .dependsOn(auxlib)

  lazy val scala3lib: MultiScalaProject =
    MultiScalaProject("scala3lib").withNativeCompilerPlugin.withJUnitPlugin // no actual tests, used only in the CI
      .settings(
        publishSettings(Some(VersionScheme.BreakOnMajor)),
        disabledDocsSettings,
        scalacOptions --= ignoredScalaDeprecations(scalaVersion.value),
        NIROnlySettings
      )
      .mapBinaryVersions {
        case ("2.12" | "2.13") =>
          _.settings(
            noPublishSettings
          )

        case version @ "3" =>
          _.settings(
            commonScalalibSettings("scala3-library_3"),
            scalacOptions ++= Seq(
              "-language:implicitConversions"
            ),
            Compile / sources := {
              if (usesSelfContainedStdlib(scalaVersion.value)) Seq.empty[File]
              else (Compile / sources).value
            },
            libraryDependencies += {
              val nativeVersion = (ThisBuild / Keys.version).value
              if (usesSelfContainedStdlib(scalaVersion.value)) {
                organization.value %% "scalalib" % scalalibVersion(scalaVersion.value, nativeVersion)
              } else {
                (organization.value %% "scalalib" % scalalibVersion(ScalaVersions.scala213, nativeVersion))
                  .excludeAll(ExclusionRule(organization.value))
                  .cross(CrossVersion.for3Use2_13)
              }
            },
            // scala3lib resolves scalalib from the local Ivy cache, not from this build's
            // classpath. Ensure the artifact is published before `update`, but avoid
            // repeating `publishLocal` on every compile when nothing relevant changed.
            //
            // The stamp file stores two lines:
            //   1. a cache key derived from scalalib's scala version, compiler plugin,
            //      and native toolchain settings
            //   2. the absolute path of the published jar
            //
            // We republish when the cache key changes or when the stamped jar no longer
            // exists (for example after cleaning ~/.ivy2/local).
            publishScalalibLocal := Def.uncached {
              Def.taskDyn {
                val selfContained = usesSelfContainedStdlib(scalaVersion.value)
                val scalalibProject =
                  if selfContained then scalalib.forBinaryVersion(version)
                  else scalalib.v2_13
                val nscPluginProject =
                  if selfContained then nscPlugin.forBinaryVersion(version)
                  else nscPlugin.v2_13
                val stampFile = crossTarget.value / "publish-scalalib-local.stamp"
                val ivyHome = ivyPaths.value.ivyHome.map(file(_)).getOrElse(Path.userHome / ".ivy2")
                val nativeVersion = (ThisBuild / Keys.version).value

                val cacheCheck = Def.task {
                  val sv = (scalalibProject / scalaVersion).value
                  val pluginDigest = Digest.sha256Hash(
                    (nscPluginProject / Compile / packageBin).value
                      .contentHashStr()
                      .getBytes("UTF-8")
                  )
                  val toolchainDigest = Digest.sha256Hash(
                    (scalalibProject / nativeConfig).value.toString.getBytes("UTF-8")
                  )
                  val inputs = s"$sv:$pluginDigest:$toolchainDigest"
                  val jar = expectedLocalScalalibJar(
                    organization.value,
                    ivyHome,
                    selfContained,
                    scalaVersion.value,
                    scalaBinaryVersion.value,
                    nativeVersion
                  )
                  val upToDate = stampFile.exists && {
                    IO.read(stampFile).split("\n", 2) match
                      case Array(storedInputs, storedJar) =>
                        storedInputs == inputs && storedJar.nonEmpty && file(storedJar).exists()
                      case _ => false
                  }
                  (upToDate, inputs, jar)
                }

                // taskDyn ensures only the selected scalalib project's publishLocal runs.
                Def.taskDyn {
                  val (upToDate, inputs, jar) = cacheCheck.value
                  if upToDate then Def.task(())
                  else
                    (scalalibProject / Compile / publishLocal).map { _ =>
                      IO.write(stampFile, s"$inputs\n${jar.getAbsolutePath}")
                    }
                }
              }.value
            },
            update := Def.uncached {
              update.dependsOn(publishScalalibLocal).value
            }
          )
      }
      .dependsOn(auxlib)

  // Tests ------------------------------------------------
  lazy val tests = MultiScalaProject(
    "tests",
    base = "unit-tests",
    platform = MultiScalaProject.Native,
    idNoSuffix = true
  )
    .settings(
      noPublishSettings,
      testsCommonSettings,
      sharedTestSource(withDenylist = false),
      javaVersionSharedTestSources,
      VarHandleTestSources.settings,
      // Exported methods with vectors do not link for RISC-V
      Test / unmanagedSources := Def.uncached {
        val sources = (Test / unmanagedSources).value
        val config = nativeConfig.value
        // Options of clang can select the target too
        def detected = if (config.clang.toFile.isFile) Discover.targetTriple(config) else ""
        val triple = config.targetTriple.getOrElse(detected)
        sources.filterNot(triple.startsWith("riscv") && _.getName == "SimdExportedTest.scala")
      },
      nativeConfig ~= { c =>
        c.withLinkStubs(true)
          .withEmbedResources(true)
          // Tests using threads are ignored in runtime, skip checks and allow to link
          .withCheckFeatures(false)
          .withServiceProviders(
            Map(
              "org.scalanative.testsuite.javalib.util.MyService" -> Seq(
                "org.scalanative.testsuite.javalib.util.MyServiceImpl1",
                "org.scalanative.testsuite.javalib.util.MyServiceImpl2"
              ),
              // The zip file system of javalib, for the "jar" URI scheme
              "java.nio.file.spi.FileSystemProvider" -> Seq(
                "scala.scalanative.nio.fs.zip.ZipFileSystemProvider"
              ),
              "java.nio.file.spi.FileTypeDetector" -> Seq(
                "org.scalanative.testsuite.javalib.nio.file.TestFileTypeDetector"
              ),
              "java.security.Provider" -> Seq(
                "org.scalanative.testsuite.javalib.security.ThrowingProvider",
                "org.scalanative.testsuite.javalib.security.ServiceLoadedProvider"
              )
            )
          )
      }
    )
    .withBuildInfo(Test)
    .withNativeCompilerPlugin
    .withJUnitPlugin
    .dependsOn(
      testInterface,
      junitRuntime
    )
    .mapBinaryVersions(_ => _.dependsOn(javalibintf % Test))
    // javalib ships NIR only; let tests compile against its non-java.*
    // internals (classes and TASTy only, NIR still comes from javalib).
    // Unmanaged entries come last, so nativelib's stubs keep precedence.
    .zippedSettings("javalib") { javalib =>
      Test / unmanagedClasspath += Def.uncached {
        val _ = (javalib / Compile / compile).value
        val classes = (javalib / Compile / classDirectory).value
        val jar = (Test / target).value / "javalib-internals.jar"
        val files = (classes ** ("*.class" || "*.tasty"))
          .pair(Path.relativeTo(classes))
          .filterNot {
            case (_, path) =>
              path.replace('\\', '/').startsWith("java/")
          }
        IO.zip(files, jar, None)
        Attributed.blank[xsbti.HashedVirtualFileRef](
          fileConverter.value.toVirtualFile(jar.toPath)
        )
      }
    }

  lazy val testsJVM =
    MultiScalaProject("tests", base = "unit-tests", platform = MultiScalaProject.JVM, nameSuffix = true)
      .withBuildInfo(Test)
      .settings(
        noPublishSettings,
        testsCommonSettings,
        sharedTestSource(withDenylist = false),
        javaVersionSharedTestSources,
        VarHandleTestSources.settings,
        forkedJUnitSettings,
        Test / parallelExecution := false,
        libraryDependencies ++= Deps.JUnitJvm
      )
      .dependsOn(junitAsyncJVM % "test")

  lazy val testsExt =
    MultiScalaProject("testsExt", base = "unit-tests-ext", platform = MultiScalaProject.Native, idNoSuffix = true)
      .settings(noPublishSettings)
      .settings(
        // Setting only used to ensure that compiler does not crash when reporting deprecated options
        scalacOptions += "-P:scalanative:mapSourceURI:path->unused",
        // Scala 2 cannot filter the warning for the deprecated option above
        scalacOptions --= {
          if (scalaVersion.value.startsWith("2.")) Seq("-Werror")
          else Nil
        },
        nativeConfig ~= {
          _.withLinkStubs(true)
        },
        testsExtCommonSettings,
        sharedTestSource(withDenylist = false),
        javaVersionTestSourceDirectories
      )
      .withNativeCompilerPlugin
      .withJUnitPlugin
      .dependsOn(
        testInterface % "test",
        tests,
        junitRuntime,
        javalibExtDummies
      )

  lazy val testsExtJVM =
    MultiScalaProject("testsExt", base = "unit-tests-ext", platform = MultiScalaProject.JVM, nameSuffix = true)
      .settings(
        noPublishSettings,
        testsExtCommonSettings,
        sharedTestSource(withDenylist = true),
        libraryDependencies ++= Deps.JUnitJvm
      )
      .dependsOn(junitAsyncJVM % "test")

  lazy val sandbox =
    MultiScalaProject("sandbox")
      .settings(
        noJavaReleaseSettings(Compile),
        noJavaReleaseSettings(Test)
      )
      .withJUnitPlugin
      .withNativeCompilerPlugin
      .withScalaStandardLibrary
      .dependsOn(javalib, testInterface % "test", junitRuntime % "test")

// Benchmarks ------------------------------------------------------------
  /** JMH benchmarks of the Scala Native runtime, Scala 3 only, run with scala-microbench-harness (SMH) through
   *  `Benchmarks.scala`. Native, the default row, links against the runtime built here; the JVM row is for reference.
   */
  // sbt "benchmarks/run -l"
  // sbt "benchmarks/run Exceptions -wi 3 -i 5 -f 1"
  // sbt "benchmarksJVM/run Exceptions -wi 3 -i 5 -f 1"
  //
  // TODO: replace the manual setup (SMH library dependency and the suite list
  // in Benchmarks.scala) with the sbt-microbench plugin once the build is
  // updated to sbt 2.1.2, which contains the fix for the Windows issues.
  lazy val benchmarks = {
    val scalaVersion = ScalaVersions.scala3
    projectMatrix
      .in(file("benchmarks"))
      .defaultAxes(
        VirtualAxis.native,
        VirtualAxis.scalaABIVersion(scalaVersion)
      )
      .settings(
        commonSettings,
        noPublishSettings,
        noJavaReleaseSettings(Compile),
        // Built against the published runtime, use the local one instead
        libraryDependencies += ("io.github.wojciechmazur" %% "microbench" % "1.0.1")
          .excludeAll(ExclusionRule(organization = "org.scala-native"))
      )
      .nativePlatform(
        Seq(scalaVersion),
        Nil,
        (_: Project)
          .enablePlugins(MyScalaNativePlugin)
          .dependsOn(
            nscPlugin.forBinaryVersion("3") % "plugin",
            scala3lib.forBinaryVersion("3"),
            javalib.forBinaryVersion("3"),
            testInterface.forBinaryVersion("3")
          )
          .settings(
            nativeConfig ~= {
              _.withMode(Mode.releaseFull).withMultithreading(true)
            }
          )
      )
      // SMH forks fresh JVMs from the class path of the running one
      .jvmPlatform(
        Seq(scalaVersion),
        Nil,
        (_: Project).settings(
          run / fork := true,
          // JMH 1.37 uses sun.misc.Unsafe, deprecated with warnings since JDK 23
          run / javaOptions += "--sun-misc-unsafe-memory-access=allow"
        )
      )
  }

// Testing infrastructure ------------------------------------------------
  lazy val testingCompilerInterface =
    project
      .in(file("testing-compiler-interface"))
      .settings(
        noPublishSettings,
        crossPaths := false,
        crossVersion := CrossVersion.disabled,
        autoScalaLibrary := false
      )

  lazy val testingCompiler =
    MultiScalaProject("testingCompiler", base = "testing-compiler")
      .settings(
        noPublishSettings,
        libraryDependencies ++= Deps.compilerPluginDependencies(
          scalaVersion.value
        ),
        Compile / unmanagedSourceDirectories ++= {
          val base = baseDirectory.value.getParentFile()
          val oldCompat: File = base / "src/main/compat-old"
          val newCompat: File = base / "src/main/compat-new"
          val scala2Compat = CrossVersion
            .partialVersion(scalaVersion.value)
            .collect {
              case (2, 12) =>
                val revision =
                  scalaVersion.value
                    .stripPrefix("2.12.")
                    .takeWhile(_.isDigit)
                    .toInt
                if (revision < 13) oldCompat
                else newCompat
              case (2, 13) => newCompat
            }
          val scala3Compat =
            Settings.compilerVersionSpecificSourceDirs(
              (Compile / sourceDirectory).value,
              scalaVersion.value,
              sLog.value
            )
          scala2Compat.toSeq ++ scala3Compat
        },
        exportJars := true
      )
      .mapBinaryVersions(_ => _.dependsOn(testingCompilerInterface))

  lazy val testInterface =
    MultiScalaProject("testInterface", base = "test-interface")
      .settings(
        publishSettings(Some(VersionScheme.BreakOnPatch)),
        testInterfaceCommonSourcesSettings
      )
      .withNativeCompilerPlugin
      .withJUnitPlugin
      .withScalaStandardLibrary
      .dependsOn(
        javalib,
        testInterfaceSbtDefs,
        junitRuntime % "test",
        junitAsyncNative % "test"
      )

  lazy val testInterfaceSbtDefs =
    MultiScalaProject("testInterfaceSbtDefs", base = "test-interface-sbt-defs")
      .settings(publishSettings(Some(VersionScheme.BreakOnMajor)))
      .settings(docsSettings)
      .withNativeCompilerPlugin
      .withScalaStandardLibrary

  lazy val testRunner =
    MultiScalaProject("testRunner", base = "test-runner")
      .settings(
        publishSettings(None),
        testInterfaceCommonSourcesSettings,
        libraryDependencies ++= Deps.TestRunner
      )
      .dependsOn(toolsJVM, junitAsyncJVM % "test")

// JUnit modules ------------------------------------------------
  lazy val junitRuntime =
    MultiScalaProject("junitRuntime", base = "junit-runtime")
      .settings(publishSettings(Some(VersionScheme.BreakOnMajor)))
      .withNativeCompilerPlugin
      .dependsOn(testInterfaceSbtDefs)

  lazy val junitTestOutputsNative =
    MultiScalaProject("junitTestOutputs", base = "junit-test", platform = MultiScalaProject.Native, nameSuffix = true)
      .settings(commonJUnitTestOutputsSettings)
      .withNativeCompilerPlugin
      .withJUnitPlugin
      .dependsOn(
        junitRuntime % "test",
        junitAsyncNative % "test",
        testInterface % "test"
      )

  lazy val junitTestOutputsJVM =
    MultiScalaProject("junitTestOutputs", base = "junit-test", platform = MultiScalaProject.JVM, nameSuffix = true)
      .settings(
        commonJUnitTestOutputsSettings,
        libraryDependencies ++= Deps.JUnitJvm
      )
      .dependsOn(junitAsyncJVM % "test")

  lazy val junitAsyncNative =
    MultiScalaProject("junitAsync", base = "junit-async", platform = MultiScalaProject.Native, nameSuffix = true)
      .settings(
        Compile / publishArtifact := false
      )
      .withNativeCompilerPlugin
      .withScalaStandardLibrary
      .dependsOn(javalib)

  lazy val junitAsyncJVM =
    MultiScalaProject("junitAsync", base = "junit-async", platform = MultiScalaProject.JVM, nameSuffix = true)
      .settings(
        publishArtifact := false
      )

  lazy val scalaPartest =
    MultiScalaProject(
      "scalaPartest",
      base = Some(file("scala-partest")),
      crossVersions = Some(MultiScalaProject.scalaCrossVersions.removed("2.12"))
    )
      .settings(
        noPublishSettings,
        partestSettings,
        scalacOptions --= Seq(
          "-Werror"
        ),
        // Sources of the Scala 3 integration depend on the fetched compiler tests
        bspEnabled := ideScalaVersion.startsWith("2."),
        resolvers += Resolver.typesafeIvyRepo("releases"),
        fetchScalaSource / artifactPath := fileConverter.value.toVirtualFile(
          baseDirectory.value.getParentFile.toPath() / "fetchedSources" / scalaVersion.value
        ),
        fetchScalaSource := Def.uncached {
          val s = streams.value
          val ver = scalaVersion.value
          if (shouldPartest.value) {
            val configs = (ThisBuild / baseDirectory).value / "scala-partest-tests" / "src" / "test" / "resources" /
              "scala" / "tools" / "partest" / "scalanative"
            checkPartestScalaVersion(configs / scalaBinaryVersion.value, ver)
          }
          val trgDir = fileConverter.value.toPath((fetchScalaSource / artifactPath).value).toFile

          val (repoURL, ref) = CrossVersion
            .partialVersion(ver)
            .collect {
              case (2, _) => "https://github.com/scala/scala.git" -> s"v$ver"
              case (3, _) => "https://github.com/scala/scala3.git" -> ver
            }
            .getOrElse(throw new RuntimeException("Invalid Scala version"))

          checkoutScalaUpstreamSources(s.log, trgDir, repoURL, ref)
          trgDir
        },
        libraryDependencies ++= {
          if (!shouldPartest.value) Nil
          else Deps.ScalaPartest(scalaVersion.value)
        },
        Compile / sources := {
          if (!shouldPartest.value) Nil
          else (Compile / sources).value
        }
      )
      .mapBinaryVersions {
        case "3" => _.settings(vulpixSettings)
        case _   => identity
      }
      .dependsOn(nscPlugin, toolsJVM)

  lazy val scalaPartestTests =
    MultiScalaProject(
      "scalaPartestTests",
      base = Some(file("scala-partest-tests")),
      crossVersions = Some(MultiScalaProject.scalaCrossVersions.removed("2.12"))
    )
      .settings(
        noPublishSettings,
        partestSettings,
        bspEnabled := false,
        Test / fork := true,
        // Override the dependency of partest - see Scala.js issue #1889
        dependencyOverrides += Deps.ScalaLibrary(scalaVersion.value) % "test",
        scalacOptions -= "-Xsource:3"
      )
      .mapBinaryVersions {
        case "3" => _.settings(vulpixTestsSettings)
        case v   =>
          _.settings(
            // Compiles and links multiple tests in parallel
            Test / javaOptions ++= Seq(
              s"-Xmx${sys.env.getOrElse("SCALANATIVE_PARTEST_MAX_HEAP", "6G")}",
              s"-Dscalanative.partest.workDir=${(crossTarget.value / "partest").getAbsolutePath}"
            ),
            testFrameworks ++= {
              if (shouldPartest.value)
                Seq(new TestFramework("scala.tools.partest.scalanative.Framework"))
              else Seq.empty
            },
            partestTestsSettings(
              scalaPartest = scalaPartest.forBinaryVersion(v),
              nativeLibraries = Seq(auxlib, scalalib, scalaPartestRuntime).map(_.forBinaryVersion(v))
            )
          )
      }
      .dependsOn(scalaPartest % "test", javalib)

  /** Tests of the Scala 2 compiler, executed using its partest framework */
  private def partestTestsSettings(scalaPartest: Project, nativeLibraries: Seq[Project]) = Def.settings(
    Test / definedTests ++= Def
      .taskDyn[Seq[sbt.TestDefinition]] {
        if (!shouldPartest.value) Def.task(Seq.empty)
        else
          Def.task {
            val _ = (scalaPartest / fetchScalaSource).value
            Seq(
              new sbt.TestDefinition(
                s"partest-${scalaVersion.value}",
                // marker fingerprint since there are no test classes
                // to be discovered by sbt:
                new sbt.testing.AnnotatedFingerprint {
                  def isModule = true
                  def annotationName = "partest"
                },
                true,
                Array()
              )
            )
          }
      }
      .value,
    testOptions += {
      val nativeCp = nativeLibraries
        .map(_ / Compile / packageBin)
        .join
        .value
        .map(fileConverter.value.toPath(_).toAbsolutePath)
        .mkString(pathSeparator)

      Tests.Argument(s"--nativeClasspath=$nativeCp")
    }
  )

  /** Evaluates the task, which might fetch the upstream sources, only if the Scala version is tested */
  private def ifPartest[T](task: Def.Initialize[Task[Seq[T]]]): Def.Initialize[Task[Seq[T]]] =
    Def.taskDyn { if (shouldPartest.value) task else Def.task(Seq.empty[T]) }

  /** Compiles Vulpix, the test framework of the Scala 3 compiler, which is not published, using the sources matching
   *  the tested version of Scala.
   */
  private def vulpixSettings = Def.settings(
    noJavaReleaseSettings(Compile),
    libraryDependencies ++= {
      if (shouldPartest.value) Deps.Vulpix(scalaVersion.value) else Nil
    },
    Compile / unmanagedSources ++= Def.uncached {
      ifPartest(Def.task {
        val testsDir = fetchScalaSource.value / "compiler" / "test" / "dotty"
        val tools = testsDir / "tools"
        val vulpix = ((tools / "vulpix") * ("*.scala" || "*.java"))
          .get()
          .filterNot(f => f.getName.endsWith("Tests.scala") || f.getName == "ParallelTesting.scala")
        val dependencies = Seq(
          testsDir / "Properties.scala",
          tools / "TestSources.scala",
          tools / "utils.scala",
          tools / "debug" / "Debugger.scala",
          tools / "debug" / "DebugStepAssert.scala",
          tools / "debug" / "ExpressionEvaluator.scala",
          tools / "dotc" / "CoverageSupport.scala",
          tools / "dotc" / "reporting" / "TestReporter.scala"
        )
        vulpix ++ dependencies
      }).value
    },
    // On JDK 21 threads of a ForkJoinPool can be interrupted after its shutdown when
    // all of them are blocked, Vulpix does it directly after submitting the tests.
    // It also gives up on a group of tests after 20 minutes, no matter how many tests there are.
    Compile / sourceGenerators += Def.uncached {
      ifPartest(Def.task {
        val original =
          fetchScalaSource.value / "compiler" / "test" / "dotty" / "tools" / "vulpix" / "ParallelTesting.scala"
        val replacements = Seq(
          "JExecutors.newWorkStealingPool(" -> "JExecutors.newFixedThreadPool(",
          "awaitTermination(20, TimeUnit.MINUTES)" -> "awaitTermination(1, TimeUnit.DAYS)"
        )
        val content = replacements.foldLeft(IO.read(original)) {
          case (content, (from, to)) =>
            if (!content.contains(from)) throw new MessageOnlyException(s"Expected $from in $original")
            content.replace(from, to)
        }
        val patched = (Compile / sourceManaged).value / "vulpix" / "ParallelTesting.scala"
        IO.write(patched, content)
        Seq(patched)
      })
    }
  )

  /** Tests of the Scala 3 compiler, executed using Vulpix from JUnit tests */
  private def vulpixTestsSettings = Def.settings(
    libraryDependencies ++= {
      if (shouldPartest.value) Deps.JUnitJvm else Nil
    },
    Test / sources := {
      if (shouldPartest.value) (Test / sources).value else Nil
    },
    testOptions += Tests.Argument(TestFrameworks.JUnit, "-a", "-s", "-v"),
    // Vulpix is parallel on its own
    Test / parallelExecution := false,
    // Vulpix looks for the tests in the working directory
    Test / forkOptions := Def.uncached {
      val options = (Test / forkOptions).value
      if (!shouldPartest.value) options
      else {
        val scalaSources = (scalaPartest.v3 / fetchScalaSource / artifactPath).value
        options.withWorkingDirectory(fileConverter.value.toPath(scalaSources).toFile)
      }
    },
    Test / javaOptions ++= Def.uncached {
      ifPartest(Def.task {
        val _ = (scalaPartest.v3 / fetchScalaSource).value
        val converter = fileConverter.value
        def absolutePath(ref: xsbti.HashedVirtualFileRef) = converter.toPath(ref).toAbsolutePath.toString

        val testClasspath = (Test / externalDependencyClasspath).value.map(attr => absolutePath(attr.data))
        val compilerArtifacts = Seq(
          "dottyInterfaces" -> "scala3-interfaces",
          "dottyCompiler" -> "scala3-compiler_3",
          "tastyCore" -> "tasty-core_3",
          "compilerInterface" -> "compiler-interface",
          "scalaLibrary" -> "scala-library",
          "asm" -> "asm"
        ).flatMap { (property, artifact) =>
          testClasspath
            // No version in the Scala library provided by sbt
            .find(path => file(path).getName.matches(s"${java.util.regex.Pattern.quote(artifact)}(-\\d.*)?\\.jar"))
            .map(path => s"-Ddotty.tests.classes.$property=$path")
        }
        val nativeClasspath = (scala3lib.v3 / Compile / fullClasspathAsJars).value
          .map(attr => absolutePath(attr.data)) ++ Seq(
          (javalib.v3 / Compile / packageBin).value,
          (posixlib.v3 / Compile / packageBin).value,
          (windowslib.v3 / Compile / packageBin).value
        ).map(absolutePath(_))

        compilerArtifacts ++ Seq(
          // Compiles and links multiple tests in parallel
          s"-Xmx${sys.env.getOrElse("SCALANATIVE_PARTEST_MAX_HEAP", "6G")}",
          "-Xss4M",
          s"-Dscalanative.partest.scalaVersion=${scalaVersion.value}",
          s"-Dscalanative.partest.compilerPlugin=${absolutePath((nscPlugin.v3 / Compile / packageBin).value)}",
          s"-Dscalanative.partest.nativeCp=${nativeClasspath.distinct.mkString(pathSeparator)}",
          s"-Dscalanative.partest.workDir=${(crossTarget.value / "partest").getAbsolutePath}"
        )
      }).value
    }
  )

  lazy val scalaPartestRuntime =
    MultiScalaProject(
      "scalaPartestRuntime",
      base = Some(file("scala-partest-runtime")),
      crossVersions = Some(MultiScalaProject.scalaCrossVersions.removed("2.12"))
    )
      .settings(noPublishSettings, partestSettings)
      .zippedSettings(Seq("scalaPartest", "junitRuntime")) {
        case Seq(scalaPartest, junitRuntime) =>
          Def.settings(
            Compile / unmanagedSources ++= {
              if (!shouldPartest.value) Nil
              else {
                val upstreamDir = (scalaPartest / fetchScalaSource).value
                CrossVersion
                  .partialVersion(scalaVersion.value)
                  .collect {
                    case (2, 13) =>
                      val testkit =
                        upstreamDir / "src/testkit/scala/tools/testkit"
                      val partest =
                        upstreamDir / "src/partest/scala/tools/partest"
                      Seq(
                        testkit / "AssertUtil.scala",
                        partest / "Util.scala"
                      )
                  }
                  .getOrElse(Seq.empty[File])
              }
            },
            Compile / unmanagedSourceDirectories ++= {
              if (!shouldPartest.value) Nil
              else
                Seq(
                  (junitRuntime / Compile / scalaSource).value / "org"
                )
            }
          )
      }
      .withNativeCompilerPlugin
      .dependsOn(scalalib)

  lazy val scalaPartestJunitTests = MultiScalaProject(
    "scalaPartestJunitTests",
    base = Some(file("scala-partest-junit-tests")),
    crossVersions = Some(MultiScalaProject.scalaCrossVersions.removed("2.12"))
  )
    .settings(
      noPublishSettings,
      partestSettings,
      bspEnabled := false,
      scalacOptions ++= Seq(
        "-language:higherKinds"
      ),
      scalacOptions ++= {
        // Suppress deprecation warnings for Scala partest sources
        Seq("-Wconf:cat=deprecation:s")
      },
      scalacOptions --= Seq(
        "-Werror",
        "-Xsource:3"
      ),
      // No control over sources
      nativeConfig ~= { _.withCheckFeatures(false) },
      testOptions += Tests.Argument(TestFrameworks.JUnit, "-a", "-s")
    )
    .zippedSettings(scalaPartest) { scalaPartest =>
      Def.settings(
        Compile / unmanagedSources ++= {
          if (!shouldPartest.value) Nil
          else {
            val upstreamDir = (scalaPartest / fetchScalaSource).value
            CrossVersion.partialVersion(scalaVersion.value) match {
              case Some((3, _)) =>
                Seq(upstreamDir / "library/test/tools/AssertUtil.scala")
              case _ =>
                val testkit = upstreamDir / "src/testkit/scala/tools/testkit"
                Seq("AssertUtil.scala", "ReflectUtil.scala", "TempDir.scala").map(testkit / _)
            }
          }
        },
        Test / unmanagedSources ++= {
          if (!shouldPartest.value) Nil
          else {
            val denylist: Set[String] = {
              val versionTestsDir =
                (Test / resourceDirectory).value / scalaBinaryVersion.value
              val base =
                denylistedFromFile(versionTestsDir / "DenylistedTests.txt")
              val requiringMultithreading =
                if (nativeConfig.value.multithreading.getOrElse(true))
                  Set.empty[String]
                else
                  denylistedFromFile(
                    versionTestsDir / "DenylistedTests-require-threads.txt",
                    ignoreMissing = true
                  )
              base ++ requiringMultithreading
            }

            val upstreamDir = (scalaPartest / fetchScalaSource).value
            val isScala3 = scalaBinaryVersion.value == "3"
            val jUnitTestsPath =
              if (isScala3) upstreamDir / "library" / "test"
              else upstreamDir / "test" / "junit"
            val scalaScalaJUnitSources = allScalaFromDir(jUnitTestsPath)
            // Single tests are disabled using `<file>#<method>`
            val (denylistedMethods, denylistedFiles) = denylist.partition(_.contains("#"))
            checkDenylistCoherency(
              denylistedFiles ++ denylistedMethods.map(_.takeWhile(_ != '#')),
              scalaScalaJUnitSources
            )
            val methodsByFile = denylistedMethods.toSeq
              .map(_.split("#", 2))
              .groupMap(_.head)(_.last)
            // Timeouts of the tests are not supported by the Scala 3 JUnit compiler plugin
            def removeTimeouts(content: String) =
              if (isScala3) content.replaceAll("""@Test\(timeout ?= ?\d+L?\)""", "@Test")
              else content
            val patchedDir = (Test / sourceManaged).value / "partest-junit"
            scalaScalaJUnitSources.collect {
              case (rel, file) if !denylistedFiles.contains(rel) =>
                val original = IO.read(file)
                // Without the annotation method becomes unreachable, so it's not linked
                val content = methodsByFile
                  .getOrElse(rel, Nil)
                  .foldLeft(removeTimeouts(original)) { (content, method) =>
                    val test = s"""@Test([^\\n]*\\s+(?:final )?def \\Q$method\\E(?!\\w))"""
                    val patched = content.replaceAll(test, "$1")
                    if (patched == content)
                      throw new MessageOnlyException(s"Not found denylisted test $rel#$method")
                    patched
                  }
                if (content == original) file
                else {
                  val patched = patchedDir / rel
                  IO.write(patched, content)
                  patched
                }
            }
          }
        }
      )
    }
    .mapBinaryVersions {
      case "3" =>
        _.settings(
          libraryDependencies ++= {
            if (shouldPartest.value) Seq(Deps.ScalaCheckNative % "test") else Nil
          },
          // Published ScalaCheck contains NIR of older plugin, reported by the checks
          nativeConfig ~= { _.withCheckFatalWarnings(false) }
        )
      case _ => identity
    }
    .withNativeCompilerPlugin
    .withJUnitPlugin
    .dependsOn(
      junitRuntime,
      testInterface % "test"
    )

  implicit class MultiProjectOps(val project: MultiScalaProject) extends AnyVal {
    def withScalaStandardLibrary: MultiScalaProject = {
      project.mapBinaryVersions {
        case v @ ("2.12" | "2.13") => _.dependsOn(scalalib.forBinaryVersion(v))
        case v @ "3"               => _.dependsOn(scala3lib.forBinaryVersion(v))
      }
    }

    /** Uses the Scala Native compiler plugin. */
    def withNativeCompilerPlugin: MultiScalaProject = {
      if (isGeneratingForIDE) project
      else project.dependsOn((nscPlugin % "plugin"))
    }.enablePlugins(MyScalaNativePlugin)

    def withJUnitPlugin: MultiScalaProject = {
      if (isGeneratingForIDE) project
      else
        project.mapBinaryVersions { version =>
          _.settings(
            Test / testOptions :=
              Tests.Argument(TestFrameworks.JUnit, "--verbosity=1") +:
                (Test / testOptions).value,
            Test / scalacOptions += Def.taskDyn {
              val pluginProject = junitPlugin.forBinaryVersion(version)
              (pluginProject / Compile / packageBin).map { jar =>
                s"-Xplugin:${jar.id}"
              }
            }.value
          )
        }
    }

    /** Depends on the sources of another project. */
    def dependsOnSource(dependency: MultiScalaProject): MultiScalaProject = {
      if (isGeneratingForIDE && !project.dependsOnSourceInIDE)
        project.dependsOn(dependency)
      else
        project.zippedSettings(dependency) { dependency =>
          Def.settings(
            Compile / unmanagedSourceDirectories ++= (dependency / Compile / unmanagedSourceDirectories).value,
            Compile / managedSources ++= (dependency / Compile / managedSources).value
          )
        }
    }

    def withBuildInfo(configuration: Configuration, buildInfoPkg: Option[String] = None): MultiScalaProject =
      project
        .enablePlugins(BuildInfoPlugin)
        .settings(
          buildInfoPackage := buildInfoPkg.getOrElse("scala.scalanative.buildinfo"),
          buildInfoObject := "ScalaNativeBuildInfo",
          buildInfoKeys := Seq(
            BuildInfoKey(version),
            BuildInfoKey(scalaVersion)
          )
        )
        .settings(
          configuration match {
            case Compile =>
              require(buildInfoPkg.isDefined, "BuildInfo for published modules requires explicit buildInfoPackage")
              Def.settings(
                buildInfoOptions += BuildInfoOption.PackagePrivate
              )
            case Test =>
              // Keys may depend on the native libraries, compiling the main sources must not evaluate them
              Def.settings(
                BuildInfoPlugin.buildInfoScopedSettings(Test),
                Compile / buildInfo := Def.uncached(Seq.empty[File])
              )
          }
        )

    def withCommonTools: MultiScalaProject =
      project
        .settings(
          toolSettings,
          // Running tests in parallel results in `FileSystemAlreadyExistsException`
          Test / parallelExecution := false,
          // Added to the debug symbols of the programs built, see `build.LLVM.embedLLDBScript`
          Compile / resourceGenerators += Def.task {
            val script = (ThisBuild / baseDirectory).value / "ScalaNativeLLDBFormatter.py"
            val resource =
              (Compile / resourceManaged).value / "scala-native" / "lldb" / script.getName
            IO.copyFile(script, resource)
            Seq(resource)
          }.taskValue
        )

  }

  implicit def implicitStringToFileOpt(subdir: String): Option[File] = Some(file(subdir))

}
