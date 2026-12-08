#include <stddef.h>
#define SCALANATIVE_EXCEPTIONS_EXPORT
#include "exceptions.h"
#include "externalThreads.h"

extern char *scalanative_Throwable_describe(void *exception,
                                            int withStackTrace);

// Part of the public API, exported by its declaration
char *scalanative_exception_describe(void *exception, int withStackTrace) {
    if (exception == NULL)
        return NULL;
    scalanative_thread_scope_t scope = scalanative_enter_managed_automatic();
    char *description =
        scalanative_Throwable_describe(exception, withStackTrace);
    scalanative_leave_managed(scope);
    return description;
}
