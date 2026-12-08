#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_NIO_DATAGRAM)
#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#include <string.h>
#pragma comment(lib, "ws2_32.lib")
/* Winsock takes a SOCKET and a char pointer, and reports errors through
 * WSASetLastError, where the Scala side reads them.
 */
#define SN_SETSOCKOPT(fd, level, name, value, len)                             \
    setsockopt((SOCKET)(fd), level, name, (const char *)(value), (int)(len))
#define SN_SET_EINVAL() WSASetLastError(WSAEINVAL)
#else
#include <errno.h>
#include <string.h>
#include <sys/types.h>
#include <sys/socket.h>
#include <netinet/in.h>
#define SN_SETSOCKOPT(fd, level, name, value, len)                             \
    setsockopt(fd, level, name, value, len)
#define SN_SET_EINVAL() (errno = EINVAL)
#endif

/* Multicast glue for java.nio.channels.DatagramChannel. The membership
 * structs (group_req, ip_mreq, ...) differ in layout between systems, so
 * they are built here from plain arguments.
 */

#if defined(__APPLE__) || defined(__FreeBSD__) || defined(__NetBSD__) ||       \
    defined(__OpenBSD__) || defined(__DragonFly__)
#define SN_HAVE_SA_LEN 1
#endif

int scalanative_nio_ip_multicast_ttl() { return IP_MULTICAST_TTL; }

int scalanative_nio_ip_multicast_if() { return IP_MULTICAST_IF; }

int scalanative_nio_ip_multicast_loop() { return IP_MULTICAST_LOOP; }

int scalanative_nio_ipv6_multicast_hops() { return IPV6_MULTICAST_HOPS; }

int scalanative_nio_ipv6_multicast_if() { return IPV6_MULTICAST_IF; }

int scalanative_nio_ipv6_multicast_loop() { return IPV6_MULTICAST_LOOP; }

/* Operations of scalanative_nio_mcast. */
#define SN_MCAST_JOIN 1
#define SN_MCAST_LEAVE 2
#define SN_MCAST_JOIN_SOURCE 3
#define SN_MCAST_LEAVE_SOURCE 4
#define SN_MCAST_BLOCK 5
#define SN_MCAST_UNBLOCK 6

/* Result when the system cannot do the operation (source filtering). */
#define SN_MCAST_UNSUPPORTED -2

static int sn_is_v4mapped(const unsigned char *a) {
    int i;
    for (i = 0; i < 10; i++)
        if (a[i] != 0)
            return 0;
    return a[10] == 0xff && a[11] == 0xff;
}

#ifdef MCAST_JOIN_GROUP
static void sn_fill(struct sockaddr_storage *ss, const unsigned char *addr,
                    int len) {
    memset(ss, 0, sizeof(*ss));
    if (len == 4) {
        struct sockaddr_in *sin = (struct sockaddr_in *)ss;
        sin->sin_family = AF_INET;
#ifdef SN_HAVE_SA_LEN
        sin->sin_len = sizeof(struct sockaddr_in);
#endif
        memcpy(&sin->sin_addr, addr, 4);
    } else {
        struct sockaddr_in6 *sin6 = (struct sockaddr_in6 *)ss;
        sin6->sin6_family = AF_INET6;
#ifdef SN_HAVE_SA_LEN
        sin6->sin6_len = sizeof(struct sockaddr_in6);
#endif
        memcpy(&sin6->sin6_addr, addr, 16);
    }
}
#endif

/* Changes a multicast membership of `fd` (RFC 3678 where available).
 *   ipv6Level: 1 for IPPROTO_IPV6, 0 for IPPROTO_IP;
 *   group/source: raw addresses of `addrLen` (4 or 16) bytes; `source` is
 *     NULL for JOIN/LEAVE;
 *   ifIndex: the interface index; ifAddr4: an IPv4 address of the interface
 *     (4 bytes, may be zeros), used where only ip_mreq exists.
 * Returns 0, -1 with errno set, or SN_MCAST_UNSUPPORTED.
 */
