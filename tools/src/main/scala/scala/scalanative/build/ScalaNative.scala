package scala.scalanative
package build

import java.nio.file.{Files, Path}

import scala.collection.mutable
import scala.concurrent._
import scala.util.Success

import scala.scalanative.checker.Check
import scala.scalanative.codegen.PlatformInfo
import scala.scalanative.codegen.llvm.CodeGen
import scala.scalanative.interflow.Interflow
import scala.scalanative.linker.{
  ClassLoader, Link, LinkingException, Reach, ReachabilityAnalysis
}
import scala.scalanative.util.Scope

/** Internal utilities to instrument Scala Native linker, optimizer and codegen.
 */
private[scalanative] object ScalaNative {

  /** Compute all globals that must be reachable based on given configuration.
   */
  def entries(config: Config): Seq[nir.Global] = {
    implicit val platform: PlatformInfo = PlatformInfo(config)
    val entry = mainEntry(config).map(_._2)
    val dependencies = CodeGen.depends ++ Interflow.depends
    entry ++: dependencies
  }

  /** Given the classpath and main entry point, link under closed-world
   *  assumption.
   */
  def link(config: Config, entries: Seq[nir.Global])(implicit
      scope: Scope,
      ec: ExecutionContext
  ): Future[ReachabilityAnalysis.Result] =
    load(config, entries, ClassLoader.fromDisk(config))
      .flatMap(checkLinked(config, _))

  /** Finds the reachable part of the program. The result has to be passed to
   *  `checkLinked`, unless it's discarded.
   */
  private[build] def load(
      config: Config,
      entries: Seq[nir.Global],
      loader: => ClassLoader
  )(implicit ec: ExecutionContext): Future[ReachabilityAnalysis] = Future {
    val mtSupport = config.compilerConfig.multithreading
      .getOrElse("detect")
    val linkingMsg = s"Linking (multithreadingEnabled=${mtSupport})"
    config.logger.time(linkingMsg) {
      Reach(config, entries, loader)
    }
  }

  /** Reports the result of `load`, fails if it has missing symbols. */
  private[build] def checkLinked(
      config: Config,
      analysis: ReachabilityAnalysis
  )(implicit ec: ExecutionContext): Future[ReachabilityAnalysis.Result] =
    withReachabilityPostprocessing(
      config,
      stage = "classloading",
      dumpFile = "linked",
      forceQuickCheck = true
    )(Future.successful(analysis))

  /** Optimizer high-level NIR under closed-world assumption. */
  def optimize(config: Config, analysis: ReachabilityAnalysis.Result)(implicit
      ec: ExecutionContext
  ): Future[ReachabilityAnalysis.Result] = {
    import config.logger
    def run(
        interflow: (
            Config,
            ReachabilityAnalysis.Result
        ) => Future[Seq[nir.Defn]]
    ) =
      withReachabilityPostprocessing(
        config,
        stage = "optimization",
        dumpFile = "optimized",
        forceQuickCheck = false
      ) {
        // Capturing `analysis` would keep the unoptimized program in memory
        val entries = analysis.entries
        interflow(config, analysis).map(Link(config, entries, _))
      }

    if (config.compilerConfig.optimize)
      logger.timeAsync(s"Optimizing (${config.mode} mode)") {
        run(Interflow.optimize(_, _))
      }
    else {
      logger.info("Optimizing skipped")
      if (Interflow.hasMethodsWithTargetFeatures(analysis))
        run(Interflow.inlineIntoMethodsWithTargetFeatures(_, _))
      else Future.successful(analysis)
    }
  }

  private def withReachabilityPostprocessing(
      config: Config,
      stage: String,
      dumpFile: String,
      forceQuickCheck: Boolean
  )(
      analysis: Future[ReachabilityAnalysis]
  )(implicit ec: ExecutionContext): Future[ReachabilityAnalysis.Result] = {
    analysis
      .andThen {
        case Success(result) => dumpDefns(config, dumpFile, result.defns)
      }
      .andThen {
        case Success(result) => logLinked(config, result, stage)
      }
      .flatMap {
        case result: ReachabilityAnalysis.Result =>
          check(config, forceQuickCheck = forceQuickCheck)(result)
        case result: ReachabilityAnalysis.Failure =>
          Future.failed(
            new LinkingException(
              mainClassError(config, result).getOrElse(
                s"Unreachable symbols found after $stage run. It can happen when using dependencies not cross-compiled for Scala Native or not yet ported JDK definitions."
              )
            )
          )
      }
  }

  /** Show linked universe stats or fail with missing symbols. */
  private[scalanative] def logLinked(
      config: Config,
      analysis: ReachabilityAnalysis,
      stage: String
  ): Unit = {
    def showFailureDetails(
        analysis: ReachabilityAnalysis.Failure
    ): Unit = {
      import config.{logger => log, noColor}
      def appendBackTrace(
          buf: StringBuilder,
          backtrace: List[Reach.BackTraceElement]
      ): Unit = {
        import scala.io.AnsiColor._
        // Build stacktrace in memory to prevent its spliting when logging asynchronously
        val elems = backtrace.map {
          case elem @ Reach.BackTraceElement(_, symbol, filename, line) =>
            import symbol.argTypes
            val rendered = symbol.toString
            val descriptorStart = rendered.indexOf(symbol.name)
            val uncolored @ (modifiers, descriptor) =
              rendered.splitAt(descriptorStart)

            if (noColor) uncolored
            else {
              val (name, typeInfo) =
                if (argTypes.nonEmpty)
                  descriptor.splitAt(descriptor.indexOf("("))
                else (descriptor, "")
              modifiers -> s"$BOLD$YELLOW$name$RESET$typeInfo at $BOLD$filename:$line"
            }
        }
        if (elems.nonEmpty) {
          val padding = elems
            .map(_._1.length)
            .max
            .min(14) + 2
          elems.foreach {
            case (modifiers, tracedDescriptor) =>
              val pad = " " * (padding - modifiers.length)
              buf.append(s"$pad$modifiers$tracedDescriptor\n")
          }
        }
        buf.append("\n")
      }

      // Reported by mainClassError instead
      val mainSymbols = mainEntry(config).toSeq.flatMap(e => Seq(e._1, e._2))
      val unreachable =
        analysis.unreachable.filterNot(s => mainSymbols.contains(s.name))

      if (unreachable.nonEmpty) {
        log.error(s"Found ${unreachable.size} unreachable symbols!")
        unreachable.foreach {
          case Reach.UnreachableSymbol(_, symbol, backtrace) =>
            val buf = new StringBuilder()
            buf.append(s"Unknown $symbol, referenced from:\n")
            appendBackTrace(buf, backtrace)
            log.error(buf.toString())
        }
      }

      if (analysis.unsupportedFeatures.nonEmpty) {
        log.error(
          s"Found usage of ${analysis.unsupportedFeatures.size} unsupported features!"
        )
        analysis.unsupportedFeatures.foreach {
          case Reach.UnsupportedFeature(kind, backtrace) =>
            val buf = new StringBuilder()
            buf.append(
              s"Detected usage of unsupported feature ${kind} - ${kind.details}\nFeature referenced from:\n"
            )
            appendBackTrace(buf, backtrace)
            log.error(buf.toString())
        }
      }
    }

    def showFoundServices() = if (analysis.foundServiceProviders.nonEmpty) {
      import config.{logger => log}
      val servicesFound = analysis.foundServiceProviders.serviceProviders.size
      val serviceProvidersLoaded = analysis.foundServiceProviders.loaded
      log.info(
        s"Loaded ${serviceProvidersLoaded} service provider(s) for ${servicesFound} referenced service(s):"
      )
      analysis.foundServiceProviders.asTable(config.noColor).foreach(log.info)
    }

    def showStats(): Unit = {
      val classCount = analysis.defns.count {
        case _: nir.Defn.Class | _: nir.Defn.Module => true
        case _                                      => false
      }
      val methodCount = analysis.defns.count(_.isInstanceOf[nir.Defn.Define])
      config.logger.info(
        s"Discovered ${classCount} classes and ${methodCount} methods after $stage"
      )
    }

    showStats()
    showFoundServices()
    analysis match {
      case result: ReachabilityAnalysis.Failure =>
        showFailureDetails(result)
      case _ => ()
    }
  }

  /** Given low-level assembly, emit LLVM IR for it to the buildDirectory. */
  def codegen(config: Config, analysis: ReachabilityAnalysis.Result)(implicit
      ec: ExecutionContext
  ): Future[CodeGen.IRGenerators] = {
    val withMetadata =
      if (config.compilerConfig.sourceLevelDebuggingConfig.enabled)
        " (with debug metadata)"
      else ""
    val codeGen = CodeGen(config, analysis)
    config.logger.timeAsync(s"Generating intermediate code$withMetadata") {
      codeGen
        .flatMap(Future.sequence(_))
        .andThen {
          case Success(paths) =>
            config.logger.info(s"Produced ${paths.length} LLVM IR files")
        }
    }
    codeGen
  }

  /** Run NIR checker on the linker result. */
  def check(config: Config)(
      analysis: ReachabilityAnalysis.Result
  )(implicit ec: ExecutionContext): Future[ReachabilityAnalysis.Result] = {
    check(config, forceQuickCheck = false)(analysis)
  }

  private def check(config: Config, forceQuickCheck: Boolean)(
      analysis: ReachabilityAnalysis.Result
  )(implicit ec: ExecutionContext): Future[ReachabilityAnalysis.Result] = {
    val performFullCheck = config.check
    val checkMode = if (performFullCheck) "full" else "quick"
    val fatalWarnings = config.compilerConfig.checkFatalWarnings

    if (config.check || forceQuickCheck) {
      config.logger
        .timeAsync(s"Checking intermediate code ($checkMode)") {
          if (performFullCheck) Check(analysis)
          else Check.quick(analysis)
        }
        .map {
          case Nil    => analysis
          case errors =>
            showErrors(
              log =
                if (fatalWarnings) config.logger.error(_)
                else config.logger.warn(_),
              showContext = performFullCheck
            )(errors, analysis)

            if (fatalWarnings)
              throw new BuildException(
                "Fatal warning(s) found; see the error output for details."
              )
            analysis
        }
    } else Future.successful(analysis)
  }

  private def showErrors(
      log: String => Unit,
      showContext: Boolean
  )(errors: Seq[Check.Error], analysis: ReachabilityAnalysis.Result): Unit = {
    errors
      .groupBy(_.name)
      .toSeq
      .sortBy(_._1)
      .foreach {
        case (name, errs) =>
          log(s"\nFound ${errs.length} errors on ${name.show} :")
          def showError(err: Check.Error): Unit = log("    " + err.msg)
          if (showContext) {
            analysis.defns
              .collectFirst {
                case defn if defn != null && defn.name == name => defn
              }
              .foreach { defn =>
                val str = defn.show
                val lines = str.split("\n")
                lines.zipWithIndex.foreach {
                  case (line, idx) =>
                    log(String.format("  %04d  ", Integer.valueOf(idx)) + line)
                }
              }
            log("")
            errs.foreach { err =>
              log("  in " + err.ctx.reverse.mkString(" / ") + " : ")
              showError(err)
            }
          } else errs.foreach(showError)
      }
    log(s"\n${errors.size} errors found")
  }

  def dumpDefns(config: Config, phase: String, defns: Seq[nir.Defn]): Unit = {
    if (config.dump) {
      config.logger.time(s"Dumping intermediate code ($phase)") {
        val path = config.workDir.resolve(phase + ".hnir")
        nir.Show.dump(defns, path.toFile.getAbsolutePath)
      }
    }
  }

  /** Explains a failure to link caused by a main class without a static
   *  `main(Array[String]): Unit` entry point.
   */
  private[scalanative] def mainClassError(
      config: Config,
      analysis: ReachabilityAnalysis.Failure
  ): Option[String] =
    for {
      mainClass <- config.mainClass
      (owner, main) <- mainEntry(config)
      ownerMissing = analysis.unreachable.exists(_.name == owner)
      if ownerMissing || analysis.unreachable.exists(_.name == main)
    } yield {
      if (ownerMissing)
        s"Main class '$mainClass' was not found on the classpath."
      else {
        val name = mainClass.split('.').last
        s"Main class '$mainClass' does not define a static main method. " +
          "Scala Native requires the main class to be an object with a main method, e.g. " +
          s"`object $name { def main(args: Array[String]): Unit = ??? }`, " +
          "or a Scala 3 `@main` method."
      }
    }

  private def mainEntry(
      config: Config
  ): Option[(nir.Global.Top, nir.Global.Member)] =
    encodedMainClass(config).map(o => (o, o.member(nir.Rt.ScalaMainSig)))

  private[scalanative] def encodedMainClass(
      config: Config
  ): Option[nir.Global.Top] =
    config.mainClass.map { mainClass =>
      import scala.reflect.NameTransformer.encode
      val encoded = mainClass.split('.').map(encode).mkString(".")
      nir.Global.Top(encoded)
    }
}
