#ifndef SCALANATIVE_USING_CPP_EXCEPTIONS

#include <stdlib.h>
#include <stdio.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include "string_constants.h"
#include "unwind.h"
#include "externalThreads.h"
#include "externalThreadGC.h"
#define SCALANATIVE_EXCEPTIONS_EXPORT
#include "exceptions.h"
#include "gc/shared/GCHooks.h"
#include <stddef.h>
#include <stdatomic.h>
#include <pthread.h>

// Link the whole _Unwind_* API from a static library: a host linked with
// libgcc_s would otherwise mix both unwinders and terminate (#3893).
__attribute__((used)) static void *const scalanative_unwind_api =
    (void *)&_Unwind_GetIPInfo;

/* Land in the first handler without _Unwind_RaiseException's cleanup phase
 * (throwToFirstHandler). Not on ARM EHABI, whose personality steps frames
 * itself, nor with shadow stacks, which the cleanup phase pops frame by frame
 * (_LIBUNWIND_USE_CET/GCS), nor on NetBSD, whose frames lack CFI (unwind.c).
 */
#if (defined(__unix__) || defined(__APPLE__)) && !defined(__arm__) &&          \
    !defined(__NetBSD__) && !(defined(__CET__) && defined(__SHSTK__)) &&       \
    !defined(__ARM_FEATURE_GCS_DEFAULT)
#define SCALANATIVE_THROW_TO_FIRST_HANDLER
#include "platform/posix/libunwind/libunwind.h"
// Exported by libunwind, declared in its private libunwind_ext.h
extern int unw_resume_with_frames_walked(unw_cursor_t *, unsigned);
#if defined(__aarch64__) && defined(__linux__)
#include <sys/auxv.h>
#ifndef HWCAP2_MTE
#define HWCAP2_MTE (1 << 18)
#endif
#endif
#endif

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
#include "delimcc_multishot.h"
#include <setjmp.h>
#endif

typedef void *Exception;
typedef void (*OnCatchHandler)(Exception);

/*
 * Continuation exception escape: when _Unwind_RaiseException returns
 * _URC_END_OF_STACK (no handler found in the resumed stack), we longjmp to
 * the resumer (in delimcc.c) instead of aborting. delimcc.c sets
 * scalanative_continuation_exception_handler before resume and clears it after
 * longjmp or normal return. Local try/catch inside the continuation body still
 * runs (unwinding finds them first); we only escape when no handler was found.
 */
typedef struct ExceptionWrapper {
    Exception obj;
    // Not embedded in the Throwable: pooled or a HostException
    bool nativeAllocated;
    // Allocated as a HostException
    bool hostException;
    // In a block of acquirePooledWrapper
    bool pooled;
    atomic_bool inFlight;
    // Frame of the cleanup landing pad that may resume this raise
    _Atomic(void *) cleanupFrame;
    _Unwind_Exception unwindException;
} ExceptionWrapper;

// Recover the containing wrapper without assumptions about struct padding.
static inline ExceptionWrapper *
GetExceptionWrapper(_Unwind_Exception *unwindException) {
    char *base = (char *)unwindException;
    return (ExceptionWrapper *)(base -
                                offsetof(ExceptionWrapper, unwindException));
}

static _Thread_local ExceptionWrapper fallbackExceptionWrapper;

/* Wrappers for a Throwable thrown while its embedded one is in flight, as a
 * shared singleton thrown by several threads at once. They live in blocks that
 * are never freed and that a GC root provider scans: rooting a wrapper per
 * throw would take the lock of the GC roots, which serializes such throws. A
 * slot is taken through its inFlight flag. Each thread starts from a slot of
 * its own in the first block, padded to a cache line, so threads rarely share
 * one. When all are taken, a block is added. */