int scalanative_nio_mcast(int fd, int ipv6Level, int op,
                          const unsigned char *group,
                          const unsigned char *source, int addrLen,
                          unsigned int ifIndex, const unsigned char *ifAddr4) {
    int level = ipv6Level ? IPPROTO_IPV6 : IPPROTO_IP;
    /* An IPv4 group on an IPv6 socket, given IPv4-mapped (Apple, BSDs): only
     * IPV6_JOIN_GROUP takes it, and there is no source filtering.
     */
    if (ipv6Level && addrLen == 16 && sn_is_v4mapped(group)) {
        struct ipv6_mreq mreq;
        if (op != SN_MCAST_JOIN && op != SN_MCAST_LEAVE)
            return SN_MCAST_UNSUPPORTED;
        memset(&mreq, 0, sizeof(mreq));
        memcpy(&mreq.ipv6mr_multiaddr, group, 16);
        mreq.ipv6mr_interface = ifIndex;
        return SN_SETSOCKOPT(fd, IPPROTO_IPV6,
                             op == SN_MCAST_JOIN ? IPV6_JOIN_GROUP
                                                 : IPV6_LEAVE_GROUP,
                             &mreq, sizeof(mreq));
    }
#ifdef MCAST_JOIN_GROUP
    (void)ifAddr4;
    if (op == SN_MCAST_JOIN || op == SN_MCAST_LEAVE) {
        struct group_req gr;
        memset(&gr, 0, sizeof(gr));
        gr.gr_interface = ifIndex;
        sn_fill(&gr.gr_group, group, addrLen);
        int name = op == SN_MCAST_JOIN ? MCAST_JOIN_GROUP : MCAST_LEAVE_GROUP;
        return SN_SETSOCKOPT(fd, level, name, &gr, sizeof(gr));
    }
#ifdef MCAST_JOIN_SOURCE_GROUP
    {
        struct group_source_req gsr;
        int name;
        memset(&gsr, 0, sizeof(gsr));
        gsr.gsr_interface = ifIndex;
        sn_fill(&gsr.gsr_group, group, addrLen);
        sn_fill(&gsr.gsr_source, source, addrLen);
        switch (op) {
        case SN_MCAST_JOIN_SOURCE:
            name = MCAST_JOIN_SOURCE_GROUP;
            break;
        case SN_MCAST_LEAVE_SOURCE:
            name = MCAST_LEAVE_SOURCE_GROUP;
            break;
        case SN_MCAST_BLOCK:
            name = MCAST_BLOCK_SOURCE;
            break;
        case SN_MCAST_UNBLOCK:
            name = MCAST_UNBLOCK_SOURCE;
            break;
        default:
            SN_SET_EINVAL();
            return -1;
        }
        return SN_SETSOCKOPT(fd, level, name, &gsr, sizeof(gsr));
    }
#else
    return SN_MCAST_UNSUPPORTED;
#endif
#else /* no RFC 3678 protocol-independent API */
    if (addrLen == 16) {
        struct ipv6_mreq mreq;
        if (op != SN_MCAST_JOIN && op != SN_MCAST_LEAVE)
            return SN_MCAST_UNSUPPORTED;
        memset(&mreq, 0, sizeof(mreq));
        memcpy(&mreq.ipv6mr_multiaddr, group, 16);
        mreq.ipv6mr_interface = ifIndex;
        return SN_SETSOCKOPT(
            fd, level, op == SN_MCAST_JOIN ? IPV6_JOIN_GROUP : IPV6_LEAVE_GROUP,
            &mreq, sizeof(mreq));
    }
    if (op == SN_MCAST_JOIN || op == SN_MCAST_LEAVE) {
        struct ip_mreq mreq;
        memset(&mreq, 0, sizeof(mreq));
        memcpy(&mreq.imr_multiaddr, group, 4);
        memcpy(&mreq.imr_interface, ifAddr4, 4);
        return SN_SETSOCKOPT(fd, level,
                             op == SN_MCAST_JOIN ? IP_ADD_MEMBERSHIP
                                                 : IP_DROP_MEMBERSHIP,
                             &mreq, sizeof(mreq));
    }
#ifdef IP_ADD_SOURCE_MEMBERSHIP
    {
        struct ip_mreq_source mreq;
        int name;
        memset(&mreq, 0, sizeof(mreq));
        memcpy(&mreq.imr_multiaddr, group, 4);
        memcpy(&mreq.imr_sourceaddr, source, 4);
        memcpy(&mreq.imr_interface, ifAddr4, 4);
        switch (op) {
        case SN_MCAST_JOIN_SOURCE:
            name = IP_ADD_SOURCE_MEMBERSHIP;
            break;
        case SN_MCAST_LEAVE_SOURCE:
            name = IP_DROP_SOURCE_MEMBERSHIP;
            break;
        case SN_MCAST_BLOCK:
            name = IP_BLOCK_SOURCE;
            break;
        case SN_MCAST_UNBLOCK:
            name = IP_UNBLOCK_SOURCE;
            break;
        default:
            SN_SET_EINVAL();
            return -1;
        }
        return SN_SETSOCKOPT(fd, level, name, &mreq, sizeof(mreq));
    }
#else
    return SN_MCAST_UNSUPPORTED;
#endif
#endif
}

#endif
