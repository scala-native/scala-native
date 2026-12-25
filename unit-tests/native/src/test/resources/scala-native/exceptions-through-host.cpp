#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <exception>

typedef void (*Callback)(int);

struct Counter {
    int *count;
    ~Counter() { ++*count; }
};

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

int scalanative_test_eh_uncaught(void) { return std::uncaught_exceptions(); }
}
#endif
