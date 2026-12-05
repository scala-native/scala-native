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

/* Returns the Scala exception (a java.lang.Throwable) being handled on the
 * current thread by the innermost host catch block, or NULL if that exception
 * did not come from Scala. The pointer is opaque and stays valid until the
 * catch block ends: keep its description, not the pointer. */
void *scalanative_current_exception(void);

/* Describes a Scala exception as its toString(), followed by its stack trace
 * when withStackTrace is nonzero. Returns a NUL-terminated UTF-8 string
 * allocated with malloc, to be released with free, or NULL if exception is
 * NULL or the description failed. Can be called from any thread, it enters
 * managed execution when needed. */
char *scalanative_exception_describe(void *exception, int withStackTrace);

#ifdef __cplusplus
}
#endif
#endif
