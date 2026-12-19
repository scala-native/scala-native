#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED)
#ifdef _WIN32
#include <windows.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

/* Overlapped reads and writes whose completions go to an IO completion port.
 * One request is an OVERLAPPED followed by its data buffer, freed by the
 * caller once the completion was dequeued (the kernel writes to both until
 * then).
 */

typedef struct {
    OVERLAPPED ov;
    char data[];
} sn_overlapped_op;

void *scalanative_win_ov_new(int capacity) {
    return malloc(sizeof(sn_overlapped_op) + capacity);
}

void scalanative_win_ov_free(void *op) { free(op); }

char *scalanative_win_ov_data(void *op) {
    return ((sn_overlapped_op *)op)->data;
}

/* The Win32 error of a dequeued request, 0 on success. */
int scalanative_win_ov_error(int64_t handle, void *op) {
    OVERLAPPED *ov = &((sn_overlapped_op *)op)->ov;
    DWORD bytes = 0;
    if (GetOverlappedResult((HANDLE)(intptr_t)handle, ov, &bytes, FALSE))
        return 0;
    return (int)GetLastError();
}

int scalanative_win_ov_associate(int64_t handle, int64_t port, int64_t key) {
    if (CreateIoCompletionPort((HANDLE)(intptr_t)handle, (HANDLE)(intptr_t)port,
                               (ULONG_PTR)key, 0) == NULL)
        return (int)GetLastError();
    return 0;
}

/* Starts a read of up to `len` bytes into the request's buffer; 0 when its
 * completion will be queued, else the Win32 error (no completion then).
 */
int scalanative_win_ov_read(int64_t handle, void *op, int len) {
    sn_overlapped_op *o = (sn_overlapped_op *)op;
    memset(&o->ov, 0, sizeof(o->ov));
    if (ReadFile((HANDLE)(intptr_t)handle, o->data, (DWORD)len, NULL, &o->ov))
        return 0;
    DWORD err = GetLastError();
    return err == ERROR_IO_PENDING ? 0 : (int)err;
}

int scalanative_win_ov_write(int64_t handle, void *op, int len) {
    sn_overlapped_op *o = (sn_overlapped_op *)op;
    memset(&o->ov, 0, sizeof(o->ov));
    if (WriteFile((HANDLE)(intptr_t)handle, o->data, (DWORD)len, NULL, &o->ov))
        return 0;
    DWORD err = GetLastError();
    return err == ERROR_IO_PENDING ? 0 : (int)err;
}

void scalanative_win_ov_cancel(int64_t handle) {
    CancelIoEx((HANDLE)(intptr_t)handle, NULL);
}

/* Bytes that can be read from a pipe without waiting, or -1 with the error in
 * `err`.
 */
int scalanative_win_pipe_available(int64_t handle, int *err) {
    DWORD avail = 0;
    if (PeekNamedPipe((HANDLE)(intptr_t)handle, NULL, 0, NULL, &avail, NULL))
        return avail > INT32_MAX ? INT32_MAX : (int)avail;
    *err = (int)GetLastError();
    return -1;
}

/* A pipe whose `parent` end (the server, overlapped, not inherited) is read
 * by the parent if `parentReads`, and whose `child` end (synchronous,
 * inheritable) the child gets. Returns 0 or the Win32 error.
 */
int scalanative_win_pipe_create(const wchar_t *name, int parentReads,
                                int64_t *parent, int64_t *child) {
    DWORD access = (parentReads ? PIPE_ACCESS_INBOUND : PIPE_ACCESS_OUTBOUND) |
                   FILE_FLAG_OVERLAPPED | FILE_FLAG_FIRST_PIPE_INSTANCE;
    HANDLE server = CreateNamedPipeW(name, access,
                                     PIPE_TYPE_BYTE | PIPE_READMODE_BYTE |
                                         PIPE_WAIT | PIPE_REJECT_REMOTE_CLIENTS,
                                     1, 65536, 65536, 0, NULL);
    if (server == INVALID_HANDLE_VALUE)
        return (int)GetLastError();
    SECURITY_ATTRIBUTES sa;
    sa.nLength = sizeof(sa);
    sa.lpSecurityDescriptor = NULL;
    sa.bInheritHandle = TRUE;
    HANDLE client =
        CreateFileW(name, parentReads ? GENERIC_WRITE : GENERIC_READ, 0, &sa,
                    OPEN_EXISTING, 0, NULL);
    if (client == INVALID_HANDLE_VALUE) {
        DWORD err = GetLastError();
        CloseHandle(server);
        return (int)err;
    }
    *parent = (int64_t)(intptr_t)server;
    *child = (int64_t)(intptr_t)client;
    return 0;
}

#endif // _WIN32
#endif
