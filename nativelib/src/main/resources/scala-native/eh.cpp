#if defined(SCALANATIVE_USING_CPP_EXCEPTIONS)

#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <exception>
#include <memory>
#include <mutex>
#define SCALANATIVE_EXCEPTIONS_EXPORT
#include "exceptions.h"
#include "externalThreads.h"
#include "string_constants.h"
extern "C" {
// Keep this translation unit independent of the collector's C-only headers.
bool scalanative_externalGC_addRoots(void *low, void *high);
void scalanative_GC_remove_roots(void *low, void *high);
void scalanative_externalGC_admit(void);
char *scalanative_Throwable_describe(void *exception, int withStackTrace);
}

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
#include "delimcc_multishot.h"
#endif

// Scala Native compiles Scala's exception in C++-compatible
// manner under the hood. Every exception thrown on the Scala
// side is wrapped into ExceptionWrapper and only
// ExceptionWrapper-based exceptions can be caught by
// Scala code. We currently do not support catching arbitrary
// C++ exceptions.

typedef void *Exception;
typedef void (*OnCatchHandler)(Exception);
extern "C" OnCatchHandler
scalanative_Throwable_onCatchHandler(Exception exception);

#if !defined(_WIN32)
#include "unwind.h"
// Link the whole _Unwind_* API from a static library: a host linked with
// libgcc_s would otherwise mix both unwinders and terminate (#3893).
__attribute__((used)) static void *const scalanative_unwind_api =
    (void *)&_Unwind_GetIPInfo;
#endif

namespace scalanative {
class ExceptionWrapper : public std::exception {
  public:
    ExceptionWrapper(Exception _obj) : obj(_obj) {}
    ExceptionWrapper(Exception _obj, bool root) : obj(_obj), rooted(root) {
        addRoot();
    }
    ExceptionWrapper(const ExceptionWrapper &other)
        : std::exception(other), obj(other.obj), rooted(other.rooted),
          message(other.message) {
        addRoot();
    }
    ~ExceptionWrapper() override {
        if (rooted)
            scalanative_GC_remove_roots(&obj, &obj + 1);
    }

    // The Throwable's toString() once the exception left Scala code (#3595)
    const char *what() const noexcept override {
        return message ? message.get()
                       : "scalanative::ExceptionWrapper (Scala exception)";
    }

    // Must be called in managed state, what() may be called outside of it
    void captureMessage() noexcept {
        try {
            message.reset(scalanative_Throwable_describe(obj, 0), free);
        } catch (...) {
            // Out of memory, what() stays generic
        }
    }

    // Only exceptions leaving Scala code through a guarded entry are rooted
    bool leftManaged() const noexcept { return rooted; }

    Exception obj;

  private:
    bool rooted = false;
    std::shared_ptr<const char> message;
    void addRoot() {
        if (rooted && !scalanative_externalGC_addRoots(&obj, &obj + 1)) {
            fprintf(stderr, "Scala Native external thread: exception root "
                            "allocation failure\n");
            std::abort();
        }
    }
};
} // namespace scalanative

