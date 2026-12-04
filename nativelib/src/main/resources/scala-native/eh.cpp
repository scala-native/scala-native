#if defined(SCALANATIVE_USING_CPP_EXCEPTIONS)

#include <cstdlib>
#include <exception>
#include <memory>
#include <mutex>
#include "externalThreads.h"
#include "string_constants.h"
extern "C" {
// Keep this translation unit independent of the collector's C-only headers.
bool scalanative_externalGC_addRoots(void *low, void *high);
void scalanative_GC_remove_roots(void *low, void *high);
void scalanative_externalGC_admit(void);
// Returns a malloc-allocated string (or NULL), never throws. Must be called
// while the current thread is in managed state.
char *scalanative_Throwable_describe(void *exception, int withStackTrace);
}
#include <cstdio>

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
// Text describing a Scala exception, produced while the throwing thread was
// still in managed state, so that it can be read from code that is not.
struct ExceptionDescription {
    char *message = nullptr;    // Throwable.toString()
    char *stackTrace = nullptr; // toString() followed by the stack trace
    ~ExceptionDescription() {
        free(message);
        free(stackTrace);
    }
};

class ExceptionWrapper : public std::exception {
  public:
    ExceptionWrapper(Exception _obj) : obj(_obj) {}
    ExceptionWrapper(Exception _obj, bool root) : obj(_obj), rooted(root) {
        addRoot();
    }
    ExceptionWrapper(const ExceptionWrapper &other)
        : std::exception(other), obj(other.obj), rooted(other.rooted),
          escaped(other.escaped), description(other.description) {
        addRoot();
    }
    ~ExceptionWrapper() override {
        if (rooted)
            scalanative_GC_remove_roots(&obj, &obj + 1);
    }

    // Describes the Scala exception for C++ code, e.g. a host catching
    // std::exception or the default std::terminate handler (#3595).
    const char *what() const noexcept override {
        if (description && description->message)
            return description->message;
        return "scalanative::ExceptionWrapper (Scala exception)";
    }

    // Marks the exception as leaving Scala code and captures the description
    // of the wrapped Throwable. Must be called while the current thread is
    // still in managed state; afterwards Scala code must not be called for it.
    void leaveManaged() noexcept {
        escaped = true;
        if (description)
            return;
        try {
            auto desc = std::make_shared<ExceptionDescription>();
            desc->message = scalanative_Throwable_describe(obj, 0);
            desc->stackTrace = scalanative_Throwable_describe(obj, 1);
            description = desc;
        } catch (...) {
            // Out of memory: keep the generic description
        }
    }

    // True once the exception left Scala code through a guarded entry point
    bool hasLeftManaged() const noexcept { return escaped; }

    const char *stackTrace() const noexcept {
        return description ? description->stackTrace : nullptr;
    }

    Exception obj;

  private:
    bool rooted = false;
    bool escaped = false;
    std::shared_ptr<const ExceptionDescription> description;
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
 * Process-wide std::terminate handler, installed once when the runtime is
 * loaded. It only acts on scalanative::ExceptionWrapper and otherwise defers
 * to the handler that was installed before it.
 *
 * An uncaught Scala exception reaches std::terminate without the stack being
 * unwound: either no C++ handler was found while it was thrown from Scala
 * code (the thread is still in managed state), or it left Scala through a
 * guarded entry point and was never caught by the host (its description was
 * captured before leaving managed state). Report it like the C unwinder does
 * instead of the opaque "std::exception" message (#3595).
 *
 * With multishot continuations (C++): when a resumed body throws
 * scalanative::ExceptionWrapper and no handler in the continuation catches it,
 * the C++ unwinder cannot cross the longjmp boundary (resumed code runs on a
 * copied stack), so it runs out of frames and calls std::terminate(). When
 * we're in a continuation-resume context
 * (scalanative_continuation_exception_handler set by delimcc.c), the handler
 * longjmps to the resumer instead of terminating; otherwise it tries
 * scalanative_continuation_exception_escape, which longjmps to the enclosing
 * boundary handler if one exists.
 */
static std::terminate_handler previous_terminate_handler = nullptr;
static std::once_flag terminate_handler_once;

static void report_uncaught_exception(scalanative::ExceptionWrapper &e) {
    fflush(stdout);
    fprintf(stderr,
            SN_FATAL_ERROR_MSG("Uncaught Scala exception, not found a valid "
                               "catch handler for exception when unwinding "
                               "execution stack.\n"));
    if (const char *trace = e.stackTrace())
        fprintf(stderr, "%s\n", trace);
    else if (!e.hasLeftManaged() && e.obj != nullptr) {
        // It never left Scala code: the stack was not unwound and the thread
        // is still in the state it was thrown in. Describing never throws.
        char *trace = scalanative_Throwable_describe(e.obj, 1);
        fprintf(stderr, "%s\n", trace ? trace : e.what());
        free(trace);
    } else
        // Left Scala code but could not be described: do not call into Scala
        fprintf(stderr, "%s\n", e.what());
    fflush(stdout);
    fflush(stderr);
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
    if (previous_terminate_handler)
        previous_terminate_handler();
    std::abort();
}

static void scalanative_terminate_handler_install() {
    std::call_once(terminate_handler_once, []() {
        previous_terminate_handler =
            std::set_terminate(scalanative_terminate_handler);
    });
}

namespace {
struct TerminateHandlerInstaller {
    TerminateHandlerInstaller() { scalanative_terminate_handler_install(); }
} terminate_handler_installer;
} // namespace

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
void scalanative_continuation_exception_terminate_handler_install(void) {
    scalanative_terminate_handler_install();
}
#endif

void scalanative_throw(void *obj) { throw scalanative::ExceptionWrapper(obj); }
[[noreturn]] void
scalanative_leave_managed_and_throw(scalanative_thread_scope_t scope,
                                    void *obj) {
    scalanative::ExceptionWrapper exception(obj, true);
    // The exception leaves Scala code: describe it while still in managed
    // state, the host may only see it through what() or std::terminate.
    exception.leaveManaged();
    scalanative_leave_managed(scope);
    throw exception;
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
