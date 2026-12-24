#if defined(SCALANATIVE_COMPILE_ALWAYS) || defined(__SCALANATIVE_POSIX_STDLIB)
#if !defined(_WIN32)
#include <stdlib.h>

// NetBSD renames unsetenv in <stdlib.h>: the plain symbol is a compatibility
// version returning void.
int scalanative_unsetenv(const char *name) { return unsetenv(name); }

#endif // !_WIN32
#endif