extern "C" {
/*
 * Process-wide std::terminate handler, installed when the runtime is loaded.
 * It handles scalanative::ExceptionWrapper and defers everything else to the
 * previously installed handler.
 *
 * An uncaught Scala exception is reported with its stack trace, like the C
 * unwinder does, instead of the opaque "std::exception" (#3595).
 *
 * With multishot continuations, an exception not caught in a resumed body
 * reaches std::terminate, as the C++ unwinder cannot cross the longjmp
 * boundary of the copied stack. It is then passed on to the resumer, or to
 * the enclosing boundary handler, instead. The handler is reinstalled on each
 * resume in case the host replaced it.
 */
static void scalanative_terminate_handler();
static std::atomic<std::terminate_handler> previous_terminate_handler{nullptr};

static std::mutex terminate_handler_install_lock;

// Idempotent: chains whatever handler is installed when called. The chained
// handler is recorded before ours is published, and corrected if the host
// replaced it meanwhile. Installers are serialized, but host calls to
// std::set_terminate cannot be synchronized with, so a termination racing
// with both may still forward to the handler the host just replaced.
void scalanative_terminate_handler_install(void) {
    std::lock_guard<std::mutex> guard(terminate_handler_install_lock);
    std::terminate_handler current = std::get_terminate();
    if (current == scalanative_terminate_handler)
        return;
    previous_terminate_handler.store(current);
    std::terminate_handler displaced =
        std::set_terminate(scalanative_terminate_handler);
    if (displaced != current && displaced != scalanative_terminate_handler)
        previous_terminate_handler.store(displaced);
}

namespace {
struct TerminateHandlerInstaller {
    TerminateHandlerInstaller() { scalanative_terminate_handler_install(); }
} terminate_handler_installer;
} // namespace

static void report_uncaught_exception(scalanative::ExceptionWrapper &e) {
    // The stack was not unwound, describe it in managed state
    bool enter = e.leftManaged();
    scalanative_thread_scope_t scope =
        enter ? scalanative_enter_managed_automatic() : 0;
    char *trace = scalanative_Throwable_describe(e.obj, 1);
    if (enter)
        scalanative_leave_managed(scope);

    fflush(stdout);
    fprintf(stderr,
            SN_FATAL_ERROR_MSG("Failed to throw exception, not found a valid "
                               "catch handler for exception when unwinding "
                               "execution stack.\n"));
    fprintf(stderr, "%s\n", trace ? trace : e.what());
    fflush(stderr);
    free(trace);
}

static void scalanative_terminate_handler() {
    std::exception_ptr eptr = std::current_exception();
    if (eptr != nullptr) {
        try {
            std::rethrow_exception(eptr);
        } catch (scalanative::ExceptionWrapper &e) {
#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
            ContinuationExceptionHandler ceh =
                scalanative_continuation_exception_handler();
            if (ceh.env != NULL && ceh.exception_slot != NULL) {
                jmp_buf *env = ceh.env;
                *ceh.exception_slot = e.obj;
                scalanative_continuation_exception_handler_clear();
                SN_CONTINUATION_LONGJMP(*env, 1);
            }
            if (scalanative_continuation_exception_escape(e.obj))
                __builtin_unreachable();
#endif
            report_uncaught_exception(e);
        } catch (...) {
            /* not our exception, fall through */
        }
    }
    // A chained handler may chain back to us, do not loop
    static thread_local bool chaining = false;
    std::terminate_handler previous = previous_terminate_handler.load();
    if (previous && !chaining) {
        chaining = true;
        previous();
    }
    std::abort();
}

#if defined(SCALANATIVE_WINDOWS_LANDING_PADS)
// Used by platform/windows/personality.cpp
void *scalanative_ExceptionWrapper_release(void *wrapper) {
    auto *exception = static_cast<scalanative::ExceptionWrapper *>(wrapper);
    // The exception may lose its root, make its stack slots visible to the GC
    scalanative_externalGC_admit();
    void *obj = exception->obj;
    exception->~ExceptionWrapper();
    return obj;
}
void scalanative_throw_cxx(void *obj) {
#else
void scalanative_throw(void *obj) {
#endif
    throw scalanative::ExceptionWrapper(obj);
}
[[noreturn]] void
scalanative_leave_managed_and_throw(scalanative_thread_scope_t scope,
                                    void *obj) {
    scalanative::ExceptionWrapper exception(obj, true);
    exception.captureMessage();
    scalanative_leave_managed(scope);
    throw exception;
}
// Part of the public API (exceptions.h), exported by its declaration
void *scalanative_current_exception(void) {
    std::exception_ptr eptr = std::current_exception();
    if (eptr == nullptr)
        return nullptr;
    try {
        std::rethrow_exception(eptr);
    } catch (scalanative::ExceptionWrapper &e) {
        return e.obj;
    } catch (...) {
    }
    return nullptr;
}
size_t scalanative_Throwable_sizeOfExceptionWrapper() { return 0; }
void scalanative_Exception_onCatch(Exception self) {
    scalanative_externalGC_admit();
    if (self) {
        OnCatchHandler handler = scalanative_Throwable_onCatchHandler(self);
        if (handler)
            handler(self);
    }
}
}
#endif