#define POOLED_WRAPPERS 64
typedef struct PooledWrapper {
    _Alignas(128) ExceptionWrapper wrapper;
} PooledWrapper;
typedef struct WrapperBlock {
    PooledWrapper slots[POOLED_WRAPPERS];
    struct WrapperBlock *_Atomic next;
} WrapperBlock;
static WrapperBlock *_Atomic firstWrapperBlock = NULL;
// Guards adding a block; lastWrapperBlock is only read under it
static pthread_mutex_t wrapperBlocksLock = PTHREAD_MUTEX_INITIALIZER;
static WrapperBlock *lastWrapperBlock = NULL;
static atomic_uint nextPooledWrapper = 0;
// The slot of the first block this thread starts from, POOLED_WRAPPERS if not
// chosen yet
static _Thread_local unsigned pooledWrapperHint = POOLED_WRAPPERS;

/* Takes a wrapper whose inFlight flag is clear. Reads the flag first: an
 * exchange on a wrapper in flight would only make the threads throwing it take
 * its cache line from each other. */
static inline bool tryClaimWrapper(ExceptionWrapper *wrapper) {
    return !atomic_load_explicit(&wrapper->inFlight, memory_order_relaxed) &&
           !atomic_exchange_explicit(&wrapper->inFlight, true,
                                     memory_order_acquire);
}

static void scanPooledWrappers(void *data, GC_ScanRangeFn *scan, void *ctx) {
    (void)data;
    for (WrapperBlock *block = atomic_load(&firstWrapperBlock); block != NULL;
         block = atomic_load(&block->next))
        for (unsigned i = 0; i < POOLED_WRAPPERS; i++) {
            Exception *obj = &block->slots[i].wrapper.obj;
            scan(ctx, obj, obj + 1);
        }
}

// Takes a free slot of `block` or of the blocks after it, NULL if none
static ExceptionWrapper *claimInBlocks(WrapperBlock *block) {
    for (; block != NULL;
         block = atomic_load_explicit(&block->next, memory_order_acquire))
        for (unsigned i = 0; i < POOLED_WRAPPERS; i++)
            if (tryClaimWrapper(&block->slots[i].wrapper))
                return &block->slots[i].wrapper;
    return NULL;
}

/* Takes a slot freed or added since the caller found none, else adds a block
 * and takes its first slot. */
static ExceptionWrapper *addWrapperBlock(void) {
    pthread_mutex_lock(&wrapperBlocksLock);
    ExceptionWrapper *taken = claimInBlocks(
        atomic_load_explicit(&firstWrapperBlock, memory_order_acquire));
    if (taken != NULL) {
        pthread_mutex_unlock(&wrapperBlocksLock);
        return taken;
    }
    WrapperBlock *block = NULL;
    if (posix_memalign((void **)&block, _Alignof(WrapperBlock),
                       sizeof(WrapperBlock)) != 0 ||
        (lastWrapperBlock == NULL &&
         !scalanative_GC_add_root_provider(scanPooledWrappers, NULL))) {
        fprintf(stderr, "%s Failed to allocate exception wrappers\n",
                SN_FATAL_ERROR_PREFIX);
        abort();
    }
    memset(block, 0, sizeof(WrapperBlock));
    for (unsigned i = 0; i < POOLED_WRAPPERS; i++) {
        block->slots[i].wrapper.nativeAllocated = true;
        block->slots[i].wrapper.pooled = true;
    }
    taken = &block->slots[0].wrapper;
    atomic_store_explicit(&taken->inFlight, true, memory_order_relaxed);
    if (lastWrapperBlock == NULL)
        atomic_store(&firstWrapperBlock, block);
    else
        atomic_store(&lastWrapperBlock->next, block);
    lastWrapperBlock = block;
    pthread_mutex_unlock(&wrapperBlocksLock);
    return taken;
}

