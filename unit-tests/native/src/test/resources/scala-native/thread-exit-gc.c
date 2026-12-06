#if defined(_WIN32) && defined(SCALANATIVE_MULTITHREADING_ENABLED)
#define WIN32_LEAN_AND_MEAN
#include <windows.h>

extern HANDLE scalanative_GC_CreateThread(LPSECURITY_ATTRIBUTES, SIZE_T,
                                          LPTHREAD_START_ROUTINE, void *, DWORD,
                                          DWORD *);
extern void scalanative_GC_collect(void);
extern void scalanative_GC_set_mutator_thread_state(int state);

static DWORD WINAPI exitWithoutReturning(void *unused) {
    (void)unused;
    ExitThread(0);
}

// As from a blocking extern call: its stack would be scanned once released.
static DWORD WINAPI exitWhileUnmanaged(void *unused) {
    (void)unused;
    scalanative_GC_set_mutator_thread_state(1);
    ExitThread(0);
}

static DWORD WINAPI collect(void *unused) {
    (void)unused;
    scalanative_GC_collect();
    return 0;
}

static int runAndWait(LPTHREAD_START_ROUTINE routine, DWORD timeoutMs) {
    HANDLE thread =
        scalanative_GC_CreateThread(NULL, 0, routine, NULL, 0, NULL);
    if (thread == NULL)
        return (int)GetLastError();
    DWORD result = WaitForSingleObject(thread, timeoutMs);
    CloseHandle(thread);
    return result == WAIT_OBJECT_0 ? 0 : -1;
}

// 0 on success, -1 when the collection did not finish in time.
int scalanative_test_collect_after_exit_thread(int threads) {
    for (int i = 0; i < threads; i++) {
        int result = runAndWait(
            i % 2 == 0 ? exitWithoutReturning : exitWhileUnmanaged, INFINITE);
        if (result != 0)
            return result;
    }
    // A collection waiting for a dead mutator never finishes.
    return runAndWait(collect, 30000);
}
#else
int scalanative_test_collect_after_exit_thread(int threads) {
    (void)threads;
    return 0;
}
#endif
