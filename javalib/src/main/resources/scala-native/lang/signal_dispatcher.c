#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_SIGNAL_DISPATCHER)
#if !defined(_WIN32)

/* Shutdown signals are handed over to a dispatcher thread, as on the JVM.
 * The handler does only what is async-signal-safe: it writes the signal number
 * to a pipe and returns, so the interrupted thread carries on. It must not run
 * managed code, which could allocate or reach a GC yieldpoint while the
 * interrupted thread is in the middle of an allocation or already stopped. */

#include <errno.h>
#include <signal.h>
#include <unistd.h>

static int writeFd = -1;
static pid_t owner = -1;

static void handle(int sig) {
    int savedErrno = errno;
    // A child forked before exec inherits the handler and the pipe: it must not
    // notify the parent. It gets the default action instead.
    if (getpid() != owner) {
        signal(sig, SIG_DFL);
        raise(sig);
        errno = savedErrno;
        return;
    }
    unsigned char value = (unsigned char)sig;
    // The write end is non-blocking: when the pipe is full a signal is pending
    while (write(writeFd, &value, 1) < 0 && errno == EINTR)
        ;
    errno = savedErrno;
}

void *scalanative_signal_dispatcher_init(int fd) {
    writeFd = fd;
    owner = getpid();
    return (void *)&handle;
}

#endif // !_WIN32
#endif