static ExceptionWrapper *acquirePooledWrapper(void) {
    WrapperBlock *block =
        atomic_load_explicit(&firstWrapperBlock, memory_order_acquire);
    if (block == NULL)
        return addWrapperBlock();
    unsigned hint = pooledWrapperHint;
    if (hint == POOLED_WRAPPERS)
        hint = atomic_fetch_add_explicit(&nextPooledWrapper, 1,
                                         memory_order_relaxed) %
               POOLED_WRAPPERS;
    for (unsigned i = 0; i < POOLED_WRAPPERS; i++) {
        unsigned slot = (hint + i) % POOLED_WRAPPERS;
        ExceptionWrapper *wrapper = &block->slots[slot].wrapper;
        if (tryClaimWrapper(wrapper)) {
            pooledWrapperHint = slot;
            return wrapper;
        }
    }
    ExceptionWrapper *wrapper =
        claimInBlocks(atomic_load_explicit(&block->next, memory_order_acquire));
    return wrapper != NULL ? wrapper : addWrapperBlock();
}

/* An exception thrown into host code by scalanative_leave_managed_and_throw.
 * Each thread keeps those in flight or handled by a host catch block, the
 * innermost first, for scalanative_current_exception. One is released when
 * the host catch block ends, through its exception_cleanup, or when Scala
 * code catches it again, on the thread that raised it. */
typedef struct HostException {
    ExceptionWrapper wrapper; // First, shares the address of the HostException
    struct HostException *next;
} HostException;

static _Thread_local HostException *hostExceptions = NULL;

static void unlinkHostException(HostException *exception) {
    for (HostException **link = &hostExceptions; *link != NULL;
         link = &(*link)->next) {
        if (*link == exception) {
            *link = exception->next;
            return;
        }
    }
}

// Part of the public API (exceptions.h), exported by its declaration
void *scalanative_current_exception(void) {
    return hostExceptions != NULL ? hostExceptions->wrapper.obj : NULL;
}

extern OnCatchHandler scalanative_Throwable_onCatchHandler(Exception exception);
extern char *scalanative_Throwable_describe(Exception exception,
                                            int withStackTrace);
// Start of the byte array a Throwable reserves for its wrapper, or NULL
extern void *scalanative_Throwable_exceptionWrapper(Exception exception);

/* The array data may be aligned to only 8 bytes (4 on 32-bit targets),
 * depending on the object header, less than _Unwind_Exception requires:
 * reserve room to align the wrapper within it. */
size_t scalanative_Throwable_sizeOfExceptionWrapper() {
    return sizeof(ExceptionWrapper) + _Alignof(ExceptionWrapper) - 1;
}

static inline ExceptionWrapper *embeddedExceptionWrapper(Exception obj) {
    uintptr_t storage = (uintptr_t)scalanative_Throwable_exceptionWrapper(obj);
    if (storage == 0)
        return NULL;
    uintptr_t mask = _Alignof(ExceptionWrapper) - 1;
    return (ExceptionWrapper *)((storage + mask) & ~mask);
}

static void Exception_cleanup(Exception *self) {
    OnCatchHandler handler = scalanative_Throwable_onCatchHandler(self);
    if (handler)
        handler(self);
}

static void releaseExceptionWrapper(ExceptionWrapper *wrapper) {
    if (wrapper->pooled) {
        // Scanned for good: do not keep the exception reachable
        wrapper->obj = NULL;
        atomic_store_explicit(&wrapper->inFlight, false, memory_order_release);
    } else if (wrapper->hostException) {
        unlinkHostException((HostException *)wrapper);
        scalanative_GC_remove_roots(&wrapper->obj, &wrapper->obj + 1);
        free(wrapper);
    } else {
        atomic_store_explicit(&wrapper->cleanupFrame, NULL,
                              memory_order_relaxed);
        atomic_store_explicit(&wrapper->inFlight, false, memory_order_release);
    }
}

