#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_SIGNAL_DISPATCHER)
#if !defined(_WIN32)

/* Shutdown signals are handed over to a dispatcher thread. The handler records
 * the first pending signal using a lock-free atomic and wakes the dispatcher.
 * It must not run managed code or acquire a lock in signal context. The pipe
 * carries only wakeups; writing to it cannot request shutdown. */

#include <errno.h>
#include <poll.h>
#include <signal.h>
#include <stdatomic.h>
#include <unistd.h>

_Static_assert(ATOMIC_INT_LOCK_FREE == 2,
               "The signal handler requires lock-free atomic integers");

static int writeFd = -1;
static pid_t owner = -1;
static atomic_int pendingSignal = 0;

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
    int expected = 0;
    if (atomic_compare_exchange_strong_explicit(&pendingSignal, &expected, sig,
                                                memory_order_relaxed,
                                                memory_order_relaxed)) {
        const unsigned char wakeup = 0;
        // A full pipe already has a wakeup pending.
        while (write(writeFd, &wakeup, 1) < 0 && errno == EINTR)
            ;
    }
    errno = savedErrno;
}

void *scalanative_signal_dispatcher_init(int fd) {
    writeFd = fd;
    owner = getpid();
    return (void *)&handle;
}

int scalanative_signal_dispatcher_wait(int fd) {
    struct pollfd wakeup = {.fd = fd, .events = POLLIN};
    unsigned char buffer[64];
    for (;;) {
        int sig =
            atomic_exchange_explicit(&pendingSignal, 0, memory_order_relaxed);
        if (sig != 0)
            return sig;

        // The pipe normally wakes poll immediately. Also check periodically
        // in case a native child inherited and consumed a wakeup before exec.
        int ready = poll(&wakeup, 1, 1000);
        if (ready == 0 || (ready < 0 && errno == EINTR))
            continue;
        if (ready > 0 && (wakeup.revents & POLLIN)) {
            // Nonblocking: a different reader may have consumed the wakeup.
            ssize_t count = read(fd, buffer, sizeof(buffer));
            if (count > 0 || (count < 0 && (errno == EAGAIN || errno == EINTR)))
                continue;
        }
        // On a broken notification pipe, continue checking the pending signal
        // with poll's timeout instead of spinning on a permanently ready fd.
        wakeup.fd = -1;
    }
}

#endif // !_WIN32
#endif
