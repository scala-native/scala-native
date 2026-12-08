#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_NIO_WIN_IOCP)
#ifdef _WIN32
#include <winsock2.h>
#include <mswsock.h>
#include <windows.h>
#include <winternl.h>
#include <stdint.h>
#include <stdlib.h>

#pragma comment(lib, "ws2_32.lib")

/* Readiness of sockets through an IO completion port: each poll is one
 * IOCTL_AFD_POLL request on a handle to the AFD driver, which completes on the
 * port once the socket has one of the requested events. Wakeups are completion
 * packets posted to the port.
 */

#ifndef STATUS_PENDING
#define STATUS_PENDING ((NTSTATUS)0x00000103L)
#endif
#ifndef STATUS_CANCELLED
#define STATUS_CANCELLED ((NTSTATUS)0xC0000120L)
#endif
#ifndef FILE_OPEN
#define FILE_OPEN 0x00000001
#endif
#ifndef SIO_BASE_HANDLE
#define SIO_BASE_HANDLE 0x48000022
#endif
#ifndef SIO_BSP_HANDLE_SELECT
#define SIO_BSP_HANDLE_SELECT 0x4800001C
#endif
#ifndef SIO_BSP_HANDLE_POLL
#define SIO_BSP_HANDLE_POLL 0x4800001D
#endif

#define SN_IOCTL_AFD_POLL 0x00012024

typedef struct {
    HANDLE Handle;
    ULONG Events;
    NTSTATUS Status;
} sn_afd_poll_handle_info;

typedef struct {
    LARGE_INTEGER Timeout;
    ULONG NumberOfHandles;
    ULONG Exclusive;
    sn_afd_poll_handle_info Handles[1];
} sn_afd_poll_info;

/* One poll request. The IO_STATUS_BLOCK comes first: its address is the
 * request's OVERLAPPED pointer in the completion packet and for CancelIoEx.
 */
typedef struct {
    IO_STATUS_BLOCK iosb;
    sn_afd_poll_info info;
    int32_t handle;
    int32_t generation;
} sn_afd_op;

typedef NTSTATUS(NTAPI *sn_NtCreateFile)(PHANDLE, ACCESS_MASK,
                                         POBJECT_ATTRIBUTES, PIO_STATUS_BLOCK,
                                         PLARGE_INTEGER, ULONG, ULONG, ULONG,
                                         ULONG, PVOID, ULONG);
typedef NTSTATUS(NTAPI *sn_NtDeviceIoControlFile)(HANDLE, HANDLE,
                                                  PIO_APC_ROUTINE, PVOID,
                                                  PIO_STATUS_BLOCK, ULONG,
                                                  PVOID, ULONG, PVOID, ULONG);
typedef ULONG(NTAPI *sn_RtlNtStatusToDosError)(NTSTATUS);

static sn_NtCreateFile snNtCreateFile;
static sn_NtDeviceIoControlFile snNtDeviceIoControlFile;
static sn_RtlNtStatusToDosError snRtlNtStatusToDosError;

static int sn_load_ntdll(void) {
    if (snRtlNtStatusToDosError != NULL)
        return 1;
    HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
    if (ntdll == NULL)
        return 0;
    snNtCreateFile = (sn_NtCreateFile)GetProcAddress(ntdll, "NtCreateFile");
    snNtDeviceIoControlFile = (sn_NtDeviceIoControlFile)GetProcAddress(
        ntdll, "NtDeviceIoControlFile");
    sn_RtlNtStatusToDosError toDos = (sn_RtlNtStatusToDosError)GetProcAddress(
        ntdll, "RtlNtStatusToDosError");
    if (snNtCreateFile == NULL || snNtDeviceIoControlFile == NULL ||
        toDos == NULL)
        return 0;
    snRtlNtStatusToDosError = toDos;
    return 1;
}

int scalanative_win_iocp_create(int64_t *port) {
    HANDLE h = CreateIoCompletionPort(INVALID_HANDLE_VALUE, NULL, 0, 0);
    if (h == NULL)
        return (int)GetLastError();
    *port = (int64_t)(intptr_t)h;
    return 0;
}

int scalanative_win_afd_open(int64_t port, int64_t key, int64_t *afd) {
    if (!sn_load_ntdll())
        return ERROR_PROC_NOT_FOUND;
    static const WCHAR name[] = L"\\Device\\Afd\\ScalaNative";
    UNICODE_STRING path;
    path.Length = (USHORT)(sizeof(name) - sizeof(WCHAR));
    path.MaximumLength = (USHORT)sizeof(name);
    path.Buffer = (PWSTR)name;
    OBJECT_ATTRIBUTES attrs;
    attrs.Length = sizeof(attrs);
    attrs.RootDirectory = NULL;
    attrs.ObjectName = &path;
    attrs.Attributes = 0;
    attrs.SecurityDescriptor = NULL;
    attrs.SecurityQualityOfService = NULL;
    IO_STATUS_BLOCK iosb;
    HANDLE h = NULL;
    NTSTATUS st = snNtCreateFile(&h, SYNCHRONIZE, &attrs, &iosb, NULL, 0,
                                 FILE_SHARE_READ | FILE_SHARE_WRITE, FILE_OPEN,
                                 0, NULL, 0);
    if (st != 0)
        return (int)snRtlNtStatusToDosError(st);
    if (CreateIoCompletionPort(h, (HANDLE)(intptr_t)port, (ULONG_PTR)key, 0) ==
            NULL ||
        !SetFileCompletionNotificationModes(h, FILE_SKIP_SET_EVENT_ON_HANDLE)) {
        DWORD err = GetLastError();
        CloseHandle(h);
        return (int)err;
    }
    *afd = (int64_t)(intptr_t)h;
    return 0;
}