// Cleanup function for the exception
void generic_exception_cleanup(_Unwind_Reason_Code code,
                               _Unwind_Exception *exception) {
    ExceptionWrapper *exceptionWrapper = GetExceptionWrapper(exception);
    bool nativeAllocated = exceptionWrapper->nativeAllocated;
    Exception obj = exceptionWrapper->obj;
    releaseExceptionWrapper(exceptionWrapper);
    if (!nativeAllocated)
        Exception_cleanup(obj);
}

typedef const uint8_t *LSDA_ptr;

static inline uint64_t read_uleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    do {
        byte = **data;
        (*data)++;
        result |= (uint64_t)(byte & 0x7f) << shift;
        shift += 7;
    } while (byte & 0x80);
    return result;
}

static inline int64_t read_sleb_128(LSDA_ptr *data) {
    uint64_t result = 0;
    int shift = 0;
    uint8_t byte = 0;
    do {
        byte = **data;
        (*data)++;
        result |= (uint64_t)(byte & 0x7f) << shift;
        shift += 7;
    } while (byte & 0x80);
    if ((byte & 0x40) && shift < 64)
        result |= ~(uint64_t)0 << shift;
    return (int64_t)result;
}

static inline uint64_t read_call_site_value(LSDA_ptr *data, uint8_t encoding) {
    switch (encoding) {
    case 0x01: // DW_EH_PE_uleb128: LLVM's default call-site encoding.
        return read_uleb_128(data);
    case 0x02: { // DW_EH_PE_udata2: compact fixed-width call-site offsets.
        uint16_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x03: { // DW_EH_PE_udata4: used by LLVM's RISC-V backend.
        uint32_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    case 0x04: { // DW_EH_PE_udata8: large fixed-width call-site offsets.
        uint64_t result;
        memcpy(&result, *data, sizeof(result));
        *data += sizeof(result);
        return result;
    }
    default:
        fprintf(stderr,
                "ScalaNative Fatal Error: Unsupported LSDA call-site encoding "
                "during exception handling: 0x%02x\n",
                encoding);
        abort();
    }
}

typedef struct CallSite {
    uintptr_t landingPad; // 0 if the call site has none
    uint8_t handlerType;  // Selector of the first handler, 0 if none
    bool hasCleanup;      // A cleanup action in the chain
} CallSite;

/* Finds the call site of the frame's IP in its LSDA. */
static void findCallSite(LSDA_ptr lsda, uintptr_t funcStart, uintptr_t ip,
                         CallSite *result) {
    result->landingPad = 0;
    result->handlerType = 0;
    result->hasCleanup = false;
    if (lsda == NULL)
        return;
    // The call returns to IP, the call itself is one byte earlier
    ip = ip - 1 - funcStart;

    // Header: landing pad base encoding (omitted), type table encoding and
    // offset, call-site table encoding and length.
    uint8_t typeEncoding = lsda[1];
    lsda += 2;
    if (typeEncoding != 0xff)
        (void)read_uleb_128(&lsda);
    uint8_t callSiteEncoding = *lsda++;
    uint64_t callSiteTableLength = read_uleb_128(&lsda);
    LSDA_ptr callSite = lsda;
    LSDA_ptr callSiteTableEnd = lsda + callSiteTableLength;
    LSDA_ptr actionTable = callSiteTableEnd;

    // The call-site table is sorted by start address
    while (callSite < callSiteTableEnd) {
        uint64_t start = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t length = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t landingPad = read_call_site_value(&callSite, callSiteEncoding);
        uint64_t action = read_uleb_128(&callSite);
        if (ip < start)
            return;
        if (ip >= start + length)
            continue;
        if (landingPad == 0)
            return;
        result->landingPad = funcStart + landingPad;
        if (action == 0) {
            result->hasCleanup = true;
            return;
        }
        // The first handler of the action chain, and whether it has a cleanup
        LSDA_ptr entry = actionTable + action - 1;
        while (true) {
            uint8_t typeIndex = *entry++;
            LSDA_ptr next = entry;
            int64_t nextOffset = read_sleb_128(&next);
            if (typeIndex == 0)
                result->hasCleanup = true;
            else if (result->handlerType == 0)
                result->handlerType = typeIndex;
            if (nextOffset == 0)
                return;
            entry += nextOffset;
        }
    }
}

static _Unwind_Reason_Code set_landing_pad(_Unwind_Context *context,
                                           _Unwind_Exception *unwindException,
                                           uintptr_t landing_pad,
                                           uint8_t type_index) {
    int r0 = __builtin_eh_return_data_regno(0);
    int r1 = __builtin_eh_return_data_regno(1);

    _Unwind_SetGR(context, r0, (uintptr_t)(unwindException));
    _Unwind_SetGR(context, r1, (uintptr_t)(type_index));

    _Unwind_SetIP(context, landing_pad);

    return _URC_INSTALL_CONTEXT;
}

// Catches all exceptions
static _Unwind_Reason_Code personality_impl(_Unwind_Action actions,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    CallSite callSite;
    findCallSite((LSDA_ptr)_Unwind_GetLanguageSpecificData(context),
                 _Unwind_GetRegionStart(context), _Unwind_GetIP(context),
                 &callSite);
    if (callSite.landingPad == 0)
        return _URC_CONTINUE_UNWIND;
    // A forced unwind runs only cleanups
    if (callSite.handlerType != 0 && !(actions & _UA_FORCE_UNWIND)) {
        if (actions & _UA_SEARCH_PHASE)
            return _URC_HANDLER_FOUND;
        if (actions & _UA_CLEANUP_PHASE)
            return set_landing_pad(context, unwindException,
                                   callSite.landingPad, callSite.handlerType);
    }
    if (callSite.hasCleanup && (actions & _UA_CLEANUP_PHASE))
        return set_landing_pad(context, unwindException, callSite.landingPad,
                               0);
    return _URC_CONTINUE_UNWIND;
}

#if defined(__arm__) && !defined(__USING_SJLJ_EXCEPTIONS__) &&                 \
    !defined(__ARM_DWARF_EH__)
// ARM EHABI (IHI 0038): the personality unwinds frames itself
static _Unwind_Reason_Code continue_unwind(_Unwind_Exception *unwindException,
                                           _Unwind_Context *context) {
    if (__gnu_unwind_frame(unwindException, context) != _URC_OK)
        return _URC_FAILURE;
    return _URC_CONTINUE_UNWIND;
}

_Unwind_Reason_Code scalanative_personality(_Unwind_State state,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    enum { IP = 12, SP = 13 };
    _Unwind_SetGR(context, IP, (uintptr_t)unwindException);

    _Unwind_Action actions;
    switch (state & _US_ACTION_MASK) {
    case _US_VIRTUAL_UNWIND_FRAME:
        actions = _UA_SEARCH_PHASE;
        break;
    case _US_UNWIND_FRAME_STARTING:
        actions = _UA_CLEANUP_PHASE;
        if (!(state & _US_FORCE_UNWIND) &&
            unwindException->barrier_cache.sp == _Unwind_GetGR(context, SP))
            actions |= _UA_HANDLER_FRAME;
        break;
    case _US_UNWIND_FRAME_RESUME:
        return continue_unwind(unwindException, context);
    default:
        return _URC_FAILURE;
    }

    _Unwind_Reason_Code code =
        personality_impl(actions, unwindException, context);
    switch (code) {
    case _URC_HANDLER_FOUND:
        unwindException->barrier_cache.sp = _Unwind_GetGR(context, SP);
        return code;
    case _URC_CONTINUE_UNWIND:
        return continue_unwind(unwindException, context);
    default:
        return code;
    }
}
#else
_Unwind_Reason_Code scalanative_personality(int version, _Unwind_Action actions,
                                            uint64_t exception_class,
                                            _Unwind_Exception *unwindException,
                                            _Unwind_Context *context) {
    return personality_impl(actions, unwindException, context);
}
#endif

// A Throwable can be thrown concurrently (e.g. shared ControlThrowable), only
// one throw at a time may use its embedded unwind header.
static ExceptionWrapper *acquireExceptionWrapper(Exception obj) {
    ExceptionWrapper *wrapper = embeddedExceptionWrapper(obj);
    if (wrapper == NULL)
        return &fallbackExceptionWrapper;
    if (tryClaimWrapper(wrapper)) {
        atomic_store_explicit(&wrapper->cleanupFrame, NULL,
                              memory_order_relaxed);
        return wrapper;
    }
    return acquirePooledWrapper();
}

/* Releases the wrapper only if the raise ends here. */
static inline Exception enterLandingPad(_Unwind_Exception *unwindException,
                                        bool release) {
    /* An exception can return from a blocking native call, bypassing its
     * normal managed-state restoration. Admit before invoking Scala hooks. */
    scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Managed);
    ExceptionWrapper *exceptionWrapper = GetExceptionWrapper(unwindException);
    Exception exception = exceptionWrapper->obj;
    if (release)
        releaseExceptionWrapper(exceptionWrapper);
    Exception_cleanup(exception);
    return exception;
}

Exception scalanative_catch(_Unwind_Exception *unwindException) {
    return enterLandingPad(unwindException, true);
}

/* Reports a Scala exception no handler was found for, with its stack trace,
 * on stderr (#3595). The caller keeps obj reachable and aborts afterwards.
 * describe must run in managed state: enterManaged re-enters it for an
 * exception that left managed code but was not caught by the host. */
static void reportUnhandledException(Exception obj, bool enterManaged,
                                     _Unwind_Reason_Code code) {
    char *trace = enterManaged ? scalanative_exception_describe(obj, 1)
                               : scalanative_Throwable_describe(obj, 1);

    fflush(stdout);
    if (code == _URC_END_OF_STACK)
        fprintf(stderr,
                SN_FATAL_ERROR_MSG("Failed to throw exception, not found a "
                                   "valid catch handler for exception when "
                                   "unwinding execution stack.\n"));
    else
        fprintf(stderr,
                SN_FATAL_ERROR_MSG("Unhandled exception: "
                                   "_Unwind_RaiseException returned %d\n"),
                code);
    fprintf(stderr, "%s\n",
            trace ? trace : "Scala exception (description unavailable)");
    fflush(stderr);
    free(trace);
}

/* The automatic wrapper has already caught this exception while managed.
 * Its native host may retain the foreign exception through further collections.
 * No Scala hook may execute after ownership has been relinquished. The one
 * exception is the fatal path: when no host frame catches it, ownership never
 * passed to the host, and the process aborts after describing it. */
__attribute__((noreturn)) void
scalanative_leave_managed_and_throw(scalanative_thread_scope_t scope,
                                    Exception obj) {
    HostException *hostException = calloc(1, sizeof(HostException));
    ExceptionWrapper *wrapper =
        hostException != NULL ? &hostException->wrapper : NULL;
    if (wrapper != NULL)
        wrapper->obj = obj;
    if (wrapper == NULL ||
        !scalanative_externalGC_addRoots(&wrapper->obj, &wrapper->obj + 1)) {
        fprintf(stderr, "Scala Native external thread: exception root "
                        "allocation failure\n");
        abort();
    }
    wrapper->nativeAllocated = true;
    wrapper->hostException = true;
    wrapper->unwindException.exception_cleanup = generic_exception_cleanup;
    hostException->next = hostExceptions;
    hostExceptions = hostException;
    scalanative_leave_managed(scope);
    _Unwind_Reason_Code code =
        _Unwind_RaiseException(&wrapper->unwindException);
    // No host frame caught it, the wrapper still roots obj
    reportUnhandledException(wrapper->obj, true, code);
    abort();
}

#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
/* Escapes to the resumer of a continuation or to its boundary. Returns only if
 * there is no escape target, true if it released the wrapper. */
static bool escapeToContinuation(ExceptionWrapper *exceptionWrapper) {
    Exception obj = exceptionWrapper->obj;
    /* Inside a resumed continuation: hand the exception to the resumer. */
    ContinuationExceptionHandler ceh =
        scalanative_continuation_exception_handler();
    if (ceh.env != NULL && ceh.exception_slot != NULL) {
        jmp_buf *env = ceh.env;
        *ceh.exception_slot = obj;
        scalanative_continuation_exception_handler_clear();
        releaseExceptionWrapper(exceptionWrapper);
        // Do not run exception cleanup; we're transferring to the resumer.
        SN_CONTINUATION_LONGJMP(*env, 1);
        __builtin_unreachable();
    }
    // The escape does not return. A host exception keeps its wrapper.
    bool release =
        !exceptionWrapper->nativeAllocated || exceptionWrapper->pooled;
    if (release)
        releaseExceptionWrapper(exceptionWrapper);
    if (scalanative_continuation_exception_escape(obj)) {
        __builtin_unreachable();
    }
    return release;
}
#endif

/* Escapes to a continuation, if there is one, or aborts. */
__attribute__((noreturn)) static void
unhandledException(ExceptionWrapper *exceptionWrapper) {
    Exception obj = exceptionWrapper->obj;
    bool nativeAllocated = exceptionWrapper->nativeAllocated;
    bool released = false;
#if defined(__SCALANATIVE_DELIMCC_MULTISHOT)
    released = escapeToContinuation(exceptionWrapper);
#endif
    // A released wrapper may already be another throw's
    if (!released)
        generic_exception_cleanup(_URC_END_OF_STACK,
                                  &exceptionWrapper->unwindException);
    else if (!nativeAllocated)
        Exception_cleanup(obj);
    // Thrown from Scala code, still in managed state
    reportUnhandledException(obj, false, _URC_END_OF_STACK);
    abort();
}

/* Forced unwind stop function: gives up on the exception once all cleanup
 * pads ran. */
static _Unwind_Reason_Code
unhandledAtEndOfStack(int version, _Unwind_Action actions,
                      _Unwind_Exception_Class exceptionClass,
                      _Unwind_Exception *unwindException,
                      struct _Unwind_Context *context, void *parameter) {
    if (actions & _UA_END_OF_STACK)
        unhandledException(GetExceptionWrapper(unwindException));
    return _URC_NO_REASON;
}

#ifdef SCALANATIVE_THROW_TO_FIRST_HANDLER
/* Search up to the first frame with a personality: if it is ours and
 * catches, land there now, as the cleanup phase would only step the same
 * frames again. Otherwise return for _Unwind_RaiseException to unwind. */
__attribute__((noinline)) static void
throwToFirstHandler(_Unwind_Exception *unwindException) {
#if defined(__aarch64__) && defined(__linux__)
    // With MTE the cleanup phase untags the stack of the frames it leaves
    static atomic_int hasMTEcache = -1;
    int hasMTE = atomic_load_explicit(&hasMTEcache, memory_order_relaxed);
    if (hasMTE < 0) {
        hasMTE = (getauxval(AT_HWCAP2) & HWCAP2_MTE) != 0;
        atomic_store_explicit(&hasMTEcache, hasMTE, memory_order_relaxed);
    }
    if (hasMTE)
        return;
#endif
    unw_context_t context;
    unw_cursor_t cursor;
    if (unw_getcontext(&context) != UNW_ESUCCESS ||
        unw_init_local(&cursor, &context) != UNW_ESUCCESS)
        return;
    // Frames that will not return: this one and its callers below the handler
    unsigned walkedFrames = 0;
    while (unw_step(&cursor) > 0) {
        ++walkedFrames;
        unw_proc_info_t info;
        if (unw_get_proc_info(&cursor, &info) != UNW_ESUCCESS)
            return;
        if (info.handler == 0)
            continue;
        if (info.handler != (unw_word_t)&scalanative_personality)
            return;
        unw_word_t ip;
        if (unw_get_reg(&cursor, UNW_REG_IP, &ip) != UNW_ESUCCESS)
            return;
        CallSite callSite;
        findCallSite((LSDA_ptr)info.lsda, info.start_ip, ip, &callSite);
        if (callSite.landingPad == 0)
            continue;
        if (callSite.handlerType == 0)
            return;
        unw_word_t sp;
        unw_get_reg(&cursor, UNW_REG_SP, &sp);
        unwindException->private_1 = 0;
        unwindException->private_2 = sp;
        // Only unw_* here: a host's unwinder may provide the _Unwind_* API
        unw_set_reg(&cursor, __builtin_eh_return_data_regno(0),
                    (unw_word_t)unwindException);
        unw_set_reg(&cursor, __builtin_eh_return_data_regno(1),
                    callSite.handlerType);
        unw_set_reg(&cursor, UNW_REG_IP, callSite.landingPad);
        unw_resume_with_frames_walked(&cursor, walkedFrames);
        return;
    }
}
#endif

__attribute__((noreturn)) void scalanative_throw(Exception obj) {
    ExceptionWrapper *exceptionWrapper = acquireExceptionWrapper(obj);
    exceptionWrapper->unwindException.exception_cleanup =
        generic_exception_cleanup;
    exceptionWrapper->obj = obj;
    _Unwind_Exception *unwindException = &exceptionWrapper->unwindException;
#ifdef SCALANATIVE_THROW_TO_FIRST_HANDLER
    throwToFirstHandler(unwindException);
#endif
    _Unwind_Reason_Code code = _Unwind_RaiseException(unwindException);

    if (code == _URC_END_OF_STACK) {
        /* No handler: run the cleanup landing pads, which the search phase
         * skipped, before escaping or aborting. Returns only if unwinding
         * fails before the end. */
        _Unwind_ForcedUnwind(unwindException, unhandledAtEndOfStack, NULL);
        unhandledException(exceptionWrapper);
    }
    reportUnhandledException(obj, false, code);
    abort();
}

/* Enters a cleanup landing pad. Only an embedded wrapper is kept for the
 * resume; pooled, host and fallback ones are released, so the rethrow raises
 * anew.
 * frame is a stack slot of the landing pad's function, set by the compiler. */
Exception scalanative_enter_cleanup(_Unwind_Exception *unwindException,
                                    void *frame) {
    ExceptionWrapper *wrapper = GetExceptionWrapper(unwindException);
    bool embedded =
        !wrapper->nativeAllocated && wrapper != &fallbackExceptionWrapper;
    if (embedded)
        atomic_store_explicit(&wrapper->cleanupFrame, frame,
                              memory_order_relaxed);
    return enterLandingPad(unwindException, !embedded);
}

/* Ends a cleanup landing pad: resumes the raise if frame owns the embedded
 * wrapper, otherwise throws anew. The header may dangle: it is only compared.
 * An abandoned cleanup leaves the embedded wrapper in flight. */
__attribute__((noreturn)) void
scalanative_rethrow(Exception obj, _Unwind_Exception *unwindException,
                    void *frame) {
    ExceptionWrapper *embedded = embeddedExceptionWrapper(obj);
    if (embedded == NULL || unwindException != &embedded->unwindException ||
        !atomic_compare_exchange_strong_explicit(
            &embedded->cleanupFrame, &frame, NULL, memory_order_relaxed,
            memory_order_relaxed))
        scalanative_throw(obj);
    // Keep the exception visible to the GC while unwinding
    volatile Exception keepAlive = obj;
    (void)keepAlive;
    _Unwind_Resume(unwindException);
    __builtin_unreachable();
}
#endif
