package java.nio.file

import java.io._
import java.lang.Iterable
import java.nio.channels.SeekableByteChannel
import java.nio.charset.{Charset, StandardCharsets}
import java.nio.file.StandardCopyOption.{
  ATOMIC_MOVE, COPY_ATTRIBUTES, REPLACE_EXISTING
}
import java.nio.file.attribute.PosixFilePermission._
import java.nio.file.attribute._
import java.nio.file.spi.FileSystemProvider
import java.util.WindowsHelperMethods._
import java.util._
import java.util.concurrent.ThreadLocalRandom
import java.util.function.{BiPredicate, Consumer, Supplier}
import java.util.stream.{Stream, StreamSupport}
import java.{lang => jl}

import scalanative.libc.{errno => _, _}
import scalanative.meta.LinktimeInfo.isWindows
import scalanative.nio.fs.unix.UnixException
import scalanative.nio.fs.{
  ContentTypes, DiscardableOutput, FileHelpers, GenericFileSystemProvider
}
import scalanative.posix.dirent._
import scalanative.posix.direntOps._
import scalanative.posix.errno._
import scalanative.posix.sys.stat
import scalanative.posix.{fcntl, limits, time, unistd}
import scalanative.unsafe._
import scalanative.unsigned._
import scalanative.windows.ErrorHandlingApi._
import scalanative.windows.FileApiExt._
import scalanative.windows.WinBaseApi._
import scalanative.windows.WinBaseApiExt._
import scalanative.windows._
import scalanative.windows.winnt.AccessRights._

object Files {
  private final val emptyPath = Paths.get("", Array.empty)
  private final val defaultFs = FileSystems.getDefault()

  /* Paths of the built-in providers are served by the system call based
   * code of this file, any other path by the provider of its file system.
   * The built-in providers implement their operations with this code, so
   * delegating paths of a separately constructed instance would recurse.
   */
  @inline private def isForeign(path: Path): Boolean =
    (path.getFileSystem() ne defaultFs) &&
      !path.getFileSystem().provider().isInstanceOf[GenericFileSystemProvider]

  @inline private def providerOf(path: Path): FileSystemProvider =
    path.getFileSystem().provider()

  private def foreignExists(path: Path, options: Array[LinkOption]): Boolean =
    try {
      if (options.contains(LinkOption.NOFOLLOW_LINKS))
        providerOf(path)
          .readAttributes(path, classOf[BasicFileAttributes], options)
      else providerOf(path).checkAccess(path, Array.empty)
      true
    } catch { case _: IOException => false }

  // Only a confirmed absence, false when existence cannot be determined
  private def foreignNotExists(
      path: Path,
      options: Array[LinkOption]
  ): Boolean =
    try {
      if (options.contains(LinkOption.NOFOLLOW_LINKS))
        providerOf(path)
          .readAttributes(path, classOf[BasicFileAttributes], options)
      else providerOf(path).checkAccess(path, Array.empty)
      false
    } catch {
      case _: NoSuchFileException => true
      case _: IOException         => false
    }

  private def foreignAccessible(path: Path, mode: AccessMode): Boolean =
    try {
      providerOf(path).checkAccess(path, Array(mode))
      true
    } catch { case _: IOException => false }

