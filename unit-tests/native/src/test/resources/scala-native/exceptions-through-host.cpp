#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <cstdlib>
#include <exception>

typedef void (*Callback)(int);

struct Counter {
    int *count;
    ~Counter() { ++*count; }
};

template <typename F> static DWORD WINAPI threadMain(void *body) {
    (*static_cast<F *>(body))();
    delete static_cast<F *>(body);
    return 0;
}

template <typename F>
static bool runOnThread(F body, DWORD timeout = INFINITE) {
    HANDLE thread =
        CreateThread(nullptr, 0, threadMain<F>, new F(body), 0, nullptr);
    if (thread == nullptr)
        abort();
    bool finished = WaitForSingleObject(thread, timeout) == WAIT_OBJECT_0;
    CloseHandle(thread);
    return finished;
}

extern "C" {
void scalanative_test_eh_destructor(Callback fn, int arg, int *count) {
    Counter counter{count};
    fn(arg);
}

void scalanative_test_eh_rethrow(Callback fn, int arg) {
    try {
        fn(arg);
    } catch (...) {
        throw;
    }
}

void scalanative_test_eh_call_in_catch(Callback fn, Callback inCatch, int arg) {
    try {
        fn(arg);
    } catch (...) {
        inCatch(arg);
        throw;
    }
}

// Stale stack slots left by the throw would keep the exception alive
__declspec(noinline) static void callDeep(Callback fn, int arg) {
    char padding[64 * 1024];
    __asm__ volatile("" : : "r"(padding) : "memory");
    fn(arg);
}

// The saved exception is a copy outside of the stack
void scalanative_test_eh_rethrow_saved(Callback fn, Callback between, int arg) {
    std::exception_ptr saved;
    try {
        callDeep(fn, arg);
    } catch (...) {
        saved = std::current_exception();
    }
    between(arg);
    std::rethrow_exception(saved);
}

int scalanative_test_eh_catch_all(Callback fn, int arg) {
    try {
        fn(arg);
    } catch (...) {
        return 1;
    }
    return 0;
}

int scalanative_test_eh_except(Callback fn, int arg) {
    __try {
        fn(arg);
    } __except (EXCEPTION_EXECUTE_HANDLER) {
        return 1;
    }
    return 0;
}

void scalanative_test_eh_finally(Callback fn, int arg, int *count) {
    __try {
        fn(arg);
    } __finally {
        ++*count;
    }
}

void scalanative_test_eh_throw_int(int value) { throw value; }

int scalanative_test_eh_catch_int(Callback fn, int arg) {
    try {
        fn(arg);
    } catch (int value) {
        return value;
    }
    return -1;
}

void scalanative_test_eh_rethrow_current(void) { throw; }

// The stack of a host thread is not scanned outside of Scala code
void scalanative_test_eh_handled_in_catch(Callback fn, Callback inCatch,
                                          Callback between, int arg) {
    runOnThread([=] {
        try {
            fn(arg);
        } catch (...) {
            inCatch(arg);
            runOnThread([=] { between(arg); });
            inCatch(arg);
        }
    });
}

struct WaitingCleanup {
    Callback fn;
    int arg;
    int *finished;
    ~WaitingCleanup() {
        *finished = runOnThread([run = fn, i = arg] { run(i); }, 10000);
    }
};

void scalanative_test_eh_cleanup_waits(Callback fn, Callback inCleanup, int arg,
                                       int *finished) {
    WaitingCleanup cleanup{inCleanup, arg, finished};
    fn(arg);
}

int scalanative_test_eh_uncaught(void) { return std::uncaught_exceptions(); }
}
#endif
