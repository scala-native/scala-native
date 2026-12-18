package scala.scalanative
package codegen
package llvm

import java.io.File
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}

import scala.collection.mutable
import scala.concurrent._
import scala.util.Success

import scala.scalanative.build
import scala.scalanative.build.ScalaNative.{dumpDefns, encodedMainClass}
import scala.scalanative.build.{Build, Config, IO}
import scala.scalanative.codegen.llvm.compat.os.OsCompat
import scala.scalanative.codegen.{Metadata => CodeGenMetadata}
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.linker.ReachabilityAnalysis
import scala.scalanative.util.{Scope, partitionBy, procs}

object CodeGen {
  type IRGenerator = Future[Path]
  type IRGenerators = Seq[IRGenerator]

  /** Lower and generate code for given assembly. */
  def apply(config: build.Config, analysis: ReachabilityAnalysis.Result)(
      implicit ec: ExecutionContext
  ): Future[IRGenerators] = {
    val defns = analysis.defns
    val proxies = GenerateReflectiveProxies(analysis.dynimpls, defns)

    implicit def logger: build.Logger = config.logger
    implicit val platform: PlatformInfo = PlatformInfo(config)
    implicit val meta: CodeGenMetadata =
      new CodeGenMetadata(analysis, config, proxies)

    val generated = Generate(encodedMainClass(config), defns ++ proxies)
    val embedded = ResourceEmbedder(config)
    val input = generated ++ embedded
    if (config.dump)
      // The lowered program is dumped as a whole. This is not the pipeline
      // of a build without `dump`: there methods are lowered by the code
      // generation tasks, grouped by output file
      lower(input)
        .andThen { case Success(defns) => dumpDefns(config, "lowered", defns) }
        .map(emit(config, _, lowerDefinitions = false))
    else
      // Methods are lowered file by file where their code is generated:
      // lowering all first keeps a second copy of the program in memory
      Future(Lower.declarations(input))
        .map(emit(config, _, lowerDefinitions = true))
  }

  private[scalanative] def lower(
      defns: Seq[nir.Defn]
  )(implicit
      meta: CodeGenMetadata,
      logger: build.Logger,
      ec: ExecutionContext
  ): Future[Seq[nir.Defn]] = {

    val loweringJobs = partitionBy(defns)(_.name).map {
      case (_, defns) => Future(Lower(defns))
    }

    Future
      .foldLeft(loweringJobs)(mutable.UnrolledBuffer.empty[nir.Defn]) {
        case (buffer, defns) => buffer ++= defns
      }
      .map(_.toSeq)
  }

  private final val EmptyPath = "__empty"

  /** Generate code for given assembly.
   *
   *  @param lowerDefinitions
   *    the methods are not lowered yet, see [[Lower.declarations]]
   */
  private def emit(
      config: build.Config,
      assembly: Seq[nir.Defn],
      lowerDefinitions: Boolean
  )(implicit
      meta: CodeGenMetadata,
      logger: build.Logger,
      ec: ExecutionContext
  ): IRGenerators =
    Scope { implicit in =>
      // Of a method only the name, the attributes and the type are read
      val env = assembly.map(defn => defn.name -> defn).toMap
      // To be called by the thread that generates the code
      def definitions(): nir.Defn.Define => nir.Defn.Define =
        if (lowerDefinitions) Lower.definitions()
        else identity
      val outputDirPath = config.workDir.resolve("generated")
      if (Build.userConfigHasChanged(config))
        IO.deleteRecursive(outputDirPath)
      Files.createDirectories(outputDirPath)
      val outputDir = VirtualDirectory.real(outputDirPath)
      val sourceCodeCache = new SourceCodeCache(config)

      def outputFileId(defn: nir.Defn): String =
        defn.pos.source.directory
          .getOrElse(EmptyPath)

      // Partition into multiple LLVM IR files proportional to number
      // of available processors. This prevents LLVM from optimizing
      // across IR module boundary unless LTO is turned on.
      def separate(): IRGenerators =
        partitionBy(assembly, procs)(outputFileId).toSeq.map {
          case (id, defns) =>
            Future {
              val sorted = defns.sortBy(_.name)
              Impl(env, sorted, sourceCodeCache, definitions())
                .gen(id.toString, outputDir)
            }
        }

      // Incremental compilation code generation
      def separateIncrementally(): IRGenerators = {
        val ctx = new IncrementalCodeGenContext(config, meta)
        ctx.collectFromPreviousState()

        // Partition into multiple LLVM IR files per Scala source file originated from.
        // We previously partitioned LLVM IR files by package.
        // However, this caused issues with the Darwin linker when generating N_OSO symbols,
        // if a single Scala source file generates multiple LLVM IR files with the compilation unit DIEs
        // referencing the same Scala source file.
        // Because, the Darwin linker distinguishes compilation unit DIEs (debugging information entries)
        // by their DW_AT_name, DW_comp_dir attribute, and the object files' timestamps.
        // If the CU DIEs and timestamps are duplicated, the Darwin linker cannot distinguish the DIEs,
        // and one of the duplicates will be ignored.
        // As a result, the N_OSO symbol (which points to the object file path) is missing in the final binary,
        // and dsymutil fails to link some debug symbols from object files.
        // see: https://github.com/scala-native/scala-native/issues/3458#issuecomment-1701036738
        //
        // To address this issue, we partition into multiple LLVM IR files per Scala source file originated from.
        // This will ensure that each LLVM IR file only references a single Scala source file,
        // which will prevent the Darwin linker failing to generate N_OSO symbols.
        val llvmIRGenerators = assembly.groupBy(outputFileId).toSeq.map {
          case (dir, unlowered) =>
            Future {
              // The reuse of a file is decided by its lowered definitions
              val lower = definitions()
              val defns = unlowered.map {
                case defn: nir.Defn.Define => lower(defn)
                case defn                  => defn
              }
              val hash = dir.hashCode().toHexString
              val extension =
                ir.ModuleWriter(config.compilerConfig.emitTextualIR)
                  .fileExtension
              val outFile = outputDirPath.resolve(s"$hash.$extension")
              val ownerDirectory = outFile.getParent()

              ctx.addEntry(hash, defns)
              // Also if the output is missing, e.g. removed by a build in the
              // other format
              if (ctx.shouldCompile(hash) || !Files.exists(outFile)) {
                val sorted = defns.sortBy(_.name)
                if (!Files.exists(ownerDirectory))
                  Files.createDirectories(ownerDirectory)
                Impl(env, sorted, sourceCodeCache, identity)
                  .gen(hash, outputDir)
              } else {
                assert(ownerDirectory.toFile.exists())
                config.logger.debug(
                  s"Content of directory in $dir has not changed, skiping generation of $hash.$extension"
                )
                outFile
              }
            }
        }
        // The last file to finish saves the keys before completing, a failed
        // file completes once no other one is still writing
        val remaining = new AtomicInteger(llvmIRGenerators.size)
        val failed = new AtomicBoolean(false)
        val settled = Promise[Unit]()
        llvmIRGenerators.map(_.transformWith { result =>
          if (result.isFailure) failed.set(true)
          if (remaining.decrementAndGet() == 0)
            try ctx.finish(succeeded = !failed.get())
            finally settled.success(())
          if (result.isFailure) settled.future.transform(_ => result)
          else Future.fromTry(result)
        })
      }

      val maybeBuildInfoGenerator = new Impl.BuildInfoCodegen(env)
        .generateIfSupported(outputDir, config)
        .map(Future.successful)

      val llvmIRGenerators =
        if (config.compilerConfig.useIncrementalCompilation)
          separateIncrementally()
        else separate()
      // Release-size keeps binaries small, frames are named `module+0xoffset`
      val maybeSymbolTableGenerator =
        if (config.usesSymbolTable) Some(Future {
          val withEntries = config.mode != build.Mode.releaseSize
          SymbolTableCodeGen(env, assembly, outputDirPath, withEntries)
        })
        else None

      llvmIRGenerators ++ maybeBuildInfoGenerator ++ maybeSymbolTableGenerator
    }

