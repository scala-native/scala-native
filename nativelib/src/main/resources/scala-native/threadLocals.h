#ifndef SCALANATIVE_THREAD_LOCALS_H
#define SCALANATIVE_THREAD_LOCALS_H

#ifndef SCALANATIVE_MULTITHREADING_ENABLED
#define SN_ThreadLocal
#else
#if __STDC_VERSION__ >= 201112L
// TODO Use tls_model hints when building application, but not when creating
// library #define TLS_MODEL_ATTR __attribute__((tls_model("local-exec")))
#define SN_ThreadLocal _Thread_local
#elif defined(_MSC_VER)
#define SN_ThreadLocal __declspec(thread)
#elif defined(__GNUC__) || defined(__clang__)
#define SN_ThreadLocal __thread
#else
#error Unable to create thread local storage
#endif
#endif // SCALANATIVE_MULTITHREADING_ENABLED

// Under LTO, a thread-local address inlined into a Scala function could be
// reused after a continuation resumes on another thread (#5149)
#if defined(SCALANATIVE_LTO_ENABLED) &&                                        \
    defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                             \
    (defined(__SCALANATIVE_DELIMCC_ONESHOT) ||                                 \
     defined(__SCALANATIVE_DELIMCC_MULTISHOT))
#define SN_THREAD_LOCALS_OUT_OF_LINE
#endif

/* Usage:
 *   SN_THREAD_LOCAL_DECLARE(int, depth); // in a header, if shared
 *   SN_THREAD_LOCAL_DEFINE(SN_ThreadLocal, static, int, depth, 0);
 *   #define depth SN_THREAD_LOCAL(depth)
 * `name` may already be a macro here, so it is only used with ##.
 */
#ifdef SN_THREAD_LOCALS_OUT_OF_LINE
#define SN_THREAD_LOCAL_DECLARE(type, name)                                    \
    extern SN_ThreadLocal type name##_storage;                                 \
    type *name##_threadLocal(void)
// Volatile keeps LLVM from merging the calls around a suspend
#define SN_THREAD_LOCAL_DEFINE(threadLocal, linkage, type, name, ...)          \
    linkage threadLocal type name##_storage = __VA_ARGS__;                     \
    linkage __attribute__((noinline)) type *name##_threadLocal(void) {         \
        type *volatile address = &name##_storage;                              \
        return address;                                                        \
    }
#define SN_THREAD_LOCAL(name) (*name##_threadLocal())
#else
#define SN_THREAD_LOCAL_DECLARE(type, name)                                    \
    extern SN_ThreadLocal type name##_storage
#define SN_THREAD_LOCAL_DEFINE(threadLocal, linkage, type, name, ...)          \
    linkage threadLocal type name##_storage = __VA_ARGS__
#define SN_THREAD_LOCAL(name) name##_storage
#endif

// Direct access, only for code that runs inside a function that is never
// inlined into Scala code, such as GC_ALLOC_INLINE entry points
#define SN_THREAD_LOCAL_DIRECT(name) name##_storage

#endif // SCALANATIVE_THREAD_LOCALS_H