/* The base provider's socket under any layered providers: AFD only knows
 * those.
 */
int scalanative_win_socket_base(int64_t socket, int64_t *base) {
    static const DWORD ioctls[] = {SIO_BASE_HANDLE, SIO_BSP_HANDLE_SELECT,
                                   SIO_BSP_HANDLE_POLL};
    int err = 0;
    for (int i = 0; i < 3; i++) {
        SOCKET b = INVALID_SOCKET;
        DWORD bytes = 0;
        if (WSAIoctl((SOCKET)socket, ioctls[i], NULL, 0, &b, sizeof(b), &bytes,
                     NULL, NULL) != SOCKET_ERROR &&
            b != INVALID_SOCKET) {
            *base = (int64_t)b;
            return 0;
        }
        if (err == 0)
            err = WSAGetLastError();
    }
    return err;
}

void *scalanative_win_afd_op_new(int handle, int generation) {
    sn_afd_op *op = (sn_afd_op *)calloc(1, sizeof(sn_afd_op));
    if (op != NULL) {
        op->handle = handle;
        op->generation = generation;
    }
    return op;
}

void scalanative_win_afd_op_free(void *op) { free(op); }

int scalanative_win_afd_op_handle(void *op) {
    return ((sn_afd_op *)op)->handle;
}

int scalanative_win_afd_op_generation(void *op) {
    return ((sn_afd_op *)op)->generation;
}

/* The events the poll reported, 0 for none, or -1 if it was cancelled. */
int scalanative_win_afd_op_events(void *op) {
    sn_afd_op *o = (sn_afd_op *)op;
    NTSTATUS st = o->iosb.Status;
    if (st == STATUS_CANCELLED)
        return -1;
    if (st < 0)
        return 0x10; /* AFD_POLL_ABORT: the poll itself failed */
    if (o->info.NumberOfHandles == 0)
        return 0;
    return (int)o->info.Handles[0].Events;
}

/* Starts a poll; on success its completion is queued to the port later. */
int scalanative_win_afd_poll(int64_t afd, void *op, int64_t base, int events) {
    sn_afd_op *o = (sn_afd_op *)op;
    o->iosb.Status = STATUS_PENDING;
    o->iosb.Information = 0;
    o->info.Timeout.QuadPart = INT64_MAX;
    o->info.NumberOfHandles = 1;
    o->info.Exclusive = FALSE;
    o->info.Handles[0].Handle = (HANDLE)(intptr_t)base;
    o->info.Handles[0].Status = 0;
    o->info.Handles[0].Events = (ULONG)events;
    NTSTATUS st = snNtDeviceIoControlFile(
        (HANDLE)(intptr_t)afd, NULL, NULL, o, &o->iosb, SN_IOCTL_AFD_POLL,
        &o->info, sizeof(o->info), &o->info, sizeof(o->info));
    if (st == STATUS_PENDING || st >= 0)
        return 0;
    return (int)snRtlNtStatusToDosError(st);
}

/* Requests cancellation of a pending poll; its completion still arrives. */
void scalanative_win_afd_cancel(int64_t afd, void *op) {
    sn_afd_op *o = (sn_afd_op *)op;
    if (o->iosb.Status == STATUS_PENDING)
        CancelIoEx((HANDLE)(intptr_t)afd, (LPOVERLAPPED)&o->iosb);
}

void scalanative_win_afd_cancel_all(int64_t afd) {
    CancelIoEx((HANDLE)(intptr_t)afd, NULL);
}

int scalanative_win_iocp_entry_size(void) { return sizeof(OVERLAPPED_ENTRY); }

int64_t scalanative_win_iocp_entry_key(void *entries, int i) {
    return (int64_t)((OVERLAPPED_ENTRY *)entries)[i].lpCompletionKey;
}

void *scalanative_win_iocp_entry_overlapped(void *entries, int i) {
    return ((OVERLAPPED_ENTRY *)entries)[i].lpOverlapped;
}

int scalanative_win_iocp_entry_bytes(void *entries, int i) {
    return (int)((OVERLAPPED_ENTRY *)entries)[i].dwNumberOfBytesTransferred;
}

/* Dequeues up to `max` packets; a timeout is 0 packets, not an error. */
int scalanative_win_iocp_wait(int64_t port, void *entries, int max,
                              int timeoutMillis, int *count) {
    ULONG n = 0;
    DWORD timeout = timeoutMillis < 0 ? INFINITE : (DWORD)timeoutMillis;
    if (GetQueuedCompletionStatusEx((HANDLE)(intptr_t)port,
                                    (OVERLAPPED_ENTRY *)entries, (ULONG)max, &n,
                                    timeout, FALSE)) {
        *count = (int)n;
        return 0;
    }
    DWORD err = GetLastError();
    *count = 0;
    return err == WAIT_TIMEOUT ? 0 : (int)err;
}

int scalanative_win_iocp_post(int64_t port, int64_t key) {
    return PostQueuedCompletionStatus((HANDLE)(intptr_t)port, 0, (ULONG_PTR)key,
                                      NULL)
               ? 0
               : (int)GetLastError();
}

void scalanative_win_handle_close(int64_t handle) {
    CloseHandle((HANDLE)(intptr_t)handle);
}

#endif // _WIN32
#endif