  private object Impl {
    import scala.scalanative.codegen.llvm.AbstractCodeGen
    def apply(
        env: Map[nir.Global, nir.Defn],
        defns: Seq[nir.Defn],
        sourcesCache: SourceCodeCache,
        lower: nir.Defn.Define => nir.Defn.Define
    )(implicit
        meta: CodeGenMetadata
    ): AbstractCodeGen = new StdCodeGen(env, defns, sourcesCache, lower)

    private class StdCodeGen(
        env: Map[nir.Global, nir.Defn],
        defns: Seq[nir.Defn],
        sourcesCache: SourceCodeCache,
        lower: nir.Defn.Define => nir.Defn.Define
    )(implicit
        meta: CodeGenMetadata
    ) extends AbstractCodeGen(env, defns) {
      override def sourceCodeCache: SourceCodeCache = sourcesCache
      override protected def lowered(defn: nir.Defn.Define): nir.Defn.Define =
        lower(defn)
    }

    class BuildInfoCodegen(env: Map[nir.Global, nir.Defn])(implicit
        meta: CodeGenMetadata
    ) extends AbstractCodeGen(env, Nil) {
      import meta.config
      val buildInfos: Map[String, Any] = Map(
        "Sanitizer" -> config.sanitizer.map(_.name).getOrElse("disabled"),
        "Debug metadata" -> config.sourceLevelDebuggingConfig.enabled,
        "Embed resources" -> config.embedResources,
        "GC" -> config.gc,
        "LTO" -> config.lto,
        "Link stubs" -> config.linkStubs,
        "Mode" -> config.mode,
        "Multithreading" -> config.multithreadingSupport,
        "Optimize" -> config.optimize
      )

      /* Enable feature only where known to work. Add to list as experience grows
       * FreeBSD uses elf format so it _should_ work, but it has not been
       * exercised.
       */

      def generateIfSupported(
          dir: VirtualDirectory,
          config: build.Config
      ): Option[Path] =
        if (config.targetsLinux) Some(gen("", dir))
        else None

      // Only metadata
      override protected def moduleTriple: String = null

      override def gen(unused: String, dir: VirtualDirectory): Path = {
        if (generateDebugMetadata) {
          val snVersion = scala.scalanative.nir.Versions.current
          val compilerInfo = s"Scala Native v$snVersion"
          val buildInfo = buildInfos
            .map { case (key, value) => s"$key: $value" }
            .mkString(", ")

          // From lld.llvm.org doc: readelf --string-dump .comment <output-file>
          moduleBuilder.namedMetadata(
            "llvm.ident",
            moduleBuilder.metadata.tuple(
              moduleBuilder.metadata.str(s"$compilerInfo ($buildInfo)")
            )
          )
        }
        write(dir, "__buildInfo")
      }
      override def sourceCodeCache: SourceCodeCache =
        throw new UnsupportedOperationException()
    }
  }

  private[scalanative] def depends(implicit
      platform: PlatformInfo
  ): Seq[nir.Global] = {
    val buf = mutable.UnrolledBuffer.empty[nir.Global]
    buf ++= Lower.depends
    buf ++= Generate.depends
    buf.toSeq
  }
}
