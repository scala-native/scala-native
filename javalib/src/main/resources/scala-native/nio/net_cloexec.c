#if (defined(SCALANATIVE_COMPILE_ALWAYS) ||                                    \
     defined(__SCALANATIVE_JAVALIB_NET_CLOEXEC)) &&                            \
    !defined(_WIN32)

/* Socket creation with close-on-exec set atomically where the platform can,
 * so a child spawned concurrently does not inherit the descriptor. Elsewhere
 * (Apple) the caller still sets FD_CLOEXEC right after.
 */
#if defined(__linux__) && !defined(_GNU_SOURCE)
#define _GNU_SOURCE // accept4
#endif
#include <sys/socket.h>

int scalanative_net_socket(int domain, int type, int protocol) {
#ifdef SOCK_CLOEXEC
    type |= SOCK_CLOEXEC;
#endif
    return socket(domain, type, protocol);
}

int scalanative_net_accept(int fd, struct sockaddr *addr, socklen_t *len) {
#if defined(SOCK_CLOEXEC) &&                                                   \
    (defined(__linux__) || defined(__FreeBSD__) || defined(__NetBSD__) ||      \
     defined(__OpenBSD__) || defined(__DragonFly__))
    return accept4(fd, addr, len, SOCK_CLOEXEC);
#else
    return accept(fd, addr, len);
#endif
}

#endif
