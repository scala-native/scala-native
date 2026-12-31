#if (defined(SCALANATIVE_COMPILE_ALWAYS) ||                                    \
     defined(__SCALANATIVE_JAVALIB_NET_FLAGS)) &&                              \
    !defined(_WIN32)

#include <sys/socket.h>

/* MSG_DONTWAIT makes one call non-blocking on a descriptor in blocking mode
 * (Net.startAttempt); 0 where the platform lacks it.
 */
int scalanative_net_msg_dontwait(void) {
#ifdef MSG_DONTWAIT
    return MSG_DONTWAIT;
#else
    return 0;
#endif
}

#endif
