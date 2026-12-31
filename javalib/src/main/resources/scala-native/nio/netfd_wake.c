#if (defined(SCALANATIVE_COMPILE_ALWAYS) ||                                    \
     defined(__SCALANATIVE_JAVALIB_NETFD_WAKE)) &&                             \
    !defined(_WIN32)

/* Ends a blocking syscall of another thread (NetFd): the thread is signalled
 * with a handler that does nothing and lacks SA_RESTART, so the call fails
 * with EINTR. SIGURG is ignored by default, so a stray one is harmless; it is
 * raised by the kernel only for sockets given an owner with F_SETOWN.
 */
#include <pthread.h>
#include <signal.h>
#include <string.h>

#define SCALANATIVE_NETFD_WAKE_SIGNAL SIGURG

static void scalanative_netfd_wake_handler(int sig) { (void)sig; }

/* Installs the handler unless the application has one of its own. Returns 0
 * when the handler is in place, -1 otherwise. Check and install are two
 * calls (POSIX has no compare-and-swap for dispositions), so a SIGURG handler
 * the application installs concurrently with the first blocking socket call
 * may be replaced; install yours before using blocking channels.
 */
int scalanative_netfd_wake_install(void) {
    struct sigaction current;
    if (sigaction(SCALANATIVE_NETFD_WAKE_SIGNAL, NULL, &current) != 0)
        return -1;
    // SIG_DFL and SIG_IGN may come with SA_SIGINFO set (macOS): only the
    // handler, which shares storage with sa_sigaction, tells them apart.
    if (current.sa_handler == scalanative_netfd_wake_handler &&
        !(current.sa_flags & SA_SIGINFO))
        return 0;
    if (current.sa_handler != SIG_DFL && current.sa_handler != SIG_IGN)
        return -1;
    struct sigaction action;
    memset(&action, 0, sizeof(action));
    action.sa_handler = scalanative_netfd_wake_handler;
    sigemptyset(&action.sa_mask);
    action.sa_flags = 0; // no SA_RESTART: the blocked call returns EINTR
    return sigaction(SCALANATIVE_NETFD_WAKE_SIGNAL, &action, NULL);
}

int scalanative_netfd_wake(pthread_t thread) {
    return pthread_kill(thread, SCALANATIVE_NETFD_WAKE_SIGNAL);
}

#endif