  private def foreignCopy(
      in: InputStream,
      target: Path,
      replaceExisting: Boolean
  ): Long = {
    if (replaceExisting) providerOf(target).deleteIfExists(target)
    val out = newOutputStream(
      target,
      Array(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    )
    transferOrDelete(in, out, target)
  }

  /* Copies `in` to `out`, the new file at `target`. A copy which fails is
   * not left there: a provider may otherwise keep what was written as a
   * whole file (an entry of an archive).
   */
  private def transferOrDelete(
      in: InputStream,
      out: OutputStream,
      target: Path
  ): Long = {
    var transferred = false
    try {
      val n = in.transferTo(out)
      transferred = true
      out.close()
      n
    } catch {
      case ex: Throwable =>
        cleanUpAndThrow(ex) {
          out match {
            // Nothing appears at the target, so nothing is deleted by its name
            case d: DiscardableOutput => d.discard()
            case _                    =>
              val closeFailure =
                if (transferred) ex
                else
                  try { out.close(); null }
                  catch { case e: Throwable => e }
              if (closeFailure != null && (closeFailure ne ex))
                ex.addSuppressed(closeFailure)
              // A close which finds another file there has not made the target
              if (!closeFailure.isInstanceOf[FileAlreadyExistsException])
                providerOf(target).deleteIfExists(target)
          }
        }
    }
  }

  // An error of the cleanup must not hide the one it follows
  private[file] def cleanUpAndThrow(
      ex: Throwable
  )(cleanUp: => Unit): Nothing = {
    try cleanUp
    catch { case e: Throwable => if (e ne ex) ex.addSuppressed(e) }
    throw ex
  }

  private def closing[T](resource: Closeable)(body: => T): T = {
    val result =
      try body
      catch { case ex: Throwable => cleanUpAndThrow(ex)(resource.close()) }
    resource.close()
    result
  }

  private def requireEmpty(dir: Path): Unit = requireEmpty(dir, reported = dir)

  private def requireEmpty(dir: Path, reported: Path): Unit = {
    val entries = newDirectoryStream(dir)
    closing(entries) {
      if (entries.iterator().hasNext())
        throw new DirectoryNotEmptyException(reported.toString)
    }
  }

  /* Copy between file systems of two providers: neither of them knows the
   * other, so only what the public API offers can be used.
   */
  private def copyAcrossProviders(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit = {
    var replaceExisting = false
    var copyAttributes = false
    var followLinks = true
    options.foreach {
      case REPLACE_EXISTING          => replaceExisting = true
      case COPY_ATTRIBUTES           => copyAttributes = true
      case LinkOption.NOFOLLOW_LINKS => followLinks = false
      case null                      => throw new NullPointerException()
      case option                    =>
        throw new UnsupportedOperationException(
          s"'$option' is not a recognized copy option"
        )
    }
    val linkOptions =
      if (followLinks) Array.empty[LinkOption]
      else Array(LinkOption.NOFOLLOW_LINKS)
    val attrs =
      readAttributes(source, classOf[BasicFileAttributes], linkOptions)
    if (attrs.isSymbolicLink())
      throw new IOException("Copying of symbolic links not supported")

    /* Paths of two providers may name the same file, which isSameFile cannot
     * tell. The source is opened before the target is replaced, so deleting
     * the target either fails or leaves the open source readable.
     */
    def replaceTarget(): Unit =
      if (replaceExisting) deleteIfExists(target)
      else if (exists(target, Array.empty))
        throw new FileAlreadyExistsException(target.toString)

    var created = false
    def copyTo(path: Path): Unit = {
      if (attrs.isDirectory()) {
        if (path eq target) replaceTarget()
        createDirectory(path, Array.empty)
        created = true
      } else {
        val in = newInputStream(source, Array.empty)
        closing(in) {
          if (path eq target) replaceTarget()
          // A file that appeared after the check is not replaced
          foreignCopy(in, path, replaceExisting = false)
          created = true
        }
      }

      if (copyAttributes) {
        val view = getFileAttributeView(
          path,
          classOf[BasicFileAttributeView],
          Array.empty
        )
        try
          view.setTimes(
            attrs.lastModifiedTime(),
            attrs.lastAccessTime(),
            attrs.creationTime()
          )
        catch {
          case ex: Throwable => cleanUpAndThrow(ex)(delete(path))
        }
      }
    }

    if (replaceExisting && !isForeign(target) &&
        exists(target, Array(LinkOption.NOFOLLOW_LINKS))) {
      // The target is replaced only once the whole copy is next to it
      requireReplaceable(target, reported = target)
      val copy = unusedSibling(target)
      try {
        copyTo(copy)
        replaceByMove(copy, target)
      } catch {
        case ex: Throwable =>
          val failure = ex match {
            case ex: AccessDeniedException if ex.getFile() == copy.toString =>
              new AccessDeniedException(target.toString)
            case _ => ex
          }
          cleanUpAndThrow(failure)(if (created) deleteIfExists(copy): Unit)
      }
    } else copyTo(target)
  }

  private def replaceByMove(copy: Path, target: Path): Unit = {
    // moveImpl has already moved a directory aside
    val retry =
      if (isWindows) Zone.acquire { implicit z =>
        !isDirectoryEntry(toWindowsPath(target.toAbsolutePath().toString))
      }
      else false
    try moveImpl(copy, target, replaceExisting = true, atomicMove = false)
    catch {
      // An open file is not replaced on Windows, but can be moved and deleted
      case _: AccessDeniedException if retry =>
        replacing(copy, target) {
          moveImpl(copy, target, replaceExisting = false, atomicMove = false)
        }
    }
  }

  private def checkMoveOptions(
      options: Array[CopyOption],
      betweenProviders: Boolean
  ): Unit = options.foreach {
    case REPLACE_EXISTING | ATOMIC_MOVE | LinkOption.NOFOLLOW_LINKS => ()
    case COPY_ATTRIBUTES if betweenProviders                        => ()
    case null   => throw new NullPointerException()
    case option =>
      throw new UnsupportedOperationException(
        s"'$option' is not a recognized move option"
      )
  }

  private def moveAcrossProviders(
      source: Path,
      target: Path,
      options: Array[CopyOption]
  ): Unit = {
    // Reported first, whatever the other options are
    if (options.contains(ATOMIC_MOVE))
      throw new AtomicMoveNotSupportedException(
        source.toString,
        target.toString,
        "Atomic move between providers is not supported"
      )
    checkMoveOptions(options, betweenProviders = true)
    val copyOptions =
      Array[CopyOption](COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS) ++
        options.filter(_ == REPLACE_EXISTING)
    /* A source which cannot be deleted afterwards is refused before the
     * target changes: one of a read-only file store, a directory with
     * entries.
     */
    if (source.toAbsolutePath().normalize().getFileName() == null)
      throw new FileSystemException(
        source.toString,
        null,
        "a root can not be moved"
      )
    val readOnlySource =
      try getFileStore(source).isReadOnly()
      catch { case _: UnsupportedOperationException | _: IOException => false }
    if (readOnlySource) throw new ReadOnlyFileSystemException()
    val attrs = readAttributes(
      source,
      classOf[BasicFileAttributes],
      Array(LinkOption.NOFOLLOW_LINKS)
    )
    if (isJunction(attrs)) {
      // Moved as an empty directory. Like the JVM, refuse a dangling one.
      if (!exists(source, Array.empty))
        throw new AccessDeniedException(source.toString)
    } else if (attrs.isDirectory()) requireEmpty(source)
    copyAcrossProviders(source, target, copyOptions)
    // Paths of two providers may name the same file, now the moved one
    if (!sameFileKey(source, target, Array(LinkOption.NOFOLLOW_LINKS)))
      delete(source)
  }

  // Like the JDK, a junction is reported as both a directory and other
  private[file] def isJunction(attrs: BasicFileAttributes): Boolean =
    attrs.isDirectory() && attrs.isOther()

  private def fileKey(path: Path, options: Array[LinkOption]): Object =
    readAttributes(path, classOf[BasicFileAttributes], options).fileKey()

  private def sameFileKey(
      path: Path,
      path2: Path,
      options: Array[LinkOption]
  ): Boolean = {
    val key = fileKey(path, options)
    val key2 = fileKey(path2, options)
    key != null && key == key2
  }

  private def foreignList(dir: Path): Stream[Path] = {
    val dirStream = newDirectoryStream(dir)
    try {
      val it = dirStream.iterator()
      // Errors after the stream is returned are unchecked, as for posixList
      val unchecked = new Iterator[Path] {
        def hasNext(): Boolean =
          try it.hasNext()
          catch {
            case ex: DirectoryIteratorException =>
              throw new UncheckedIOException(ex.getCause())
          }
        def next(): Path =
          try it.next()
          catch {
            case ex: DirectoryIteratorException =>
              throw new UncheckedIOException(ex.getCause())
          }
      }
      val spliterator = Spliterators.spliteratorUnknownSize[Path](
        unchecked,
        Spliterator.DISTINCT
      )
      StreamSupport
        .stream(spliterator, false)
        .onClose(() => dirStream.close())
    } catch {
      case ex: Throwable =>
        dirStream.close()
        throw ex
    }
  }

  private def foreignReadAllBytes(path: Path): Array[Byte] = {
    val in = newInputStream(path, Array.empty)
    try in.readAllBytes()
    finally in.close()
  }

  def getFileStore(path: Path): FileStore =
    path.getFileSystem().provider().getFileStore(path)

  @throws[IOException]
  def probeContentType(path: Path): String = ContentTypes.probe(path)

  def copy(in: InputStream, target: Path, options: Array[CopyOption]): Long = {
    val replaceExisting =
      if (options.isEmpty) false
      else if (options.length == 1 && options(0) == REPLACE_EXISTING)
        true
      else throw new UnsupportedOperationException()

    if (isForeign(target)) return foreignCopy(in, target, replaceExisting)

    val noFollowOpts = Array(LinkOption.NOFOLLOW_LINKS)

    val out = {
      if (Files.exists(target, noFollowOpts)) {
        if (!replaceExisting)
          throw new FileAlreadyExistsException(
            target.toAbsolutePath().toString()
          )
        /* Deleting and recreating a file in order to replace it is expensive
         * but also more certain than adjusting permissions when umask
         * is unknowable.
         */
        Files.delete(target)
      }

      Files.newOutputStream(target, Array.empty)
    }

    try {
      val copyResult = in.transferTo(out)
      if (isWindows) {
        // This block is unnecessary on unix. Is this really necessary on
        // Windows?
        // Make sure that created file has correct permissions
        val targetFile = target.toFile()
        val targetExists = targetFile.exists()

        if (!targetExists) {
          targetFile.setReadable(true, ownerOnly = false)
          targetFile.setWritable(true, ownerOnly = true)
        }
      }
      copyResult
    } finally out.close()
  }

  def copy(source: Path, out: OutputStream): Long = {
    val in = newInputStream(source, Array.empty)
    try {
      in.transferTo(out)
    } finally in.close()
  }

  // Precondition: the caller has deleted an existing target
  private def unixCopyFile(
      source: Path,
      target: Path,
      permissions: Set[PosixFilePermission]
  )(onCopied: CInt => Unit): Unit = {
    if (isWindows)
      throw new IOException("Unix specific method; should never get here")
    else
      Zone.acquire { implicit z =>

        /* Requirement:
         *
         *   Files.copy(Path, Path, Options) on the JVM ensures that, on
         *   success, the PosixPermissions of the source, limited by the
         *   process umask, have been copied to the target.
         *   This is similar to bash & zsh behavior.
         *
         *   Using the usual 022 umask, copying a source file with permissions
         *   r-xrwxrwx results in a target file with permissions
         *   r-xr-xr-x.
         */

        /* Design Notes:
         *
         *   - Use POSIX I/O to handle the corner case where a file exists but
         *     the user does not have write access: r--x------ & kin.
         *
         *     JVM handles this case, Scala Native must also.
         *
         *     Most of Scala Native javalib Files.scala, File_Helpers.scala,
         *     java.nio.*, and java.io.* use a non-atomic sequence of steps:
         *     create the file, then set indicated attributes. Any subsequent
         *     write to the file fails because the file permissions have been
         *     set user no-write.
         *
         *     POSIX fcntl.open() is defined so that it can open and create
         *     a new file for write if the indicated directory permissions
         *     allow. Code can use the fd returned to write to the file as long
         *     as that fd is open. The mode argument to open() is applied
         *     only to future accesses.
         *
         *   - This method is optimized for success paths. That is
         *     condition checking is delegated to the operating system
         *     under the expectation that in most cases the operation will
         *     succeed.
         *
         *   - An existing target is deleted first, as on the JVM. This
         *     leaves a pretty wide window for misadventure, particularly
         *     if more than one thread or process is accessing the file.
         *
         *     Many contemporary applications create a temporary intermediate
         *     file, copy the source contents to the temporary,
         *     set permissions on the temporary, and then, finally, if the
         *     replace conditions still hold, rename the temporary to the
         *     provided target path. A second application will never
         *     see an incompletely copied target file.
         *
         *     The major difficulty with that approach is reliably creating
         *     a file with a temporary name. The obvious library calls
         *     each have their own drawbacks. A "create-until-success" loop
         *     also has its own pain points: more than an afternoon's work.
         *
         *     Oh, give me a good ship, a fair wind, and a few clever
         *     secondary school students!
         */

        def permissionsToUnixModeType(
            perms: Set[PosixFilePermission]
        ): UInt = {
          var mode = 0.toUInt

          if (perms.contains(OWNER_READ))
            mode |= stat.S_IRUSR

          if (perms.contains(OWNER_WRITE))
            mode |= stat.S_IWUSR

          if (perms.contains(OWNER_EXECUTE))
            mode |= stat.S_IXUSR

          if (perms.contains(GROUP_READ))
            mode |= stat.S_IRGRP

          if (perms.contains(GROUP_WRITE))
            mode |= stat.S_IWGRP

          if (perms.contains(GROUP_EXECUTE))
            mode |= stat.S_IXGRP

          if (perms.contains(OTHERS_READ))
            mode |= stat.S_IROTH

          if (perms.contains(OTHERS_WRITE))
            mode |= stat.S_IWOTH

          if (perms.contains(OTHERS_EXECUTE))
            mode |= stat.S_IXOTH

          mode
        }

        def transferTo(inFd: Int, outFd: Int): Unit = {
          /* If measurement and/or experience shows this method to be a
           * performance bottleneck, a future Evolution could explore
           * calling methods operating systems have developed just for this
           * purpose. Linux has 'copy_file_range()' while macOS has
           * 'copyfile()'. The picture on FreeBSD is more complicated.
           */

          val limit = 8192 // a guess of appropriate size, 2 * usual page size
          val buffer = new Array[Byte](limit).at(0)

          var doneRead = false

          while (!doneRead) {
            val nRead = unistd.read(inFd, buffer, limit.toCSize)

            if (nRead < 0) {
              val msg = LibcExt.strError()
              throw new IOException(
                s"error reading copy source file: ${msg}"
              )
            } else if (nRead == 0) {
              doneRead = true // EOF
            } else {
              // Be robust to partial writes.
              var nRemaining = nRead
              while (nRemaining > 0) {
                val nWritten = unistd.write(
                  outFd,
                  buffer + (nRead - nRemaining),
                  nRemaining.toCSize
                )
                if (nWritten < 0) {
                  val msg = LibcExt.strError()
                  throw new IOException(
                    s"error writing copy target file: ${msg}"
                  )
                }
                nRemaining -= nWritten
              }
            }
          }
        }

        val absSource = source.toAbsolutePath().toString()
        val cSource = toCString(absSource)

        val absTarget = target.toAbsolutePath().toString()
        val cTarget = toCString(absTarget)

        val cPerms = permissionsToUnixModeType(permissions)

        errno = 0

        val inFd = fcntl.open(cSource, fcntl.O_RDONLY, 0.toUInt)
        if (inFd == -1) throw UnixException(source.toString, errno)

        try {
          val outFd = fcntl.open(
            cTarget,
            fcntl.O_WRONLY | fcntl.O_CREAT | fcntl.O_EXCL,
            cPerms
          )
          if (outFd == -1) throw UnixException(target.toString, errno)

          try {
            transferTo(inFd, outFd)
            onCopied(outFd)
          } catch {
            case ex: Throwable =>
              unistd.close(outFd)
              unistd.unlink(cTarget) // leave no garbage
              throw ex
          }

          /* A delayed write error may be reported only here. Never retry, the
           * descriptor may be closed already. EINTR is a failure as well: it
           * is not known if everything was written.
           */
          if (unistd.close(outFd) != 0) {
            val err = errno
            unistd.unlink(cTarget)
            throw UnixException(target.toString, err)
          }
        } finally unistd.close(inFd)
      }
  }

  // Copies also the alternate data streams, the user-defined attributes
  private def windowsCopyFile(source: Path, target: Path): Unit =
    Zone.acquire { implicit z =>
      val copied = CopyFileExW(
        toWindowsPath(source.toAbsolutePath().toString),
        toWindowsPath(target.toAbsolutePath().toString),
        progressRoutine = null,
        data = null,
        cancel = null,
        flags = COPY_FILE_FAIL_IF_EXISTS
      )
      if (!copied)
        throw WindowsException.onPaths(
          source.toString,
          target.toString,
          GetLastError()
        )
    }

  def copy(source: Path, target: Path, options: Array[CopyOption]): Path = {
    if (isForeign(source) || isForeign(target)) {
      val provider = providerOf(source)
      if (provider eq providerOf(target)) provider.copy(source, target, options)
      else copyAcrossProviders(source, target, options)
      return target
    }

    val linkOpts = Array(LinkOption.NOFOLLOW_LINKS)
    val attrsCls =
      if (isWindows) classOf[DosFileAttributes]
      else classOf[PosixFileAttributes]

    val sourceOpts =
      if (options.contains(LinkOption.NOFOLLOW_LINKS)) linkOpts
      else Array.empty[LinkOption]

    val attrs = Files.readAttributes(source, attrsCls, sourceOpts)
    if (exists(target, linkOpts)) {
      val sourceKey = attrs.fileKey()
      if (sourceKey != null && sourceKey == fileKey(target, linkOpts))
        return target
      if (!options.contains(REPLACE_EXISTING))
        throw new FileAlreadyExistsException(target.toString)
      val isFile = !attrs.isDirectory() && !attrs.isSymbolicLink()
      if (isFile && !isReadable(source))
        throw new AccessDeniedException(source.toString)
      // Like the JVM, also when it is a link the source goes through
      Files.delete(target)
    }

    if (attrs.isSymbolicLink()) {
      createSymbolicLink(target, readSymbolicLink(source), Array.empty)
    } else if (attrs.isDirectory()) {
      createDirectory(target, Array.empty)
    } else if (!isWindows) {
      // Scala Native Issue #4382
      // Devos, ensure preconditions described at top of method endure.
      unixCopyFile(
        source,
        target,
        attrs.asInstanceOf[PosixFileAttributes].permissions()
      )(_ => ())
    } else windowsCopyFile(source, target)

    /* Bug Alert! The following block appears to not copy Access Control Lists.
     * See Scala Native Issue #4381.
     */
    if (options.contains(COPY_ATTRIBUTES)) {
      val attrViewCls =
        if (isWindows) classOf[DosFileAttributeView]
        else classOf[PosixFileAttributeView]
      val newAttrView = getFileAttributeView(target, attrViewCls, linkOpts)

      (attrs, newAttrView) match {
        case (
              attrs: PosixFileAttributes,
              newAttrView: PosixFileAttributeView
            ) =>
          newAttrView.setGroup(attrs.group())
          newAttrView.setOwner(attrs.owner())
          newAttrView.setPermissions(attrs.permissions())
        case (attrs: DosFileAttributes, newAttrView: DosFileAttributeView) =>
          newAttrView.setArchive(attrs.isArchive())
          if (!attrs.isRegularFile()) { // else kept by windowsCopyFile
            newAttrView.setHidden(attrs.isHidden())
            newAttrView.setReadOnly(attrs.isReadOnly())
            newAttrView.setSystem(attrs.isSystem())
          }
        case _ => ??? // ignore
      }
      newAttrView.setTimes(
        attrs.lastModifiedTime(),
        attrs.lastAccessTime(),
        attrs.creationTime()
      )
    }
    target
  }

  def createDirectories(dir: Path, attrs: Array[FileAttribute[_]]): Path = {
    def create(path: Path): Unit =
      try createDirectory(path, attrs): Unit
      catch {
        case _: FileAlreadyExistsException if isDirectory(path, Array.empty) =>
          ()
      }

    if (!isForeign(dir)) {
      // An existing directory does not excuse unsupported attributes
      creationMode(attrs, default = 0): Unit
      if (isDirectory(dir, Array.empty)) return dir
    }

    // Asked first: the parents may be inaccessible or not exist
    try {
      create(dir)
      return dir
    } catch {
      case ex: FileAlreadyExistsException => throw ex
      case _: IOException                 => ()
    }

    def isMissing(path: Path): Boolean =
      try {
        providerOf(path).checkAccess(path, Array.empty)
        false
      } catch { case _: NoSuchFileException => true }

    val target = dir.toAbsolutePath()
    var parent = target.getParent()
    while (parent != null && isMissing(parent)) parent = parent.getParent()
    if (parent == null)
      throw new FileSystemException(
        dir.toString,
        null,
        "Unable to determine if root directory exists"
      )
    val names = parent.relativize(target).iterator()
    while (names.hasNext()) {
      parent = parent.resolve(names.next())
      create(parent)
    }
    dir
  }

  def createDirectory(dir: Path, attrs: Array[FileAttribute[_]]): Path = {
    if (isForeign(dir)) {
      providerOf(dir).createDirectory(dir, attrs)
      return dir
    }

    val mode = creationMode(attrs, default = 0x1ff) // 0777
    if (exists(dir, Array.empty))
      throw new FileAlreadyExistsException(dir.toString)
    else
      tryMkdir(dir, mode) match {
        case None =>
          dir
        case Some(_) if exists(dir, Array.empty) =>
          throw new FileAlreadyExistsException(dir.toString)
        case Some(failure) =>
          throw failure
      }
  }

  // File.mkdir does not keep errno: Zone cleanup can clear it. Make the
  // directory here and turn the syscall's own error into an IOException
  // that names the path.
  private def tryMkdir(dir: Path, mode: Int): Option[IOException] =
    Zone.acquire { implicit z =>
      val file = dir.toFile()
      if (isWindows) {
        val created = FileApi.CreateDirectoryW(
          toWindowsPath(file.getAbsolutePath()),
          securityAttributes = null
        )
        if (created) None
        else
          Some(
            WindowsException.onPathWithLastEror(
              dir.toString,
              GetLastError()
            )
          )
      } else {
        if (stat.mkdir(toCString(file.getPath()), mode.toUInt) == 0) None
        else Some(UnixException(dir.toString, errno))
      }
    }

  def createFile(path: Path, attrs: Array[FileAttribute[_]]): Path = {
    // createNewFileExclusive follows dangling links on Windows
    val useChannel = if (isWindows) true else isForeign(path)
    if (useChannel) {
      val options = new HashSet[OpenOption]()
      options.add(StandardOpenOption.CREATE_NEW)
      options.add(StandardOpenOption.WRITE)
      newByteChannel(path, options, attrs).close()
      return path
    }

    val mode = creationMode(attrs, default = 0x1b6) // 0666
    if (!FileHelpers.createNewFileExclusive(path.toString, mode))
      throw new FileAlreadyExistsException(path.toString)
    path
  }

  /* The mode a file is created with, from its initial attributes; the
   * process umask still applies. Only POSIX permissions can be set
   * atomically at creation, any other attribute is rejected up front.
   */
  private[java] def creationMode(
      attrs: Array[FileAttribute[_]],
      default: Int
  ): Int = {
    var mode = default
    var i = 0
    while (i < attrs.length) {
      val attr = attrs(i)
      val name = attr.name()
      val isPermissions =
        if (isWindows) false
        else name == "posix:permissions" || name == "unix:permissions"
      if (isPermissions)
        mode = permissionsToMode(attr.value().asInstanceOf[Set[_]])
      else
        throw new UnsupportedOperationException(
          s"'$name' not supported as initial attribute"
        )
      i += 1
    }
    mode
  }

  private def permissionsToMode(perms: Set[_]): Int = {
    var mode = 0
    val it = perms.iterator()
    while (it.hasNext()) {
      val perm = it.next().asInstanceOf[PosixFilePermission]
      if (perm == null) throw new NullPointerException()
      mode |= 0x100 >> perm.ordinal() // OWNER_READ is 0400
    }
    mode
  }

  def createLink(link: Path, existing: Path): Path =
    if (isForeign(link)) {
      providerOf(link).createLink(link, existing)
      link
    } else if (isForeign(existing)) throw new ProviderMismatchException()
    else defaultCreateLink(link, existing)

  private def defaultCreateLink(link: Path, existing: Path): Path =
    Zone.acquire { implicit z =>
      if (isWindows) {
        val created = CreateHardLinkW(
          toWindowsPath(link.toString),
          toWindowsPath(existing.toString),
          securityAttributes = null
        )
        if (created) link
        else
          throw WindowsException.onPaths(
            link.toString,
            existing.toString,
            GetLastError()
          )

      } else {
        val rtn = unistd.link(
          toCString(existing.toString()),
          toCString(link.toString())
        )

        if (rtn == 0) {
          link
        } else {
          val e = errno
          if (e == EEXIST)
            throw new FileAlreadyExistsException(link.toString)
          else if (e == ENOENT)
            throw new NoSuchFileException(
              link.toString,
              existing.toString,
              null
            )
          else
            throw new IOException(LibcExt.strError(e))
        }

      }
    }

  def createSymbolicLink(
      link: Path,
      target: Path,
      attrs: Array[FileAttribute[_]]
  ): Path = {
    if (isForeign(link)) {
      providerOf(link).createSymbolicLink(link, target, attrs)
      return link
    } else if (isForeign(target)) throw new ProviderMismatchException()

    def tryCreateLink() = Zone.acquire { implicit z =>
      if (isWindows) {
        import WinBaseApiExt._
        val targetFilename =
          if (target.isAbsolute()) toWindowsPath(target.toString())
          else toCWideStringUTF16LE(target.toString())
        val linkFilename = toWindowsPath(link.toString())
        val resolvedTarget =
          if (target.isAbsolute()) target
          else link.toAbsolutePath().getParent().resolve(target)
        val flags =
          if (isDirectory(resolvedTarget, Array.empty))
            SYMBOLIC_LINK_FLAG_DIRECTORY
          else SYMBOLIC_LINK_FLAG_FILE
        def create(f: DWord) = CreateSymbolicLinkW(
          symlinkFileName = linkFilename,
          targetFileName = targetFilename,
          flags = f
        )
        if (!create(flags)) {
          val err = GetLastError()
          // Without admin privileges only Developer Mode allows symlinks
          if (err != ErrorCodes.ERROR_PRIVILEGE_NOT_HELD)
            throw WindowsException.onPathWithLastEror(link.toString, err)
          if (!create(flags | SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE))
            throw WindowsException.onPath(link.toString)
        }
      } else {
        val targetFilename = toCString(target.toString())
        val linkFilename = toCString(link.toString())
        if (unistd.symlink(targetFilename, linkFilename) != 0)
          throw UnixException(link.toString, errno)
      }
    }

    if (attrs.length > 0) {
      throw new UnsupportedOperationException(
        "Initial file attributes not supported when creating symbolic link"
      )
    } else if (exists(link, Array(LinkOption.NOFOLLOW_LINKS))) {
      throw new FileAlreadyExistsException(link.toString)
    } else {
      tryCreateLink()
      link
    }
  }

  private def createTempDirectoryImpl(
      dir: Path,
      prefix: String,
      attrs: Array[FileAttribute[_]]
  ): Path = {
    checkTempNamePart(prefix)
    val mode = creationMode(attrs, default = 0x1c0) // 0700
    createTempPath(dir.toString, prefix, "") { path =>
      tryMkdir(Path.of(path, Array.empty), mode) match {
        case None                                => true
        case Some(_: FileAlreadyExistsException) => false
        case Some(e)                             => throw e
      }
    }
  }

  def createTempDirectory(
      dir: Path,
      prefix: String,
      attrs: Array[FileAttribute[_]]
  ): Path =
    createTempDirectoryImpl(dir, prefix, attrs)

  def createTempDirectory(
      prefix: String,
      attrs: Array[FileAttribute[_]]
  ): Path = {
    val dirPath = Path.of(FileHelpers.tempDir, Array.empty)
    createTempDirectoryImpl(dirPath, prefix, attrs)
  }

  private def createTempFile(
      dir: File,
      prefix: String,
      suffix: String,
      attrs: Array[FileAttribute[_]]
  ): Path = {
    checkTempNamePart(prefix)
    checkTempNamePart(suffix)
    val mode = creationMode(attrs, default = 0x180) // 0600
    val dirName = if (dir == null) FileHelpers.tempDir else dir.toString
    val sfx = if (suffix == null) ".tmp" else suffix
    createTempPath(dirName, prefix, sfx)(
      FileHelpers.createNewFileExclusive(_, mode)
    )
  }

  private def checkTempNamePart(part: String): Unit =
    if (part != null) {
      val hasSeparator =
        if (isWindows) part.indexOf('/') >= 0 || part.indexOf('\\') >= 0
        else part.indexOf('/') >= 0
      if (hasSeparator)
        throw new IllegalArgumentException("Invalid prefix or suffix")
    }

  /* Picks fresh names in dir until create makes one; create returns false
   * when the name is already taken.
   */
  private def createTempPath(dir: String, prefix: String, suffix: String)(
      create: String => Boolean
  ): Path = {
    val p = if (prefix == null) "" else prefix
    var result: Path = null
    var attempts = 0
    while (result == null) {
      if (attempts == 100)
        throw new IOException(s"Unable to create a temporary file in '$dir'")
      attempts += 1
      val id = ThreadLocalRandom.current().nextLong() & jl.Long.MAX_VALUE
      val candidate = Path.of(dir, Array(s"$p$id$suffix"))
      if (create(candidate.toString)) result = candidate
    }
    result
  }

  def createTempFile(
      dir: Path,
      prefix: String,
      suffix: String,
      attrs: Array[FileAttribute[_]]
  ): Path =
    createTempFile(dir.toFile(), prefix, suffix, attrs)

  def createTempFile(
      prefix: String,
      suffix: String,
      attrs: Array[FileAttribute[_]]
  ): Path =
    createTempFile(null: File, prefix, suffix, attrs)

  // Also true for junctions and symbolic links to directories
  private[java] def isDirectoryEntry(winPath: CWString): Boolean = {
    val attrs = FileApi.GetFileAttributesW(winPath)
    attrs != FileApiExt.INVALID_FILE_ATTRIBUTES &&
      (attrs & FileApiExt.FILE_ATTRIBUTE_DIRECTORY) != 0.toUInt
  }

  private def windowsDeletePath(path: Path): Unit = Zone.acquire { implicit z =>
    val winPath = toWindowsPath(path.toAbsolutePath().toString)
    val deleted =
      if (isDirectoryEntry(winPath)) FileApi.RemoveDirectoryW(winPath)
      else FileApi.DeleteFileW(winPath)
    if (!deleted) throw WindowsException.onPath(path.toString)
  }

  private def unixDeletePath(path: Path): Unit = Zone.acquire { implicit z =>
    val ps = path.toString
    if (stdio.remove(toCString(ps)) == -1) {
      // For historical reasons, some systems report ENOTEMPTY as EEXIST
      val fixedErrno = if (errno == EEXIST) ENOTEMPTY else errno
      throw PosixException(ps, fixedErrno)
    }
  }

  def delete(path: Path): Unit = {
    if (isForeign(path)) {
      providerOf(path).delete(path)
    } else if (!exists(path, Array(LinkOption.NOFOLLOW_LINKS))) {
      throw new NoSuchFileException(path.toString)
    } else if (isWindows) {
      windowsDeletePath(path)
    } else {
      unixDeletePath(path) // give more information on unanticipated failure
    }
  }

  def deleteIfExists(path: Path): Boolean =
    if (isForeign(path)) providerOf(path).deleteIfExists(path)
    else
      try {
        delete(path); true
      } catch { case _: NoSuchFileException => false }

  def exists(path: Path, options: Array[LinkOption]): Boolean = {
    if (isForeign(path)) return foreignExists(path, options)

    def fileExists = path.toFile().exists()
    def noFollowLinks = options.contains(LinkOption.NOFOLLOW_LINKS)

    // A dangling junction exists too, but is not a symbolic link
    def linkExists =
      if (isWindows) foreignExists(path, options)
      else isSymbolicLink(path)

    fileExists || (noFollowLinks && linkExists)
  }

  def find(
      start: Path,
      maxDepth: Int,
      matcher: BiPredicate[Path, BasicFileAttributes],
      options: Array[FileVisitOption]
  ): Stream[Path] = {
    Objects.requireNonNull(start, "start is null")
    if (maxDepth < 0)
      throw new IllegalArgumentException("'maxDepth' is negative")
    Objects.requireNonNull(matcher, "matcher is null")

    val followLinks = options.contains(FileVisitOption.FOLLOW_LINKS)

    FileTreeWalker(start, maxDepth, followLinks, matcher).stream()
  }

  def getAttribute(
      path: Path,
      attribute: String,
      options: Array[LinkOption]
  ): Object = {
    val attrName = splitAttribute(attribute)._2
    if (attrName == "*" || attrName.indexOf(',') >= 0)
      throw new IllegalArgumentException(
        s"'$attribute' does not name a single attribute"
      )
    readAttributes(path, attribute, options).get(attrName)
  }

  private def splitAttribute(attribute: String): (String, String) = {
    val sepIndex = attribute.indexOf(':')
    if (sepIndex == -1) ("basic", attribute)
    else (attribute.substring(0, sepIndex), attribute.substring(sepIndex + 1))
  }

  // One class can implement several views
  private def belongsToView(viewName: String, name: String): Boolean =
    viewName match {
      case "basic" => basicAttributeNames.contains(name)
      case "owner" => name == "owner"
      case _       => true
    }

  private def viewByName(
      path: Path,
      name: String,
      options: Array[LinkOption]
  ): FileAttributeView = {
    if (!viewNamesToClasses.containsKey(name))
      throw new UnsupportedOperationException(s"View '$name' not available")
    requireView(path, viewNamesToClasses.get(name), options)
  }

  private def requireView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: Array[LinkOption]
  ): V = {
    val view = getFileAttributeView(path, tpe, options)
    if (view == null) throw new UnsupportedOperationException()
    view
  }

  def getFileAttributeView[V <: FileAttributeView](
      path: Path,
      tpe: Class[V],
      options: Array[LinkOption]
  ): V =
    path.getFileSystem().provider().getFileAttributeView(path, tpe, options)

  def getLastModifiedTime(path: Path, options: Array[LinkOption]): FileTime = {
    if (isForeign(path))
      return readAttributes(path, classOf[BasicFileAttributes], options)
        .lastModifiedTime()

    val attributes =
      getFileAttributeView(path, classOf[BasicFileAttributeView], options)
        .readAttributes()
    attributes.lastModifiedTime()
  }

  def getOwner(path: Path, options: Array[LinkOption]): UserPrincipal = {
    requireView(path, classOf[FileOwnerAttributeView], options).getOwner()
  }

  def getPosixFilePermissions(
      path: Path,
      options: Array[LinkOption]
  ): Set[PosixFilePermission] =
    getAttribute(path, "posix:permissions", options)
      .asInstanceOf[Set[PosixFilePermission]]

  private final val ProbeDirectory = 0
  private final val ProbeRegular = 1
  private final val ProbeSymlink = 2

  private def probeFileType(
      path: Path,
      options: Array[LinkOption],
      fileType: Int
  )(fallback: => Boolean): Boolean = {
    if (isWindows) fallback
    else if (isForeign(path)) fallback
    else
      Zone.acquire { implicit z =>
        import scala.scalanative.posix.sys.statOps.statOps
        val buf = alloc[stat.stat]()
        val cpath = toCString(path.toString)
        val err =
          if (options.contains(LinkOption.NOFOLLOW_LINKS))
            stat.lstat(cpath, buf)
          else stat.stat(cpath, buf)
        err == 0 && {
          val mode = buf.st_mode
          fileType match {
            case ProbeDirectory => stat.S_ISDIR(mode) == 1
            case ProbeRegular   => stat.S_ISREG(mode) == 1
            case _              => stat.S_ISLNK(mode) == 1
          }
        }
      }
  }

  def isDirectory(path: Path, options: Array[LinkOption]): Boolean =
    probeFileType(path, options, ProbeDirectory) {
      try {
        val attrs = readAttributes(path, classOf[BasicFileAttributes], options)
        attrs != null && attrs.isDirectory()
      } catch { case _: IOException => false }
    }

  def isExecutable(path: Path): Boolean =
    if (isForeign(path)) foreignAccessible(path, AccessMode.EXECUTE)
    else path.toFile().isExecutable()

  def isHidden(path: Path): Boolean =
    if (isForeign(path)) providerOf(path).isHidden(path)
    else path.toFile().isHidden()

  def isReadable(path: Path): Boolean =
    if (isForeign(path)) foreignAccessible(path, AccessMode.READ)
    else path.toFile().isReadable()

  def isRegularFile(path: Path, options: Array[LinkOption]): Boolean =
    probeFileType(path, options, ProbeRegular) {
      try {
        val attrs = readAttributes(path, classOf[BasicFileAttributes], options)
        attrs != null && attrs.isRegularFile()
      } catch { case _: IOException => false }
    }

  def isSameFile(path: Path, path2: Path): Boolean =
    if (isForeign(path)) providerOf(path).isSameFile(path, path2)
    else if (path == path2) true
    else if (isForeign(path2)) false
    else
      // As in JDK 27, a missing file differs from every other path
      try sameFileKey(path, path2, Array.empty)
      catch { case _: NoSuchFileException | _: NotDirectoryException => false }

  def isSymbolicLink(path: Path): Boolean = {
    val noFollow = Array(LinkOption.NOFOLLOW_LINKS)
    probeFileType(path, noFollow, ProbeSymlink) {
      try {
        val attrs =
          readAttributes(path, classOf[BasicFileAttributes], noFollow)
        attrs != null && attrs.isSymbolicLink()
      } catch { case _: IOException => false }
    }
  }

  def isWritable(path: Path): Boolean =
    if (isForeign(path)) foreignAccessible(path, AccessMode.WRITE)
    else path.toFile().isWritable()

  def lines(path: Path): Stream[String] =
    lines(path, StandardCharsets.UTF_8)

  def lines(path: Path, cs: Charset): Stream[String] =
    newBufferedReader(path, cs).lines(true)

  private final val nul = 0.toByte // ASCII NUL
  private final val dot = 46.toByte // ASCII period or dot

  private def posixList(dir: Path, dirString: String): Stream[Path] = {
    /* The JVM specification describes the returned stream as lazy.
     *
     * FileHelpers.unixList() is not used here because it eagerly creates an
     * Array of all the entries in the directory.
     */

    class PosixDir(dir: Path, dirString: String)
        extends Supplier[Spliterator[Path]] {
      /* Older operating system provided no guarantee that the
       * dirent data returned by readdir() would not be overwritten.
       *
       * Open Group 2018 says "They shall not be affected by a call to
       * readdir() on a different directory stream.". Most if not all current
       * (circa 2024) operating systems supported by Scala Native describe
       * the same guarantee.
       *
       * readdir() and closedir() on the one DIR are serialized by
       * synchronizing on this PosixDir, so close() from another thread
       * waits for an in-flight readdir() and no readdir() starts after it.
       * The Spliterator never splits, so there is no parallel iteration.
       */

      private var posixDirClosed = true

      private val posixDir: Ptr[DIR] = Zone.acquire { implicit z =>
        val ptr = opendir(toCString(dirString))
        if (ptr == null)
          throw PosixException(dirString, errno)

        posixDirClosed = false
        ptr
      }

      private type T = Path

      def get(): Spliterator[T] = {

        new Spliterators.AbstractSpliterator[T](Long.MaxValue, 0) {
          /* See Design Note at top of method about serializing access
           * to C's readdir buffer.
           *
           * _Never_ splitting this Spliterator is __critical__.
           */
          override def trySplit(): Spliterator[T] = null

          def tryAdvance(action: Consumer[_ >: T]): Boolean = {
            val entryPath = nextEntry()
            if (entryPath == null) false
            else {
              action.accept(entryPath)
              true
            }
          }
        }
      }

      /* Holds the lock across readdir() so that close() can not release
       * the DIR while it is in use. Returns null at end of stream.
       */
      private def nextEntry(): T = synchronized {
        var found: T = null
        while (found == null && !posixDirClosed) { // Issue #4431
          val entry = { errno = 0; readdir(posixDir) }

          if (entry == null) {
            if (errno != 0)
              throw new UncheckedIOException(PosixException(dirString, errno))
            closeImpl() // End of OS directory stream
          } else {
            /* Skip "." and "..", Java does not want to see them.
             * They are usually the first two entries, but that is not
             * guaranteed.
             */
            val entryName = entry.d_name // A CString, so byte comparisons

            val isDotOrDotDot =
              entryName(0) == dot &&
                (entryName(1) == nul ||
                (entryName(1) == dot && entryName(2) == nul))

            if (!isDotOrDotDot)
              found = dir.resolve(fromCString(entryName))
          }
        }
        found
      }

      /* Call only while holding this PosixDir's lock.
       * When closedir() is called more than once, some operating systems
       * set errno to EBADF. Others are not so robust and fail (signal? exit?).
       */

      private def closeImpl(): Unit = {
        if (!posixDirClosed) {
          posixDirClosed = true
          if (closedir(posixDir) != 0)
            throw PosixException(dirString, errno)
        }
      }

      def close(): Unit = synchronized { closeImpl() }
    }

    val posixDir = new PosixDir(dir, dirString)
    StreamSupport.stream(posixDir, 0, false).onClose(() => posixDir.close())
  }

  private def windowsList(dir: Path, dirString: String): Stream[Path] = {
    import scalanative.windows.FileApiOps._

    /* Lazy counterpart of posixList(): one FindFirstFileW/FindNextFileW
     * entry is read per tryAdvance(). The search handle is released on
     * exhaustion or when the stream is closed.
     */
    final class WindowsDir
        extends Spliterators.AbstractSpliterator[Path](
          Long.MaxValue,
          0
        ) {
      private var fileData: Ptr[FileApi.Win32FindDataW] =
        stdlib
          .malloc(sizeof[FileApi.Win32FindDataW])
          .asInstanceOf[Ptr[FileApi.Win32FindDataW]]
      if (fileData == null) throw new OutOfMemoryError()

      private var searchHandle: HandleApi.Handle = Zone.acquire { implicit z =>
        val handle =
          FileApi.FindFirstFileW(toWindowsPath(raw"$dirString\*"), fileData)
        if (handle == HandleApiExt.INVALID_HANDLE_VALUE) {
          val err = GetLastError()
          stdlib.free(fileData)
          fileData = null
          throw WindowsException.onPathWithLastEror(dirString, err)
        }
        handle
      }

      // FindFirstFileW has already filled fileData with the first entry.
      private var hasPendingEntry = true

      override def trySplit(): Spliterator[Path] = null

      def tryAdvance(action: Consumer[_ >: Path]): Boolean = {
        var found: Path = null
        synchronized {
          while (found == null && fileData != null) {
            if (!hasPendingEntry) {
              if (FileApi.FindNextFileW(searchHandle, fileData))
                hasPendingEntry = true
              else {
                val err = GetLastError()
                closeImpl()
                if (err != ErrorCodes.ERROR_NO_MORE_FILES)
                  throw new UncheckedIOException(
                    WindowsException.onPathWithLastEror(dirString, err)
                  )
              }
            }
            if (hasPendingEntry) {
              hasPendingEntry = false
              val name =
                fromCWideString(fileData.fileName, StandardCharsets.UTF_16LE)
              if (name != "." && name != "..")
                found = dir.resolve(name)
            }
          }
        }
        if (found == null) false
        else {
          action.accept(found)
          true
        }
      }

      private def closeImpl(): Unit = if (fileData != null) {
        FileApi.FindClose(searchHandle)
        searchHandle = HandleApiExt.INVALID_HANDLE_VALUE
        stdlib.free(fileData)
        fileData = null
      }

      def close(): Unit = synchronized { closeImpl() }
    }

    val windowsDir = new WindowsDir()
    StreamSupport
      .stream(windowsDir, false)
      .onClose(() => windowsDir.close())
  }

  def list(dir: Path): Stream[Path] = {
    if (isForeign(dir)) return foreignList(dir)

    /* Fix Issue 3165 - From Java "Path" documentation URL:
     * https://docs.oracle.com/javase/8/docs/api/java/nio/file/Path.html
     *
     * "Accessing a file using an empty path is equivalent to accessing the
     * default directory of the file system."
     *
     * Operating Systems can not opendir() an empty string, so expand "" to
     * "./".
     */

    val dirString =
      if (dir.equals(emptyPath)) "./"
      else dir.toString()

    if (!isWindows)
      posixList(dir, dirString) // see comment re: args at top of that method
    else windowsList(dir, dirString)
  }

  private def mismatchCore(is1: InputStream, is2: InputStream): Long = {
    // A guess, trade off memory use vs speed, many machine page sizes are 4K.
    val bufMaxSize = 4 * 1024 // buf1 & buf1 use 8K total
    val buf1 = new Array[Byte](bufMaxSize)
    val buf2 = new Array[Byte](bufMaxSize)

    var mismatchedAt = jl.Long.MIN_VALUE // not _, as that is a valid value 0
    var runningTotal = 0L // cumulative count of bytes read & matched to date

    var done = false

    while (!done) {
      val nReadBuf1 = is1.readNBytes(buf1, 0, bufMaxSize)
      val nReadBuf2 = is2.readNBytes(buf2, 0, Math.max(1, nReadBuf1))

      if ((nReadBuf1 == 0) && (nReadBuf2 == 0)) { // both EOF
        mismatchedAt = -1
        done = true
      } else {
        val mmPos = Arrays.mismatch(buf1, 0, nReadBuf1, buf2, 0, nReadBuf2)

        if (mmPos < 0) {
          runningTotal += nReadBuf1 // no mismatch, continue looping
        } else {
          mismatchedAt = runningTotal + mmPos
          done = true
        }
      }
    }

    mismatchedAt
  }

  def mismatch(path: Path, path2: Path): Long = {
    if (path.equals(path2)) -1
    else {
      val is1 = Files.newInputStream(path, Array.empty)
      try {
        val is2 = Files.newInputStream(path2, Array.empty)
        try {
          mismatchCore(is1, is2)
        } finally
          is2.close()
      } finally is1.close()
    }
  }

  def move(source: Path, target: Path, options: Array[CopyOption]): Path = {
    if (isForeign(source) || isForeign(target)) {
      val provider = providerOf(source)
      if (provider eq providerOf(target)) provider.move(source, target, options)
      else moveAcrossProviders(source, target, options)
      return target
    }

    checkMoveOptions(options, betweenProviders = false)
    val replaceExisting = options.contains(REPLACE_EXISTING)
    val atomicMove = options.contains(ATOMIC_MOVE)
    val noFollow = Array(LinkOption.NOFOLLOW_LINKS)

    if (!exists(source.toAbsolutePath(), noFollow)) {
      throw new NoSuchFileException(source.toString)
    } else if (atomicMove) {
      /* An atomic move is a single rename(2) / MoveFileEx call, which replaces
       * an existing target, also without REPLACE_EXISTING, as on the JVM.
       */
      moveImpl(source, target, replaceExisting = true, atomicMove = true)
    } else {
      val targetExists = exists(target.toAbsolutePath(), noFollow)
      if (!targetExists || !sameFileKey(source, target, noFollow)) {
        if (targetExists && !replaceExisting)
          throw new FileAlreadyExistsException(target.toString)
        moveImpl(source, target, replaceExisting, atomicMove = false)
      }
    }
    target
  }

  private def moveImpl(
      source: Path,
      target: Path,
      replaceExisting: Boolean,
      atomicMove: Boolean
  ): Unit =
    Zone.acquire { implicit z =>
      val sourceAbs = source.toAbsolutePath().toString
      val targetAbs = target.toAbsolutePath().toString

      /* Deleting the target first would break atomicity, and is not needed:
       * rename(2) replaces an empty directory, and MoveFileEx is given
       * MOVEFILE_REPLACE_EXISTING below.
       */
      if (isWindows) {
        val sourceCString = toWindowsPath(sourceAbs)
        val targetCString = toWindowsPath(targetAbs)

        val flags =
          if (atomicMove)
            /* No MOVEFILE_COPY_ALLOWED: a copy between volumes is not atomic,
             * it must be reported as unsupported instead.
             */
            MOVEFILE_REPLACE_EXISTING
          else {
            val replace =
              if (replaceExisting) MOVEFILE_REPLACE_EXISTING else 0.toUInt
            MOVEFILE_COPY_ALLOWED | // Allow coping betwen volumes
              MOVEFILE_WRITE_THROUGH | // Block until actually moved
              replace
          }
        def moveFile(): Unit =
          if (!MoveFileExW(sourceCString, targetCString, flags)) {
            GetLastError() match {
              case ErrorCodes.ERROR_SUCCESS                       => ()
              case ErrorCodes.ERROR_NOT_SAME_DEVICE if atomicMove =>
                throw new AtomicMoveNotSupportedException(
                  sourceAbs,
                  targetAbs,
                  "Unable to move file to a different volume"
                )
              case _ => throw WindowsException.onPath(target.toString())
            }
          }

        // MoveFileEx never replaces a directory
        if (!atomicMove && replaceExisting && isDirectoryEntry(targetCString))
          replacing(source, target)(moveFile())
        else moveFile()
      } else {
        val sourceCString = toCString(sourceAbs)
        val targetCString = toCString(targetAbs)

        def rename(): CInt =
          if (stdio.rename(sourceCString, targetCString) == 0) 0 else errno

        def fail(err: CInt): Nothing =
          if (atomicMove && err == EXDEV)
            throw new AtomicMoveNotSupportedException(
              sourceAbs,
              targetAbs,
              "Unable to move file to a different file system"
            )
          else
            // POSIX rename permits either ENOTEMPTY or EEXIST when the
            // target is a non-empty directory. glibc returns ENOTEMPTY;
            // musl returns EEXIST. Normalise EEXIST to ENOTEMPTY so the
            // JDK-compatible DirectoryNotEmptyException is raised
            // instead of FileAlreadyExistsException.
            throw UnixException(
              target.toString,
              if (err == EEXIST) ENOTEMPTY else err
            )

        def renameOrCopy(): Unit = {
          val err = rename()
          if (err == EXDEV && !atomicMove) moveByCopy(source, target)
          else if (err != 0) fail(err)
        }

        // rename(2) replaces a directory only with a directory
        val err = rename()
        if (err == EXDEV || err == ENOTDIR || err == EISDIR) {
          if (!atomicMove && replaceExisting &&
              exists(target, Array(LinkOption.NOFOLLOW_LINKS)))
            replacing(source, target)(renameOrCopy())
          else if (err == EXDEV) renameOrCopy()
          else fail(err)
        } else if (err != 0) fail(err)
      }
    }

  /* Keeps the target under another name until the source is moved in its
   * place. A failure leaves both as they were, or tells where the target is.
   */
  private def replacing(source: Path, target: Path)(body: => Unit): Unit = {
    requireReplaceable(target, reported = target)
    val backup = unusedSibling(target)
    def undoAndThrow(failure: Throwable)(undo: => Unit): Nothing =
      cleanUpAndThrow(failure) {
        try undo
        catch {
          case ex: Throwable =>
            val kept = new FileSystemException(
              target.toString,
              backup.toString,
              "the replaced file was not restored"
            )
            kept.initCause(ex)
            throw kept
        }
      }

    renamePath(target, backup)
    try {
      // An entry may have been added before the rename
      requireReplaceable(backup, reported = target)
      body
    } catch {
      case ex: Throwable => undoAndThrow(ex)(renamePath(backup, target))
    }
    // Fails for a running program or an entry added at the last moment
    try delete(backup)
    catch {
      case ex: IOException =>
        val failure = ex match {
          case _: DirectoryNotEmptyException =>
            new DirectoryNotEmptyException(target.toString)
          case _: AccessDeniedException =>
            new AccessDeniedException(target.toString)
          case _ => ex
        }
        undoAndThrow(failure) {
          // rename(2) would replace it
          if (exists(source, Array(LinkOption.NOFOLLOW_LINKS)))
            throw new FileAlreadyExistsException(source.toString)
          moveImpl(target, source, replaceExisting = false, atomicMove = false)
          renamePath(backup, target)
        }
    }
  }

  // Refuses a directory which could not be deleted
  private def requireReplaceable(path: Path, reported: Path): Unit = {
    val attrsCls: Class[_ <: BasicFileAttributes] =
      if (isWindows) classOf[DosFileAttributes]
      else classOf[BasicFileAttributes]
    val attrs =
      readAttributes(path, attrsCls, Array(LinkOption.NOFOLLOW_LINKS))
    if (attrs.isDirectory()) {
      attrs match {
        case dos: DosFileAttributes if dos.isReadOnly() =>
          throw new AccessDeniedException(reported.toString)
        case _ => ()
      }
      if (!isJunction(attrs))
        try requireEmpty(path, reported)
        catch {
          // Can't be listed, so only deleting it tells if it is empty
          case _: AccessDeniedException => ()
        }
    }
  }

  private def moveByCopy(source: Path, target: Path): Unit = {
    if (isDirectory(source, Array(LinkOption.NOFOLLOW_LINKS))) {
      // Like rename(2) of a directory to another parent
      if (!isWritable(source)) throw new AccessDeniedException(source.toString)
      requireEmpty(source)
    }
    unixCopyForMove(source, target)
    try deleteIfExists(source): Unit
    catch {
      case ex: Throwable => cleanUpAndThrow(ex)(delete(target))
    }
  }

  private def unusedSibling(path: Path): Path = {
    val parent = path.toAbsolutePath().getParent()
    createTempPath(parent.toString, ".", ".tmp") { name =>
      !exists(Path.of(name, Array.empty), Array(LinkOption.NOFOLLOW_LINKS))
    }
  }

  private def renamePath(from: Path, to: Path): Unit = Zone.acquire {
    implicit z =>
      if (isWindows) {
        val fromAbs = toWindowsPath(from.toAbsolutePath().toString)
        val toAbs = toWindowsPath(to.toAbsolutePath().toString)
        if (!MoveFileExW(fromAbs, toAbs, 0.toUInt))
          throw WindowsException.onPath(from.toString)
      } else if (stdio
            .rename(toCString(from.toString), toCString(to.toString)) != 0)
        throw UnixException(from.toString, errno)
  }

  // Keeps the owner, all mode bits and the times. Leaves nothing after a failure.
  private def unixCopyForMove(source: Path, target: Path): Unit =
    Zone.acquire { implicit z =>
      import scala.scalanative.posix.sys.statOps.statOps

      val cTarget = toCString(target.toString)
      val attrs = alloc[stat.stat]()
      if (stat.lstat(toCString(source.toString), attrs) != 0)
        throw UnixException(source.toString, errno)
      val mode = attrs.st_mode
      val isDir = stat.S_ISDIR(mode) != 0

      def check(result: CInt): Unit =
        if (result != 0) throw UnixException(target.toString, errno)

      def copyAttributes(fd: CInt): Unit = {
        // Only a privileged user can keep a foreign owner
        val ownerKept = unistd.fchown(fd, attrs.st_uid, attrs.st_gid) == 0
        // 07777, or 01777 without the set-user-ID and set-group-ID bits
        val modeMask = if (ownerKept) 0xfff.toUInt else 0x3ff.toUInt
        check(stat.fchmod(fd, mode & modeMask))
        val times = alloc[time.timespec](2)
        times(0) = attrs.st_atim
        times(1) = attrs.st_mtim
        check(stat.futimens(fd, times))
      }

      if (stat.S_ISLNK(mode) != 0) {
        createSymbolicLink(target, readSymbolicLink(source), Array.empty)
        unistd.lchown(cTarget, attrs.st_uid, attrs.st_gid): Unit
      } else if (isDir || stat.S_ISFIFO(mode) != 0) {
        val ownerOnly = 0x1c0.toUInt // 0700
        check(
          if (isDir) stat.mkdir(cTarget, ownerOnly)
          else stat.mkfifo(cTarget, ownerOnly)
        )
        try {
          val fd = fcntl.open(
            cTarget,
            fcntl.O_RDONLY | fcntl.O_NOFOLLOW | fcntl.O_NONBLOCK
          )
          if (fd == -1) throw UnixException(target.toString, errno)
          try copyAttributes(fd)
          finally unistd.close(fd)
        } catch {
          case ex: Throwable => cleanUpAndThrow(ex)(delete(target))
        }
      } else if (stat.S_ISREG(mode) != 0)
        unixCopyFile(source, target, Collections.emptySet())(copyAttributes)
      else
        throw new FileSystemException(
          source.toString,
          target.toString,
          "devices and sockets can not be moved to another file system"
        )
    }

  def newBufferedReader(path: Path): BufferedReader =
    newBufferedReader(path, StandardCharsets.UTF_8)

  def newBufferedReader(path: Path, cs: Charset): BufferedReader =
    new BufferedReader(
      new InputStreamReader(newInputStream(path, Array.empty), cs)
    )

  def newBufferedWriter(
      path: Path,
      cs: Charset,
      options: Array[OpenOption]
  ): BufferedWriter = {
    new BufferedWriter(
      new OutputStreamWriter(newOutputStream(path, options), cs)
    )
  }

  def newBufferedWriter(
      path: Path,
      options: Array[OpenOption]
  ): BufferedWriter =
    newBufferedWriter(path, StandardCharsets.UTF_8, options)

  def newByteChannel(
      path: Path,
      _options: Array[OpenOption]
  ): SeekableByteChannel = {
    val options = new HashSet[OpenOption]()
    _options.foreach(options.add)
    newByteChannel(path, options, Array.empty)
  }

  def newByteChannel(
      path: Path,
      options: Set[_ <: OpenOption],
      attrs: Array[FileAttribute[_]]
  ): SeekableByteChannel =
    path.getFileSystem().provider().newByteChannel(path, options, attrs)

  def newDirectoryStream(dir: Path): DirectoryStream[Path] = {
    val filter = new DirectoryStream.Filter[Path] {
      override def accept(p: Path): Boolean = true
    }
    newDirectoryStream(dir, filter)
  }

  def newDirectoryStream(
      dir: Path,
      filter: DirectoryStream.Filter[_ >: Path]
  ): DirectoryStream[Path] =
    dir.getFileSystem().provider().newDirectoryStream(dir, filter)

  def newDirectoryStream(dir: Path, glob: String): DirectoryStream[Path] = {
    if (isForeign(dir)) {
      val matcher = dir.getFileSystem().getPathMatcher("glob:" + glob)
      val filter = new DirectoryStream.Filter[Path] {
        override def accept(p: Path): Boolean = matcher.matches(p.getFileName())
      }
      return newDirectoryStream(dir, filter)
    }

    val filter = new DirectoryStream.Filter[Path] {
      private val matcher =
        FileSystems.getDefault().getPathMatcher("glob:" + glob)

      /* Fix Issue 2937 - Java considers "" & "./" to be the same: current
       * default directory. To ease comparison here and follow JDK practice,
       * change "./" to "" on candidate path. See related "" to "./ "
       * comment in "def list()" above.
       */
      override def accept(p: Path): Boolean = matcher.matches(p.normalize())
    }
    newDirectoryStream(dir, filter)
  }

  def newInputStream(path: Path, options: Array[OpenOption]): InputStream =
    path.getFileSystem().provider().newInputStream(path, options)

  def newOutputStream(path: Path, options: Array[OpenOption]): OutputStream =
    path.getFileSystem().provider().newOutputStream(path, options)

  def notExists(path: Path, options: Array[LinkOption]): Boolean =
    if (isForeign(path)) foreignNotExists(path, options)
    else !exists(path, options)

  def readAllBytes(path: Path): Array[Byte] =
    if (isForeign(path)) foreignReadAllBytes(path)
    else defaultReadAllBytes(path)

  private def defaultReadAllBytes(path: Path): Array[Byte] = Zone.acquire {
    implicit z =>
      /* if 'path' does not exist at all, should get
       * java.nio.file.NoSuchFileException here.
       */
      val pathSize: Long = size(path)
      if (!pathSize.isValidInt) {
        throw new OutOfMemoryError("Required array size too large")
      }

      if (!isWindows) {
        errno = 0
        val pathCString = toCString(path.toString)
        val fd = fcntl.open(pathCString, fcntl.O_RDONLY, 0.toUInt)

        if (fd == -1) {
          val msg = LibcExt.strError()
          throw new IOException(s"error opening path '${path}': ${msg}")
        }

        try
          readFully(pathSize.toInt) { (ptr, count) =>
            var read = -1
            while ({
              errno = 0
              read = unistd.read(fd, ptr, count.toUInt).toInt
              read == -1 && errno == EINTR
            }) ()
            if (read == -1) throw UnixException(path.toString, errno)
            read
          }
        finally unistd.close(fd)
      } else {
        withFileOpen(path.toString, access = FILE_GENERIC_READ) { handle =>
          val bytesRead = stackalloc[DWord]()
          readFully(pathSize.toInt) { (ptr, count) =>
            if (!FileApi.ReadFile(handle, ptr, count.toUInt, bytesRead, null))
              throw WindowsException.onPath(path.toString())
            (!bytesRead).toInt
          }
        }
      }
  }

  /* The reported size is only a hint: files in /proc report 0, files in
   * /sys report 4096 while holding less, FIFOs report 0, and files may grow
   * while open. Read until readOrThrow returns 0. SN Issue #5238.
   */
  private def readFully(sizeHint: Int)(
      readOrThrow: (Ptr[Byte], Int) => Int
  ): Array[Byte] = {
    val MaxArraySize = Int.MaxValue - 8
    val DefaultBufferSize = 8192

    var buf = new Array[Byte](if (sizeHint > 0) sizeHint else DefaultBufferSize)
    var offset = 0
    var eof = false

    while (!eof) {
      if (offset == buf.length) {
        // Buffer full: probe for more data before growing it, so that
        // files matching their reported size are not copied.
        val probe = stackalloc[Byte]()
        if (readOrThrow(probe, 1) == 0) eof = true
        else {
          if (buf.length >= MaxArraySize)
            throw new OutOfMemoryError("Required array size too large")
          val newLength = Math
            .min(
              MaxArraySize.toLong,
              Math.max(buf.length * 2L, DefaultBufferSize.toLong)
            )
            .toInt
          buf = Arrays.copyOf(buf, newLength)
          buf(offset) = !probe
          offset += 1
        }
      } else {
        val read = readOrThrow(buf.at(offset), buf.length - offset)
        if (read == 0) eof = true
        else offset += read
      }
    }

    if (offset == buf.length) buf
    else Arrays.copyOf(buf, offset)
  }

  def readAllLines(path: Path): List[String] =
    readAllLines(path, StandardCharsets.UTF_8)

  def readAllLines(path: Path, cs: Charset): List[String] = {
    val list = new LinkedList[String]()
    val reader = newBufferedReader(path, cs)
    try {
      val lines = reader.lines().iterator()
      while (lines.hasNext()) {
        list.add(lines.next())
      }
    } finally {
      reader.close()
    }
    list
  }

  def readAttributes[A <: BasicFileAttributes](
      path: Path,
      tpe: Class[A],
      options: Array[LinkOption]
  ): A = {
    if (isForeign(path))
      return providerOf(path).readAttributes(path, tpe, options)

    val viewClass = {
      if (!attributesClassesToViews.containsKey(tpe))
        throw new UnsupportedOperationException()
      attributesClassesToViews.get(tpe)
    }
    requireView(path, viewClass, options).readAttributes().asInstanceOf[A]
  }

  def readAttributes(
      path: Path,
      attributes: String,
      options: Array[LinkOption]
  ): Map[String, Object] = {
    if (isForeign(path))
      return providerOf(path).readAttributes(path, attributes, options)

    val (viewName, names) = splitAttribute(attributes)
    val view = viewByName(path, viewName, options)
    val map = new HashMap[String, Object]()
    if (names == "*")
      view.asMap.forEach { (name, value) =>
        if (belongsToView(viewName, name)) map.put(name, value)
      }
    else
      names.split(",").foreach { name =>
        val recognized = belongsToView(viewName, name)
        val value = if (recognized) view.getAttribute(name) else null
        if (!recognized || (value == null && name != "fileKey"))
          throw new IllegalArgumentException(s"'$name' not recognized")
        map.put(name, value)
      }
    map
  }

  // Since: Java 11
  def readString(path: Path): String = {
    readString(path, StandardCharsets.UTF_8)
  }

  // Since: Java 11
  def readString(path: Path, cs: Charset): String = {
    val reader = newBufferedReader(path, cs)
    try {
      // Guess a cost-effective amortized size.
      val writer = new StringWriter(2 * 1024)
      reader.transferTo(writer)
      writer.toString()
      // No need to close() StringWriter, so no inner try/finally.
    } finally reader.close()
  }

  private def notALink(link: Path): IOException = Zone.acquire { implicit z =>
    val path = link.toString
    if (isWindows) {
      val winPath = toWindowsPath(link.toAbsolutePath().toString)
      if (FileApi.GetFileAttributesW(winPath) == INVALID_FILE_ATTRIBUTES)
        WindowsException.onPath(path)
      else new NotLinkException(path)
    } else if (stat.lstat(toCString(path), alloc[stat.stat]()) != 0)
      UnixException(path, errno)
    else new NotLinkException(path)
  }

  def readSymbolicLink(link: Path): Path =
    if (isForeign(link)) providerOf(link).readSymbolicLink(link)
    else if (!isSymbolicLink(link)) throw notALink(link)
    else
      Zone.acquire { implicit z =>
        val name = if (isWindows) {
          withFileOpen(
            link.toString,
            access = 0.toUInt,
            attributes =
              FILE_FLAG_OPEN_REPARSE_POINT | FILE_FLAG_BACKUP_SEMANTICS
          ) { handle =>
            // Reparse data is at most 16 KiB, including the UTF-16 path.
            val bufferSize = 16384.toUInt
            val buffer: Ptr[WChar] = alloc[WChar](bufferSize)
            if (FileApi.readSymbolicLink(handle, buffer, bufferSize) < 0)
              throw WindowsException.onPath(link.toString)
            fromWindowsPath(fromCWideString(buffer, StandardCharsets.UTF_16LE))
          }
        } else {
          val buf: CString = alloc[Byte](limits.PATH_MAX)
          if (unistd.readlink(
                toCString(link.toString),
                buf,
                limits.PATH_MAX - 1.toUInt
              ) == -1) {
            throw UnixException(link.toString, errno)
          }
          fromCString(buf)
        }
        Paths.get(name, Array.empty)
      }

  def setAttribute(
      path: Path,
      attribute: String,
      value: AnyRef,
      options: Array[LinkOption]
  ): Path = {
    if (isForeign(path)) {
      providerOf(path).setAttribute(path, attribute, value, options)
      return path
    }

    val (viewName, attrName) = splitAttribute(attribute)
    val view = viewByName(path, viewName, options)
    if (!belongsToView(viewName, attrName))
      throw new IllegalArgumentException(s"'$attribute' not recognized")
    view.setAttribute(attrName, value)
    path
  }

  def setLastModifiedTime(path: Path, time: FileTime): Path = {
    val view =
      getFileAttributeView(path, classOf[BasicFileAttributeView], Array.empty)
    view.setTimes(time, null, null)
    path
  }

  def setOwner(path: Path, owner: UserPrincipal): Path = {
    requireView(path, classOf[FileOwnerAttributeView], Array.empty)
      .setOwner(owner)
    path
  }

  def setPosixFilePermissions(
      path: Path,
      perms: Set[PosixFilePermission]
  ): Path = {
    requireView(path, classOf[PosixFileAttributeView], Array.empty)
      .setPermissions(perms)
    path
  }

  def size(path: Path): Long =
    if (isForeign(path))
      readAttributes(
        path,
        classOf[BasicFileAttributes],
        Array.empty[LinkOption]
      ).size()
    else getAttribute(path, "basic:size", Array.empty).asInstanceOf[Long]

  def walk(start: Path, options: Array[FileVisitOption]): Stream[Path] =
    walk(start, Int.MaxValue, options)

  def walk(
      start: Path,
      maxDepth: Int,
      options: Array[FileVisitOption]
  ): Stream[Path] = {
    Objects.requireNonNull(start, "start is null")
    if (maxDepth < 0)
      throw new IllegalArgumentException("'maxDepth' is negative")

    val followLinks = options.contains(FileVisitOption.FOLLOW_LINKS)

    FileTreeWalker(start, maxDepth, followLinks).stream()
  }

  def walkFileTree(start: Path, visitor: FileVisitor[_ >: Path]): Path =
    walkFileTree(
      start,
      EnumSet.noneOf(classOf[FileVisitOption]),
      Int.MaxValue,
      visitor
    )

  def walkFileTree(
      start: Path,
      options: Set[FileVisitOption],
      maxDepth: Int,
      visitor: FileVisitor[_ >: Path]
  ): Path = {
    Objects.requireNonNull(start, "start is null")
    if (maxDepth < 0)
      throw new IllegalArgumentException("'maxDepth' is negative")
    Objects.requireNonNull(visitor, "visitor is null")

    val followLinks = options.contains(FileVisitOption.FOLLOW_LINKS)

    FileTreeWalker(start, maxDepth, followLinks, visitor).walk()

    start
  }

  def write(
      path: Path,
      bytes: Array[Byte],
      _options: Array[OpenOption]
  ): Path = {
    val options =
      if (_options.isEmpty)
        Array[OpenOption](
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING,
          StandardOpenOption.WRITE
        )
      else _options

    val out = newOutputStream(path, options)
    out.write(bytes)
    out.close()
    path
  }

  def write(
      path: Path,
      lines: Iterable[_ <: CharSequence],
      cs: Charset,
      _options: Array[OpenOption]
  ): Path = {
    val options =
      if (_options.isEmpty)
        Array[OpenOption](
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING,
          StandardOpenOption.WRITE
        )
      else _options
    val writer = newBufferedWriter(path, cs, options)
    val it = lines.iterator()
    while (it.hasNext()) {
      writer.append(it.next())
      writer.newLine()
    }
    writer.close()
    path
  }

  def write(
      path: Path,
      lines: Iterable[_ <: CharSequence],
      options: Array[OpenOption]
  ): Path =
    write(path, lines, StandardCharsets.UTF_8, options)

  private val attributesClassesToViews: Map[Class[
    _ <: BasicFileAttributes
  ], Class[_ <: BasicFileAttributeView]] = {
    type HMK = Class[_ <: BasicFileAttributes]
    type HMV = Class[_ <: BasicFileAttributeView]

    val map = new HashMap[HMK, HMV]()
    map.put(classOf[BasicFileAttributes], classOf[BasicFileAttributeView])
    map.put(classOf[DosFileAttributes], classOf[DosFileAttributeView])
    map.put(classOf[PosixFileAttributes], classOf[PosixFileAttributeView])

    map
  }

  private val basicAttributeNames = Arrays.asList(
    Array(
      "lastModifiedTime",
      "lastAccessTime",
      "creationTime",
      "size",
      "isRegularFile",
      "isDirectory",
      "isSymbolicLink",
      "isOther",
      "fileKey"
    )
  )

  private val viewNamesToClasses: Map[String, Class[_ <: FileAttributeView]] = {
    val map = new HashMap[String, Class[_ <: FileAttributeView]]()

    map.put("acl", classOf[AclFileAttributeView])
    map.put("basic", classOf[BasicFileAttributeView])
    map.put("dos", classOf[DosFileAttributeView])
    map.put("owner", classOf[FileOwnerAttributeView])
    map.put("user", classOf[UserDefinedFileAttributeView])
    map.put("posix", classOf[PosixFileAttributeView])

    map
  }

  // Since: Java 11
  def writeString(
      path: Path,
      csq: java.lang.CharSequence,
      cs: Charset,
      options: Array[OpenOption]
  ): Path = {
    import java.io.Reader

    // Java API has no CharSequenceReader, but the concept is useful here.
    class CharSequenceReader(csq: CharSequence) extends Reader {
      private var closed = false
      private var pos = 0

      override def close(): Unit = closed = true

      override def read(cbuf: Array[Char], off: Int, len: Int): Int = {
        if (closed)
          throw new IOException("Operation on closed stream")

        if (off < 0 || len < 0 || len > cbuf.length - off)
          throw new IndexOutOfBoundsException

        if (len == 0) 0
        else {
          val count = Math.min(len, csq.length() - pos)
          var i = 0
          while (i < count) {
            cbuf(off + i) = csq.charAt(pos + i)
            i += 1
          }
          pos += count
          if (count == 0) -1 else count
        }
      }
    }

    val reader = new CharSequenceReader(csq)
    val writer = newBufferedWriter(path, cs, options)
    try {
      reader.transferTo(writer)
      // No need to close() CharSequenceReader, so no inner try/finally.
    } finally
      writer.close()

    path
  }

  // Since: Java 11
  def writeString(
      path: Path,
      csq: java.lang.CharSequence,
      options: Array[OpenOption]
  ): Path = {
    writeString(path, csq, StandardCharsets.UTF_8, options)
  }

}
