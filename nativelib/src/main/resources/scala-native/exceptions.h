/* Public API for host code handling Scala exceptions (#3595).
 *
 * A Scala exception escaping an exported method or a Scala function pointer
 * unwinds into the host. A C++ host catches it with catch (...), under both
 * the C++ exceptions and the default unwinder backend:
 *
 *   try {
 *       mylib_run();
 *   } catch (...) {
 *       char *description =
 *           scalanative_exception_describe(scalanative_current_exception(), 1);
 *       fprintf(stderr, "%s\n", description ? description : "unknown");
 *       free(description);
 *   }
 */
#ifndef SCALANATIVE_EXCEPTIONS_H
#define SCALANATIVE_EXCEPTIONS_H
#ifdef __cplusplus
extern "C" {
#endif

/* The runtime defines SCALANATIVE_EXCEPTIONS_EXPORT to export these functions
 * from shared libraries; host code sees plain declarations. */
#if !defined(SCALANATIVE_EXCEPTIONS_EXPORT)
#define SCALANATIVE_EXCEPTIONS_API
#elif defined(_WIN32)
#define SCALANATIVE_EXCEPTIONS_API __declspec(dllexport)
#else
#define SCALANATIVE_EXCEPTIONS_API __attribute__((visibility("default")))
#endif

/* Returns the Scala exception (a java.lang.Throwable) being handled on the
 * current thread by a host catch block, or NULL. The pointer is opaque and
 * stays valid until the catch block ends: keep its description, not the
 * pointer. Call it directly in the catch (...) block handling the Scala
 * exception. With C++ exceptions, and on Windows, it returns NULL when the
 * innermost handled exception is not a Scala exception. The default unwinder
 * cannot see which exception the host handles: it returns the Scala exception
 * most recently thrown into the host on this thread that is not released yet,
 * also before the catch block is entered or within a nested catch of a C++
 * exception. */
SCALANATIVE_EXCEPTIONS_API void *scalanative_current_exception(void);

/* Describes a Scala exception as its toString(), followed by its stack trace
 * when withStackTrace is nonzero. Returns a NUL-terminated UTF-8 string
 * allocated with malloc, to be released with free, or NULL if exception is
 * NULL or the description failed. Can be called from any thread, it enters
 * managed execution when needed. */
SCALANATIVE_EXCEPTIONS_API char *
scalanative_exception_describe(void *exception, int withStackTrace);

#ifdef __cplusplus
}
#endif
#endif
