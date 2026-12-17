#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#endif

// Returns 0 when an exception escaped `fn` into the catch-all handler.
int scalanative_test_call_in_catch_all_frame(void (*fn)(void)) {
#ifdef _WIN32
    __try {
        fn();
    } __except (EXCEPTION_EXECUTE_HANDLER) {
        return 0;
    }
#else
    fn();
#endif
    return 1;
}
