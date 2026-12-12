package java.lang.process

import java.io.{File, IOException}
import java.{util => ju}

import scala.annotation.tailrec

import scalanative.libc.LibcExt
import scalanative.meta.LinktimeInfo
import scalanative.nio.FdIO
import scalanative.posix.errno._
import scalanative.posix.spawn._
import scalanative.posix.{fcntl, unistd}
import scalanative.unsafe._
import scalanative.unsigned._

import ju.ArrayList

private[process] object UnixProcessFactory {
  val haveSpawnAddChdir = JavalibSpawn.hasFileActionsAddChdir()

  private def shell =
    if (LinktimeInfo.isAndroid) {
      val prefix = System.getenv("PREFIX")
      if (prefix == null || prefix.isEmpty) "/system/bin/sh"
      else s"$prefix/bin/sh"
    } else "/bin/sh"

  @resolvedAtLinktime
  private def hasPipe2: Boolean =
    LinktimeInfo.isLinux || LinktimeInfo.isFreeBSD ||
      LinktimeInfo.isOpenBSD || LinktimeInfo.isNetBSD

  // Without pipe2 a concurrent start can inherit the pipes. A watcher using
  // waitpid(-1) can reap the child before it is registered.
  private val serializeStarts =
    LinktimeInfo.isMultithreadingEnabled &&
      (!hasPipe2 || ProcessExitChecker.unixFactoryOpt.isEmpty)

  def apply(pb: ProcessBuilder): GenericProcess = Zone.acquire { implicit z =>
    // Opened before taking the lock, opening a FIFO waits for its other end
    val files = Array(-1, -1, -1)
    try {
      files(0) = openRedirect(pb.redirectInput())
      files(1) = openRedirect(pb.redirectOutput())
      if (!pb.redirectErrorStream())
        files(2) = openRedirect(pb.redirectError())
      if (serializeStarts) {
        val lock = GenericProcessWatcher.startLock
        lock.lock()
        try start(pb, files)
        finally lock.unlock()
      } else start(pb, files)
    } finally files.foreach(fd => if (fd != -1) unistd.close(fd))
  }

  private def start(pb: ProcessBuilder, files: Array[CInt])(implicit
      z: Zone
  ): GenericProcess =
    // Bionic reports spawn success and child exit 127 for ENOEXEC, which
    // prevents the shell fallback for scripts without a shebang.
    if (LinktimeInfo.isAndroid) forkChild(pb, files)
    else if (haveSpawnAddChdir || pb.isCwd) spawnChild(pb, files)
    else forkChild(pb, files)

  /* forkChild supports 32 bit systems and/or older operating systems when
   * changing working directory. See javalib_spawn.c  for details.
   *
   * Note well:
   *   The Fork path has a known, to some, defect when the ProcessBuilder
   *   current working directory is changed. The child process intermittently
   *   does not terminate (i.e. a zero CPU hang or, perhaps, a high CPU loop).
   *
   *   - The 'os-lib' project report of a reproducible case is captured
   *     in Scala Native Issue #4619.
   *
   *   - The 'kyo' hang captured in Issue #4615 may be another instance.
   *
   *   - The 'scalafmt' reported in #4481 may also be an instance.
   *
   *   - See also discussion about efforts to find root causes for these
   *     Issue in Issue #4620.
   */

  private def forkChild(builder: ProcessBuilder, files: Array[CInt])(implicit
      z: Zone
  ): GenericProcess = {
    val cmd = builder.command()
    val candidates = binaryPaths(builder, cmd.get(0)).toList
    if (candidates.isEmpty) throw cannotRun(cmd, ENOENT)
    val binaries = candidates.filter(isExecutableIn(builder, _))
    if (binaries.isEmpty) throw cannotRun(cmd, EACCES)

    var success = false
    val (infds, outfds, errfds) = createPipes(builder)

    def closePipe(pipe: Ptr[CInt]): Unit =
      if (pipe ne null) {
        unistd.close(!(pipe + 0))
        unistd.close(!(pipe + 1))
      }

    def closePipes(): Unit = {
      closePipe(infds)
      closePipe(outfds)
      closePipe(errfds)
    }

    def runChild(): Nothing = {
      val argv = nullTerminate(cmd)
      val envp = nullTerminate(builder.getEnvironmentAsList())

      setupChildFDS(
        !infds,
        files(0),
        builder.redirectInput(),
        unistd.STDIN_FILENO
      )
      setupChildFDS(
        !(outfds + 1),
        files(1),
        builder.redirectOutput(),
        unistd.STDOUT_FILENO
      )
      if (builder.redirectErrorStream())
        dup2(unistd.STDOUT_FILENO, unistd.STDERR_FILENO, "pipe")
      else
        setupChildFDS(
          !(errfds + 1),
          files(2),
          builder.redirectError(),
          unistd.STDERR_FILENO
        )

      closePipes()

      // send error message up child stderr
      if (!builder.isCwd) {
        val newCwd = builder.directory().toString()
        UnixProcess.throwOnError(
          unistd.chdir(toCString(newCwd)),
          s"Unable to change working directory to: ${newCwd}"
        )
      }

      binaries.foreach { b =>
        val bin = toCString(b)
        if (unistd.execve(bin, argv, envp) == -1 && errno == ENOEXEC) {
          val newArgv = nullTerminate(shellFallbackCommand(b, cmd))
          unistd.execve(toCString(shell), newArgv, envp)
          unistd._exit(127)
        }
      }

      /* execve failed. FreeBSD "man" recommends fast exit.
       * Linux says nada.
       * Code 127 is "Command not found", the convention for exec failure.
       */
      unistd._exit(127)
      throw new IOException(s"Failed to create process for command: $cmd")
    }

    @tailrec
    def fork(attempt: Int = 0): Int = {
      val pid = unistd.fork()
      if (pid == -1 && errno == EAGAIN && attempt < 4) {
        // start with 16ms, end with 128ms
        Thread.sleep(2 << (attempt + 4))
        fork(attempt + 1)
      } else pid
    }

    try {
      val pid = UnixProcess.throwOnError(fork(0), "Unable to fork process")
      if (pid == 0) runChild()
      else {
        success = true
        val handle = new UnixProcessHandle(pid)(builder)
        UnixProcess(handle, infds, outfds, errfds)
      }
    } finally {
      if (!success) closePipes()
    }
  }

  private def spawnChild(
      builder: ProcessBuilder,
      files: Array[CInt]
  )(implicit z: Zone): GenericProcess = {
    val pidPtr = stackalloc[pid_t]()

    val cmd = builder.command()
    val argv = nullTerminate(cmd)
    val envp = nullTerminate(builder.getEnvironmentAsList())

    // posix_spawn_file_actions_t takes 80 bytes, so do not stackalloc.
    val fileActions = alloc[posix_spawn_file_actions_t]()
    UnixProcess.throwOnErrnum(
      posix_spawn_file_actions_init(fileActions),
      "posix_spawn_file_actions_init"
    )

    // Do early; affects all subsequent file_actions in child.
    if (!builder.isCwd)
      JavalibSpawn.fileActionsAddChdir(
        fileActions,
        toCString(builder.directory().toString)
      )

    var success = false
    val (infds, outfds, errfds) = createPipes(builder)

    try {
      setupSpawnFDS(
        fileActions,
        !infds,
        files(0),
        builder.redirectInput(),
        unistd.STDIN_FILENO
      )

      setupSpawnFDS(
        fileActions,
        !(outfds + 1),
        files(1),
        builder.redirectOutput(),
        unistd.STDOUT_FILENO
      )

      if (builder.redirectErrorStream())
        dup2Spawn(
          fileActions,
          unistd.STDOUT_FILENO,
          unistd.STDERR_FILENO,
          "pipe"
        )
      else
        setupSpawnFDS(
          fileActions,
          !(errfds + 1),
          files(2),
          builder.redirectError(),
          unistd.STDERR_FILENO
        )

      def closeSpawn(fd: CInt): Unit = UnixProcess.throwOnErrnum(
        posix_spawn_file_actions_addclose(fileActions, fd),
        s"posix_spawn_file_actions_addclose fd: $fd"
      )

      def closePipe(pipe: Ptr[CInt]): Unit =
        if (pipe ne null) {
          closeSpawn(!(pipe + 0))
          closeSpawn(!(pipe + 1))
        }

      closePipe(infds)
      closePipe(outfds)
      closePipe(errfds)

      /* This will exec binary executables.
       * Some shells (bash, ???) will also execute scripts with initial
       * shebang (#!).
       */
      @tailrec
      def spawn(exec: String, argv: Ptr[CString], attempt: Int = 0): CInt = {
        // NetBSD resolves the executable before applying the chdir action.
        // Resolve relative candidates against the child's requested directory
        // while preserving the command's original argv[0].
        val executable =
          if (LinktimeInfo.isNetBSD) {
            if (!builder.isCwd && !new File(exec).isAbsolute())
              new File(builder.directory(), exec).getAbsolutePath()
            else exec
          } else exec
        val status = posix_spawn(
          pidPtr,
          toCString(executable),
          fileActions,
          null, // attrp
          argv,
          envp
        )
        if (status == EAGAIN && attempt < 4) {
          // start with 16ms, end with 128ms
          Thread.sleep(2 << (attempt + 4))
          spawn(exec, argv, attempt + 1)
        } else status
      }

      // Like execvp: skip candidates that cannot be executed, report
      // EACCES if any candidate was found but none could be run.
      val execIter = binaryPaths(builder, cmd.get(0))
      var status = ENOENT
      var sawEACCES = false
      var done = false
      while (!done && execIter.hasNext) {
        val candidate = execIter.next()
        status =
          if (isDirectoryIn(builder, candidate)) EACCES
          else spawn(candidate, argv)
        if (status == ENOEXEC) {
          status =
            spawn(shell, nullTerminate(shellFallbackCommand(candidate, cmd)))
          done = true
        } else if (status == EACCES) sawEACCES = true
        else if (!isSkippable(status)) done = true
      }
      if (status != 0 && sawEACCES && isSkippable(status)) status = EACCES

      if (status != 0) throw cannotRun(cmd, status)

      success = true
      val handle = new UnixProcessHandle(!pidPtr)(builder)
      UnixProcess(handle, infds, outfds, errfds)
    } finally {
      if (!success) {
        def closePipe(pipe: Ptr[CInt]): Unit =
          if (pipe ne null) {
            unistd.close(!(pipe + 0))
            unistd.close(!(pipe + 1))
          }
        closePipe(infds)
        closePipe(outfds)
        closePipe(errfds)
      }
      UnixProcess.throwOnErrnum(
        posix_spawn_file_actions_destroy(fileActions),
        "posix_spawn_file_actions_destroy"
      )
    }
  }

  private def isSkippable(errnum: CInt): Boolean =
    errnum == ENOENT || errnum == ENOTDIR || errnum == EACCES

  private def cannotRun(cmd: ju.List[String], errnum: CInt): IOException =
    new IOException(
      "Cannot run program \"" + cmd.get(0) + "\": error=" + errnum + ", " +
        LibcExt.strError(errnum)
    )

  // ENOEXEC fallback like execvp: `sh ./file args...`, args never joined.
  private def shellFallbackCommand(
      file: String,
      cmd: ju.List[String]
  ): ju.List[String] = {
    val res = new ArrayList[String](cmd.size() + 1)
    res.add(shell)
    res.add(if (file.startsWith("/")) file else "./" + file)
    res.addAll(cmd.subList(1, cmd.size()))
    res
  }

  private def nullTerminate(
      list: java.util.List[String]
  )(implicit z: Zone) = {
    // alloc() clears memory. So last entry is a null ptr, matching argv type.
    val res: Ptr[CString] = alloc[CString]((list.size() + 1))
    val li = list.listIterator()
    while (li.hasNext()) {
      !(res + li.nextIndex()) = toCString(li.next())
    }
    res
  }

  /* `parentEnd` (0: read, 1: write) is the end this process keeps. */
  private def createPipe(
      what: String,
      redirect: ProcessBuilder.Redirect,
      parentEnd: Int
  )(implicit
      z: Zone
  ): Ptr[CInt] =
    if (redirect.`type`() != ProcessBuilder.Redirect.Type.PIPE) null
    else {
      val fds = alloc[CInt](2)
      // Close-on-exec keeps children spawned concurrently by other threads
      // from inheriting this pipe; dup2 into the child's std fds clears it.
      if (hasPipe2)
        UnixProcess.throwOnError(
          unistd.pipe2(fds, fcntl.O_CLOEXEC),
          s"Couldn't create $what pipe."
        )
      else {
        UnixProcess.throwOnError(
          unistd.pipe(fds),
          s"Couldn't create $what pipe."
        )
        fcntl.fcntl(fds(0), fcntl.F_SETFD, fcntl.FD_CLOEXEC)
        fcntl.fcntl(fds(1), fcntl.F_SETFD, fcntl.FD_CLOEXEC)
      }
      /* Only the parent's end waits for readiness (UnixPipe*Stream); the
       * child's end stays blocking, as ordinary programs expect.
       */
      val parent = fds(parentEnd)
      val flags = fcntl.fcntl(parent, fcntl.F_GETFL, 0)
      if (flags == -1 ||
          fcntl.fcntl(parent, fcntl.F_SETFL, flags | fcntl.O_NONBLOCK) == -1 ||
          (parentEnd == 1 && !FdIO.noSigpipe(parent))) {
        val err = errno
        unistd.close(fds(0))
        unistd.close(fds(1))
        UnixProcess.throwWith(-1, err, s"Couldn't configure $what pipe.")
      }
      fds
    }

  private def createPipes(
      pb: ProcessBuilder
  )(implicit z: Zone): (Ptr[CInt], Ptr[CInt], Ptr[CInt]) = {
    var infds: Ptr[CInt] = null
    var outfds: Ptr[CInt] = null
    var errfds: Ptr[CInt] = null
    def closeAll(fds: Ptr[CInt]): Unit =
      if (fds != null) { unistd.close(fds(0)); unistd.close(fds(1)) }
    try {
      infds = createPipe("input", pb.redirectInput(), parentEnd = 1)
      outfds = createPipe("output", pb.redirectOutput(), parentEnd = 0)
      if (!pb.redirectErrorStream())
        errfds = createPipe("error", pb.redirectError(), parentEnd = 0)
    } catch {
      case e: Throwable =>
        closeAll(infds)
        closeAll(outfds)
        throw e
    }
    (infds, outfds, errfds)
  }

  private def dup2(
      oldfd: CInt,
      newfd: CInt,
      what: String
  ): Unit = UnixProcess.throwOnErrorRetryEINTR(
    unistd.dup2(oldfd, newfd),
    s"Couldn't duplicate $what file descriptor"
  )

  // -1 unless the redirect is to a file. Close-on-exec, as the pipes are.
  private def openRedirect(
      redirect: ProcessBuilder.Redirect
  )(implicit z: Zone): CInt = {
    def openWith(flags: CInt, what: String): CInt = {
      val file = redirect.file()
      val fd = UnixProcess.throwOnErrorRetryEINTR(
        fcntl.open(
          getFileNameCString(file),
          flags | fcntl.O_CLOEXEC,
          getModeFromOpenFlags(flags)
        ),
        s"Unable to open $what file $file"
      )
      // 0 to 2 are free when the parent runs without a standard stream.
      // The child would replace such a descriptor before using it.
      if (fd > 2) fd
      else
        try
          UnixProcess.throwOnErrorRetryEINTR(
            fcntl.fcntl(fd, fcntl.F_DUPFD_CLOEXEC, 3),
            s"Couldn't duplicate $what file descriptor"
          )
        finally unistd.close(fd)
    }
    import fcntl.{open => _, _}
    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.READ =>
        openWith(O_RDONLY, "read")
      case ProcessBuilder.Redirect.Type.WRITE =>
        openWith(O_CREAT | O_WRONLY | O_TRUNC, "write")
      case ProcessBuilder.Redirect.Type.APPEND =>
        openWith(O_CREAT | O_WRONLY | O_APPEND, "append")
      case _ => -1
    }
  }

  private def setupChildFDS(
      pipeFd: => CInt,
      fileFd: CInt,
      redirect: ProcessBuilder.Redirect,
      procFd: CInt
  ): Unit =
    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.INHERIT =>
      case ProcessBuilder.Redirect.Type.PIPE    =>
        dup2(pipeFd, procFd, "pipe")
      case _ =>
        dup2(fileFd, procFd, "file")
    }

  private def dup2Spawn(
      fileActions: Ptr[posix_spawn_file_actions_t],
      oldfd: CInt,
      newfd: CInt,
      what: String
  ): Unit = UnixProcess.throwOnErrnum(
    posix_spawn_file_actions_adddup2(fileActions, oldfd, newfd),
    s"Could not adddup2 $what file descriptor $newfd"
  )

  private def setupSpawnFDS(
      fileActions: Ptr[posix_spawn_file_actions_t],
      pipeFd: => CInt,
      fileFd: CInt,
      redirect: ProcessBuilder.Redirect,
      procFd: CInt
  ): Unit =
    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.INHERIT =>
      case ProcessBuilder.Redirect.Type.PIPE    =>
        dup2Spawn(fileActions, pipeFd, procFd, "pipe")
      case _ =>
        dup2Spawn(fileActions, fileFd, procFd, "file")
    }

  private def getModeFromOpenFlags(flags: CInt): CUnsignedInt = {
    def defaultCreateMode = 0x1a4 // 0644, no octal literal in Scala
    (if ((flags & fcntl.O_CREAT) == 0) 0 else defaultCreateMode).toUInt
  }

  private def getFileNameCString(f: File)(implicit z: Zone) =
    toCString(f.getAbsolutePath())

  private def inChildDir(builder: ProcessBuilder, path: String): File = {
    val f = new File(path)
    if (builder.isCwd || f.isAbsolute()) f
    else new File(builder.directory(), path)
  }

  /* exec of a directory fails with EACCES, but some setups (fork path,
   * qemu-user) cannot report exec failures to the parent, so check here.
   */
  private def isDirectoryIn(builder: ProcessBuilder, path: String): Boolean =
    inChildDir(builder, path).isDirectory()

  private def isExecutableIn(builder: ProcessBuilder, path: String): Boolean =
    !isDirectoryIn(builder, path) && inChildDir(builder, path).canExecute()

  // Like execvp, skip only candidates that do not exist; other errors
  // are left for the exec attempt to report.
  private def mayExist(builder: ProcessBuilder, path: String)(implicit
      z: Zone
  ): Boolean = {
    val p = toCString(inChildDir(builder, path).getPath())
    unistd.access(p, unistd.F_OK) == 0 || (errno != ENOENT && errno != ENOTDIR)
  }

  /* Executable lookup follows the JVM: a command without '/' is searched in
   * the PATH of this (parent) process, not in the PATH set in the child's
   * environment. Relative PATH entries are resolved against the child's
   * working directory.
   */
  private def binaryPaths(builder: ProcessBuilder, bin: String)(implicit
      z: Zone
  ): Iterator[String] = {
    val candidates =
      if (bin.indexOf('/') >= 0) Iterator(bin)
      else {
        val path = System.getenv("PATH") match {
          case null => "/bin:/usr/bin"
          case p    => p
        }
        path.split(File.pathSeparator, -1).iterator.map { dir =>
          if (dir.isEmpty) bin else new File(dir, bin).getPath()
        }
      }
    candidates.filter(mayExist(builder, _))
  }

}

@extern
@define("__SCALANATIVE_JAVALIB_SPAWN")
private[process] object JavalibSpawn {

  def hasFileActionsAddChdir(): Boolean = extern

  def fileActionsAddChdir(
      actions: Ptr[posix_spawn_file_actions_t],
      newCwd: CString
  ): Unit = extern

}
