#include <stddef.h>
#include "exceptions.h"
#include "externalThreads.h"

extern char *scalanative_Throwable_describe(void *exception,
                                            int withStackTrace);

// Part of the public API, visible from shared libraries
#if defined(_WIN32)
#define SN_EXPORT __declspec(dllexport)
#else
#define SN_EXPORT __attribute__((visibility("default")))
#endif
SN_EXPORT char *scalanative_exception_describe(void *exception,
                                               int withStackTrace) {
    if (exception == NULL)
        return NULL;
    scalanative_thread_scope_t scope = scalanative_enter_managed_automatic();
    char *description =
        scalanative_Throwable_describe(exception, withStackTrace);
    scalanative_leave_managed(scope);
    return description;
}
