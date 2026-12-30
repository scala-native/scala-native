// Multi-shot delimited continuations: captured stack fragments are copied
// out on suspend and copied back, possibly to another address, on resume.
#if defined(SCALANATIVE_COMPILE_ALWAYS) ||                                     \
    defined(__SCALANATIVE_DELIMCC_MULTISHOT)
#include "delimcc_multishot.h"
#include <stddef.h>
#include <stdio.h>
#include <assert.h>
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>
#include <setjmp.h>
#include <stdint.h>
#include "gc/shared/ThreadUtil.h"
#include "gc/shared/Asan.h"
#include "nativeThreadTLS.h"
#include "stackOverflowGuards.h"

/* AddressSanitizer addresses the locals of instrumented frames through
 * pointers kept in them, on its fake stack or on the real one. These are stale
 * in a relocated copy, so no frame that is copied may have such locals: this
 * file is not instrumented, nor are Scala methods whose stack memory escapes,
 * see codegen.Metadata.sanitizesRelocatedFrames. */
#ifdef SN_ASAN
#pragma clang attribute push(__attribute__((no_sanitize("address"))),          \
                             apply_to = function)
#endif

// Defined symbols here:
// - ASM_JMPBUF_SIZE: The size of the jmpbuf, should be a constant defined in
// `setjmp.S`.
// - JMPBUF_STACK_POINTER_OFFSET: The offset within the jmpbuf where
//   the stack pointer is located. Should be defined in `setjmp.S`.
#if defined(__aarch64__) // ARM64
#define ASM_JMPBUF_SIZE 192
#define JMPBUF_STACK_POINTER_OFFSET (104 / 8)
#define JMPBUF_FRAME_POINTER_OFFSET (88 / 8)
#elif defined(__x86_64__) &&                                                   \
    (defined(__linux__) || defined(__APPLE__) || defined(__FreeBSD__) ||       \
     defined(__OpenBSD__) || defined(__NetBSD__))
#define ASM_JMPBUF_SIZE 72
#define JMPBUF_STACK_POINTER_OFFSET (16 / 8)
#define JMPBUF_FRAME_POINTER_OFFSET (24 / 8)
#elif defined(__i386__) &&                                                     \
    (defined(__linux__) || defined(__APPLE__)) // x86 linux and macOS
#define ASM_JMPBUF_SIZE 32
#define JMPBUF_STACK_POINTER_OFFSET (16 / 4)
#define JMPBUF_FRAME_POINTER_OFFSET (0 / 4)
#elif defined(__x86_64__) && defined(_WIN64) // x86-64 Windows
#define ASM_JMPBUF_SIZE 256
#define JMPBUF_STACK_POINTER_OFFSET (16 / 8)
#define JMPBUF_FRAME_POINTER_OFFSET (24 / 8)
#else
#error "Unsupported platform"
#endif

#ifdef SCALANATIVE_DELIMCC_DEBUG
#define debug_printf(...) printf(__VA_ARGS__)
#else
#define debug_printf(...) (void)0
#endif

#define DELIMCC_ERROR(...)                                                     \
    do {                                                                       \
        fprintf(stderr, "[ScalaNative Continuations | Error] ");               \
        fprintf(stderr, __VA_ARGS__);                                          \
        fprintf(stderr, "\n");                                                 \
        fflush(stderr);                                                        \
    } while (0)

#define DELIMCC_ERROR_ABORT(...)                                               \
    do {                                                                       \
        DELIMCC_ERROR(__VA_ARGS__);                                            \
        abort();                                                               \
    } while (0)

// The return address is always stored in stack_btm - BOUNDARY_LR_OFFSET.
// See `_lh_boundary_entry`.
#if defined(__i386__)
#define BOUNDARY_LR_OFFSET 12
#else
#define BOUNDARY_LR_OFFSET 8
#endif

// Apple platforms mangle the names of some symbols in assembly. We override the
// names here.
#if defined(__APPLE__)
#define _lh_setjmp lh_setjmp
#define _lh_longjmp lh_longjmp
#define _lh_boundary_entry lh_boundary_entry
#define _lh_resume_entry lh_resume_entry
#define _lh_get_sp lh_get_sp

#define __continuation_boundary_impl _continuation_boundary_impl
#define __continuation_resume_impl _continuation_resume_impl
#endif

#define __externc extern
#ifndef __noreturn
#define __noreturn __attribute__((noreturn))
#endif
#define __returnstwice __attribute__((returns_twice))
#ifndef __noinline
#define __noinline __attribute__((noinline))
#endif
// define the lh_jmp_buf in terms of `void*` elements to have natural alignment
typedef void *lh_jmp_buf[ASM_JMPBUF_SIZE / sizeof(void *)];
// Non-standard setjmp.
__externc __returnstwice int _lh_setjmp(lh_jmp_buf buf);
// Jumps to the given setjmp'd buffer, returning arg as the value.
// arg must be non-zero.
__externc void *_lh_longjmp(lh_jmp_buf buf, int arg);
// Stores the return address in sp+BOUNDARY_LR_OFFSET, then calls
// __cont_boundary_impl.
__externc __returnstwice void *_lh_boundary_entry(ContinuationBody *f,
                                                  void *arg);
// Allocate enough stack for the resumption, and then call __cont_resume_impl.
__externc void *_lh_resume_entry(ptrdiff_t cont_size, Continuation *c,
                                 void *arg);
// Returns the stack pointer of the calling function.
__externc void *_lh_get_sp();

// Label counter
volatile static atomic_ulong label_count;
static ContinuationBoundaryLabel next_label_count() { return ++label_count; }

// The handler structure that is stored and directly accessed on the stack.
typedef struct Handler {
    ContinuationBoundaryLabel id;
    void *stack_btm;       // where the bottom is, should be changed
    volatile void *result; // where the result is stored, should be changed
    struct Handler *next;  // the next handler in the chain
    lh_jmp_buf buf;        // jmp buf
} Handler;

/**
 * Handler chain, thread local.
 *
 * All handler chain handling functions should be __noinline,
 * to make sure that the handlers' address is looked up every time. If a
 * function is suspended and resumed on different threads, a cached thread-local
 * address might wreck havoc on its users.
 *
 * The pointer is declared volatile to prevent the compiler from caching
 * the TLS slot value in a callee-saved register across setjmp/longjmp
 * boundaries.
 */
static SN_ThreadLocal Handler *volatile __handlers = NULL;

/** Force a fresh read of the thread-local handler chain. Required when a
 *  continuation may have been suspended on one carrier and resumed on
 *  another: without this, the compiler could cache the TLS slot address
 *  in a callee-saved register and we would read the wrong carrier's chain
 *  (e.g. "label not found" in handler_split_at). */
__noinline static Handler *handlers_load(void) { return (Handler *)__handlers; }

__noinline static void handlers_store(Handler *h) { __handlers = h; }

static void print_handlers(Handler *hs) {
    while (hs != NULL) {
        debug_printf("[id = %lu, addr = %p] -> ", hs->id, hs);
        hs = hs->next;
    }
    debug_printf("nil\n");
}

__noinline static void handler_push(Handler *h) {
    Handler *cur = handlers_load();
    if (cur != NULL && cur->id == h->id) {
        DELIMCC_ERROR_ABORT("handler_push: duplicate top id=%lu\n",
                            (unsigned long)h->id);
    }
    // debug_printf("Pushing [id = %lu, addr = %p]: ", h->id, h);
    // print_handlers(cur);
    h->next = cur;
    handlers_store(h);
}

__noinline static void handler_pop(ContinuationBoundaryLabel label) {
    Handler *cur = handlers_load();
    // debug_printf("Popping: ");
    // print_handlers(cur);
    if (cur == NULL || label != cur->id) {
        Handler *it = cur;
        // Recover from leaked resume handlers left above the expected frame.
        while (it != NULL && it->id != label && it->stack_btm == NULL)
            it = it->next;
        if (it != NULL && it->id == label) {
            DELIMCC_ERROR("handler_pop: recovered leaked resume handlers "
                          "while popping id=%lu\n",
                          (unsigned long)label);
            handlers_store(it->next);
            return;
        }
        DELIMCC_ERROR_ABORT(
            "handler_pop: expected id=%lu, got head=%p head_id=%lu\n",
            (unsigned long)label, (void *)cur,
            cur == NULL ? 0UL : (unsigned long)cur->id);
    }
    handlers_store(cur->next);
}

__noinline static void handler_install(Handler *head, Handler *tail) {
    if (head == NULL || tail == NULL || tail->next != NULL) {
        DELIMCC_ERROR_ABORT(
            "handler_install: invalid args head=%p tail=%p tail_next=%p\n",
            (void *)head, (void *)tail,
            tail == NULL ? NULL : (void *)tail->next);
    }
    Handler *cur = handlers_load();
    // debug_printf("Installing: ");
    // print_handlers(head);
    // debug_printf("  to : ");
    // print_handlers(cur);
    tail->next = cur;
    handlers_store(head);
}

__noinline static void handler_split_at(ContinuationBoundaryLabel l,
                                        Handler **head, Handler **tail) {
    Handler *hd = handlers_load(), *tl = hd;
    // debug_printf("Splitting [id = %lu]: ", l);
    // print_handlers(hd);
    if (tl == NULL) {
        DELIMCC_ERROR_ABORT(
            "handler_split_at: empty handler chain for label=%lu\n",
            (unsigned long)l);
    }
    while (tl != NULL && tl->id != l)
        tl = tl->next;
    if (tl == NULL) {
        Handler *it = hd;
        int depth = 0;
        DELIMCC_ERROR("handler_split_at: label=%lu not found, chain=",
                      (unsigned long)l);
        while (it != NULL && depth < 16) {
            DELIMCC_ERROR("[id=%lu,btm=%p]->", (unsigned long)it->id,
                          it->stack_btm);
            it = it->next;
            depth++;
        }
        DELIMCC_ERROR("%s\n", it == NULL ? "nil" : "...");
        abort();
    }
    // The resume handler below the boundary remains live until resume
    // returns and restores its saved handler chain.
    handlers_store(tl->next);
    tl->next = NULL;
    *head = hd;
    *tail = tl;
}

// longjmp to the head handler. Useful for `cont_resume`.
__noinline static void *
handler_head_longjmp(int arg, ContinuationBoundaryLabel expected) {
    Handler *cur = handlers_load();
    if (cur == NULL || cur->id != expected || cur->stack_btm != NULL) {
        DELIMCC_ERROR_ABORT(
            "handler_head_longjmp: expected resume handler id=%lu, "
            "got head=%p head_id=%lu stack_btm=%p\n",
            (unsigned long)expected, (void *)cur,
            cur == NULL ? 0UL : (unsigned long)cur->id,
            cur == NULL ? NULL : cur->stack_btm);
    }
    return _lh_longjmp(cur->buf, arg);
}

// =============================
// Continuation exception escape state (shared by the exception backends)

static SN_ThreadLocal struct ContinuationExceptionHandler
    continuation_exception_handler = {NULL, NULL};

void scalanative_continuation_exception_handler_set(
    struct ContinuationExceptionHandler handler) {
    continuation_exception_handler = handler;
}
struct ContinuationExceptionHandler
scalanative_continuation_exception_handler() {
    return continuation_exception_handler;
}

extern void *scalanative_continuation_exception_to_failure(Exception exception);

int scalanative_continuation_exception_escape(Exception exception) {
    Handler *head = handlers_load();
    if (head == NULL)
        return 0;

    void *failure = scalanative_continuation_exception_to_failure(exception);

    if (head->stack_btm == NULL) {
        volatile void **result_slot = (volatile void **)head->result;
        if (result_slot == NULL)
            return 0;
        *result_slot = failure;
    } else {
        head->result = failure;
        // Jumping to a boundary handler bypasses the normal pop path, so we
        // must unlink it first to avoid leaking stale handlers in TLS.
        handlers_store(head->next);
    }

    AsanFakeStack_leaveFrames();
    _lh_longjmp(head->buf, 1);
    __builtin_unreachable();
}

// =============================

// Assigned allocation function. Should not be modified after `init`.
static ContinuationAllocFn *continuation_alloc_fn;

#if defined(SCALANATIVE_USING_CPP_EXCEPTIONS) || defined(_WIN32)
extern void scalanative_terminate_handler_install(void);
#endif

/* Non-zero inside a multi-shot boundary, whose frames might be relocated */
int scalanative_continuation_in_boundary(void) {
    return handlers_load() != NULL;
}

void scalanative_continuation_multishot_init(ContinuationAllocFn *alloc_f) {
    if (alloc_f == NULL)
        DELIMCC_ERROR_ABORT(
            "scalanative_continuation_multishot_init: alloc_f is NULL\n");

    continuation_alloc_fn = alloc_f;
    atomic_init(&label_count, 0);
}

void scalanative_continuation_multishot_handlers_reset(void) {
    handlers_store(NULL);
}

NO_SANITIZE
__returnstwice void *
__continuation_boundary_impl(void **btm, ContinuationBody *body, void *arg) {
    // debug_printf("Boundary btm is %p\n", btm);
    volatile void *body_arg = arg;

    // allocate handlers and such
    volatile ContinuationBoundaryLabel label = next_label_count();
    Handler h = {
        .id = label,
        .stack_btm = btm,
        .result = NULL,
    };
    debug_printf("Setting up result slot at %p, header = %p\n", &h.result, &h);
    ContinuationBoundaryLabel l = h.id;
    handler_push(&h);

    // setjmp and call
    if (_lh_setjmp(h.buf) == 0) {
        h.result = body(l, (void *)body_arg);
        handler_pop(label);
    }
    return (void *)h.result;
}

// boundary : BoundaryFn -> Result
// Result MUST BE HEAP ALLOCATED
void *scalanative_continuation_multishot_boundary(ContinuationBody *body,
                                                  void *arg)
    __attribute__((disable_tail_calls)) {
    volatile void *boundary_arg = arg;
    return _lh_boundary_entry(body, (void *)boundary_arg);
}

// ========== SUSPENDING ===========

struct Continuation {
    ptrdiff_t size;
    void *stack_top;

    Handler *handlers;

    volatile void **return_slot;
    lh_jmp_buf buf;

    /* When non-NULL, the heap block for this continuation's stack fragment
     * (carrier stack overflow). Layout: [heap_stack_fragment,
     * +HEAP_FRAGMENT_SLACK, +size]; the copied fragment is at block+slack so
     * the resumed code can grow the stack into the slack.
     * Allocated via continuation_alloc_fn(alloc_arg) so GC can reclaim it;
     * no free. heap_fragment_alloc_size is the allocation size (0 if not
     * heap). */
    void *heap_stack_fragment;
    size_t heap_fragment_alloc_size;

    /* alloc_arg passed at suspend; used at resume to allocate
     * heap_stack_fragment via continuation_alloc_fn (non-moving GC). */
    void *alloc_arg;

    char stack[];
};

static inline int
continuation_contains_stack_address(const Continuation *continuation,
                                    const void *p) {
    uintptr_t addr = (uintptr_t)p;
    uintptr_t stack_top = (uintptr_t)continuation->stack_top;
    uintptr_t stack_end = stack_top + (uintptr_t)continuation->size;
    // Pre-prologue spill area: on x86-64 the red zone extends 128 bytes below
    // RSP; on ARM64 there is no red zone but callee-save spills can create
    // pointers slightly below the captured top.
    const uintptr_t below_slack = 256;
    // Frame pointer chain and spilled references: saved FP or callee-saved
    // regs can point several frames above the captured fragment. Under VT
    // contention (many migrations) false negatives cause SIGBUS (C1); use a
    // large margin so stack-derived pointers are rebased after carrier
    // migration.
    const uintptr_t above_slack = 16384;
    return addr >= (stack_top - below_slack) &&
           addr <= (stack_end + above_slack);
}

static inline ptrdiff_t continuation_address_diff(const void *to,
                                                  const void *from) {
    uintptr_t to_addr = (uintptr_t)to;
    uintptr_t from_addr = (uintptr_t)from;
    if (to_addr >= from_addr)
        return (ptrdiff_t)(to_addr - from_addr);
    else
        return -((ptrdiff_t)(from_addr - to_addr));
}

static inline void *continuation_rebase_ptr(const void *p, const void *old_base,
                                            const void *new_base) {
    if (p == NULL)
        return NULL;
    uintptr_t p_addr = (uintptr_t)p;
    uintptr_t old_addr = (uintptr_t)old_base;
    uintptr_t new_addr = (uintptr_t)new_base;
    return (void *)(new_addr + (p_addr - old_addr));
}

/** Clamp pointer to [frag_lo, frag_lo + frag_size]. Used when resuming to a
 * heap-allocated fragment so rebased pointers (e.g. from above_slack) don't
 * point past the end of the fragment. */
static inline void *clamp_ptr_to_fragment(void *p, void *frag_lo,
                                          ptrdiff_t frag_size) {
    if (p == NULL)
        return NULL;
    uintptr_t lo = (uintptr_t)frag_lo;
    uintptr_t hi = lo + (uintptr_t)frag_size;
    uintptr_t a = (uintptr_t)p;
    if (a < lo)
        return (void *)lo;
    if (a > hi)
        return (void *)hi;
    return p;
}

// False when the boundary of `label` was entered on another stack than the
// running one, so the frames up to it are not contiguous: a one-shot boundary
// was entered in between, or the caller was resumed onto a heap fragment and
// the boundary belongs to its resumer.
bool scalanative_continuation_multishot_on_current_stack(
    ContinuationBoundaryLabel label) {
    // A resume handler has no stack_btm; the boundaries above it belong to
    // the continuation being resumed, the ones below to whoever resumed it.
    bool belowResume = false;
    Handler *it = handlers_load();
    while (it != NULL && it->id != label) {
        belowResume |= it->stack_btm == NULL;
        it = it->next;
    }
    // A missing label is reported by suspend.
    if (it == NULL || it->stack_btm == NULL)
        return true;
    uintptr_t top = (uintptr_t)currentThreadInfo.stackTop;
    uintptr_t bottom = (uintptr_t)currentThreadInfo.stackBottom;
    uintptr_t boundary = (uintptr_t)it->stack_btm;
    uintptr_t sp = (uintptr_t)_lh_get_sp();
    if (top == 0 || bottom == 0)
        return true;
    // Resumed onto a heap fragment, which the bounds do not describe: only
    // its own boundaries are contiguous with the running frames.
    if (sp < top || sp > bottom)
        return !belowResume;
    return top <= boundary && boundary <= bottom;
}

#ifdef _WIN32
extern size_t scalanative_StackOverflowGuards_size(void);
#endif

// False when resuming here would copy the continuation into the guard region.
// Elsewhere such a resume runs on a heap fragment, but Windows does not unwind
// exceptions through frames outside of the stack in the TEB.
bool scalanative_continuation_multishot_fits(Continuation *continuation) {
#ifdef _WIN32
    ThreadInfo *info = scalanative_currentThreadInfo();
    uintptr_t top = (uintptr_t)info->stackTop;
    uintptr_t sp = (uintptr_t)_lh_get_sp();
    // the guard pages, then the frame of __continuation_resume_impl
    uintptr_t reserve = scalanative_StackOverflowGuards_size() + 16 * 1024;
    return top == 0 ||
           (sp > top && sp - top > (uintptr_t)continuation->size + reserve);
#else
    return true;
#endif
}

// Whether a boundary or a resume of this thread is in progress on the stack
// [low, high]. A handler is a local of the frame that pushed it, so a resume
// onto a heap fragment is found through the frame that called it.
static bool handler_in(void *low, void *high) {
    uintptr_t lo = (uintptr_t)low, hi = (uintptr_t)high;
    for (Handler *it = handlers_load(); it != NULL; it = it->next) {
        uintptr_t self = (uintptr_t)it;
        uintptr_t boundary = (uintptr_t)it->stack_btm;
        if ((lo <= self && self <= hi) || (lo <= boundary && boundary <= hi))
            return true;
    }
    return false;
}

// For the one-shot runtime, which is not always linked together with this
// one: lets it refuse to suspend a stack that holds a multi-shot boundary,
// whose handler would stay behind on this thread.
void *scalanative_continuation_multishot_boundary_probe(void) {
    return (void *)handler_in;
}

// The part of suspend before its setjmp: copies the stack from `stack_top`, the
// stack pointer of suspend, up to the boundary `b`.
NO_SANITIZE __attribute__((noinline)) static Continuation *
continuation_capture(ContinuationBoundaryLabel b, void *stack_top,
                     void *return_slot, void *alloc_arg) {
    Handler *head, *tail;
    handler_split_at(b, &head, &tail);
    if (tail->stack_btm == NULL) {
        DELIMCC_ERROR_ABORT(
            "continuation_suspend: split tail is resume handler "
            "(label=%lu, head=%p, tail=%p)\n",
            (unsigned long)b, (void *)head, (void *)tail);
    }
    uintptr_t stack_top_addr = (uintptr_t)stack_top;
    uintptr_t stack_btm_addr = (uintptr_t)tail->stack_btm;
    if (stack_btm_addr < stack_top_addr) {
        DELIMCC_ERROR_ABORT(
            "continuation_suspend: invalid stack bounds "
            "(label=%lu, top=%p, btm=%p, head=%p, tail=%p, tls_head=%p)\n",
            (unsigned long)b, stack_top, tail->stack_btm, (void *)head,
            (void *)tail, (void *)handlers_load());
        Handler *it = handlers_load();
        int depth = 0;
        while (it != NULL && depth < 16) {
            DELIMCC_ERROR(
                "handler[%d]: id=%lu addr=%p stack_btm=%p result=%p next=%p\n",
                depth, (unsigned long)it->id, (void *)it, it->stack_btm,
                it->result, (void *)it->next);
            it = it->next;
            depth += 1;
        }
    }
    ptrdiff_t stack_size = (ptrdiff_t)(stack_btm_addr - stack_top_addr);
    // set up the continuation
    Continuation *continuation =
        continuation_alloc_fn(sizeof(Continuation) + stack_size, alloc_arg);
    continuation->stack_top = stack_top;
    continuation->handlers = head;
    continuation->size = stack_size;
    continuation->heap_stack_fragment = NULL;
    continuation->heap_fragment_alloc_size = 0;
    continuation->alloc_arg = alloc_arg;
    // C code in between may have redzones there
    Asan_unpoison(stack_top, (size_t)stack_size);
    memcpy(continuation->stack, continuation->stack_top, continuation->size);
    continuation->return_slot = return_slot;
    return continuation;
}

// The part of suspend after its setjmp: runs the callback and leaves to the
// boundary.
NO_SANITIZE __attribute__((noinline, noreturn)) static void
continuation_run_suspended(ContinuationBoundaryLabel b, SuspendFn *f, void *arg,
                           Continuation *continuation) {
    Handler *head = continuation->handlers, *tail = head;
    while (tail->next != NULL)
        tail = tail->next;
    /*
     * Execute the suspend callback with the captured boundary chain
     * temporarily reinstalled. This allows nested suspend points in the
     * callback to find the boundary label instead of observing only the
     * resume handler.
     */
    handler_install(head, tail);
    // assign it to the handler's return value
    tail->result = f(continuation, arg);

    Handler *split_head = NULL;
    Handler *split_tail = NULL;
    handler_split_at(b, &split_head, &split_tail);
    if (split_head != head || split_tail != tail) {
        DELIMCC_ERROR_ABORT(
            "continuation_suspend: unexpected handler chain "
            "after callback (label=%lu, expected head=%p tail=%p, "
            "got head=%p tail=%p)\n",
            (unsigned long)b, (void *)head, (void *)tail, (void *)split_head,
            (void *)split_tail);
    }

    debug_printf("Putting result %p to slot %p, header = %p\n", tail->result,
                 tail->result, tail);
    AsanFakeStack_leaveFrames();
    _lh_longjmp(tail->buf, 1);
    __builtin_unreachable();
}

// suspend[T, R] : BoundaryLabel[T] -> T -> R
//
// Its frame is relocated by resume, so it may keep no address of itself. Kept
// small for that: in unoptimized code for AArch64 LLVM addresses the locals of
// frames over 256 bytes through a pointer stored in the frame.
NO_SANITIZE
void *scalanative_continuation_multishot_suspend(ContinuationBoundaryLabel b,
                                                 SuspendFn *f, void *arg,
                                                 void *alloc_arg)
    __attribute__((disable_tail_calls)) {
    void *volatile ret_val = NULL;
    Continuation *continuation =
        continuation_capture(b, _lh_get_sp(), (void *)&ret_val, alloc_arg);

    // we will be back...
    if (_lh_setjmp(continuation->buf) == 0)
        continuation_run_suspended(b, f, arg, continuation);
    // We're back, ret_val should be populated.
    return ret_val;
}

#ifdef _WIN32
// Frames save the registers of their callers, the frame pointer among them,
// which Windows frames with exception handlers always use. The saved ones
// that point into the fragment are moved with it. The unwind info tells where
// each frame saved them, starting from the point of suspend in `buf`, up to
// the end of the fragment. The return address of the bottom frame does not tell
// where that is: continuations resumed within the fragment return to the same.
// The unwind info does not tell their types: as in jmpbuf_fix, an integer equal
// to an address of the fragment moves too.
static void rebase_saved_registers(lh_jmp_buf buf, void *old_top,
                                   ptrdiff_t size, void *new_top) {
    uintptr_t old_lo = (uintptr_t)old_top, old_hi = old_lo + size;
    uintptr_t new_lo = (uintptr_t)new_top, new_hi = new_lo + size;
    CONTEXT ctx = {0};
#if defined(__x86_64__)
    // The order of the integer registers in CONTEXT.
    enum { RBX = 3, RSP = 4, RBP = 5, RSI = 6, RDI = 7, R12 = 12 };
    DWORD64 *regs = &ctx.Rax;
    ctx.Rip = (DWORD64)buf[10];
    regs[RBX] = (DWORD64)buf[1];
    regs[RSP] = (DWORD64)buf[2];
    regs[RBP] = (DWORD64)buf[3];
    regs[RSI] = (DWORD64)buf[4];
    regs[RDI] = (DWORD64)buf[5];
    for (int i = 0; i < 4; i++)
        regs[R12 + i] = (DWORD64)buf[6 + i];
#define pc_of(ctx) ((ctx).Rip)
#define sp_of(ctx) ((ctx).Rsp)
#define saved_count 16
#define saved_slot(ptrs, i) ((ptrs).IntegerContext[i])
#define saved_reg(ctx, i) ((&(ctx).Rax)[i])
#elif defined(__aarch64__)
    for (int i = 0; i < 10; i++)
        ctx.X[19 + i] = (DWORD64)buf[1 + i];
    ctx.Fp = (DWORD64)buf[11];
    ctx.Lr = (DWORD64)buf[12];
    ctx.Sp = (DWORD64)buf[13];
    ctx.Pc = ctx.Lr;
#define pc_of(ctx) ((ctx).Pc)
#define sp_of(ctx) ((ctx).Sp)
    // X19..X28, Fp and Lr, in the same order in both structures.
#define saved_count 12
#define saved_slot(ptrs, i) ((&(ptrs).X19)[i])
#define saved_reg(ctx, i) ((&(ctx).X[19])[i])
#endif
    while (sp_of(ctx) >= new_lo && sp_of(ctx) < new_hi) {
        DWORD64 image;
        PRUNTIME_FUNCTION fn = RtlLookupFunctionEntry(pc_of(ctx), &image, NULL);
        if (fn == NULL)
            DELIMCC_ERROR_ABORT("rebase_saved_registers: no unwind info for "
                                "%p\n",
                                (void *)pc_of(ctx));
        KNONVOLATILE_CONTEXT_POINTERS saved = {0};
        PVOID handlerData;
        DWORD64 establisher;
        RtlVirtualUnwind(UNW_FLAG_NHANDLER, image, pc_of(ctx), fn, &ctx,
                         &handlerData, &establisher, &saved);
        for (int i = 0; i < saved_count; i++) {
            DWORD64 *slot = saved_slot(saved, i);
            uintptr_t at = (uintptr_t)slot;
            if (slot != NULL && at >= new_lo && at < new_hi &&
                *slot >= old_lo && *slot <= old_hi) {
                *slot = *slot - old_lo + new_lo;
                saved_reg(ctx, i) = *slot;
            }
        }
    }
#undef pc_of
#undef sp_of
#undef saved_count
#undef saved_slot
#undef saved_reg
}
#endif

#if (defined(__aarch64__) || defined(__x86_64__)) && !defined(_WIN32)
// stack_btm - this is the frame record {fp, lr} of `_lh_boundary_entry`
#define BOUNDARY_FRAME_RECORD_OFFSET (BOUNDARY_LR_OFFSET + 8)
#endif

#ifdef SCALANATIVE_FRAME_POINTERS
/* Rebases the chain of copied frame records, which still link the old copy,
 * from `record` up to `bottom`. Stops at a link that does not point higher
 * into the fragment, e.g. past a frame without a frame record: frames above
 * it keep frame pointers into the old copy. Returns whether it got to
 * `bottom`. */
static bool rebase_frame_records(void **record, void *low, void **bottom,
                                 ptrdiff_t diff) {
    if ((uintptr_t)record < (uintptr_t)low)
        return false;
    while (record < bottom) {
        uintptr_t next = (uintptr_t)record[0] + diff;
        if (next <= (uintptr_t)record || next > (uintptr_t)bottom ||
            (next & (sizeof(void *) - 1)) != 0)
            return false;
        record = record[0] = (void **)next;
    }
    return record == bottom;
}
#endif

#if defined(SCALANATIVE_FRAME_POINTERS) && defined(BOUNDARY_FRAME_RECORD_OFFSET)
/* Whether the frame records from the caller's one link up to the boundary
 * `label`, so that resuming can rebase them all. Not after a frame without a
 * frame record that reuses the frame pointer register, e.g. of a library:
 * it would restore its caller's frame pointer into the old copy. */
NO_SANITIZE __attribute__((noinline)) bool
scalanative_continuation_multishot_frames_linked(
    ContinuationBoundaryLabel label) {
    Handler *it = handlers_load();
    while (it != NULL && it->id != label)
        it = it->next;
    // A missing boundary is reported by suspend
    if (it == NULL || it->stack_btm == NULL)
        return true;
    uintptr_t bottom = (uintptr_t)it->stack_btm - BOUNDARY_FRAME_RECORD_OFFSET;
    uintptr_t record = (uintptr_t)__builtin_frame_address(0);
    while (record < bottom) {
        uintptr_t next = *(uintptr_t *)record;
        if (next <= record || next > bottom ||
            (next & (sizeof(void *) - 1)) != 0)
            return false;
        record = next;
    }
    return record == bottom;
}
#else
bool scalanative_continuation_multishot_frames_linked(
    ContinuationBoundaryLabel label) {
    return true;
}
#endif

/* Frames of functions that spill vectors of 256 or 512 bits are aligned to the
 * size of the vector, so a fragment moves only by a multiple of the largest. */
#define FRAGMENT_ALIGNMENT ((uintptr_t)64)

/* How far to move an address of a fragment down, so that its distance from
 * where the continuation was captured is a multiple of the alignment. */
static inline size_t fragment_misalignment(const Continuation *continuation,
                                           uintptr_t target) {
    return (target - (uintptr_t)continuation->stack_top) &
           (FRAGMENT_ALIGNMENT - 1);
}

/* Bytes that _lh_resume_entry saves between its caller and the fragment. */
#if defined(_WIN32) && defined(__x86_64__)
#define RESUME_ENTRY_FRAME 240
#elif defined(_WIN32) && defined(__aarch64__)
#define RESUME_ENTRY_FRAME 160
#else
#define RESUME_ENTRY_FRAME 0
#endif

/* Extra bytes below the copied fragment when using heap fallback, so the
 * resumed code can push new frames without SIGBUS. */
#define HEAP_FRAGMENT_SLACK ((size_t)(64 * 1024))

// Room for __continuation_resume_impl below the fragment it copies.
#define RESUME_STACK_RESERVE ((size_t)(16 * 1024))

// Set when the resumer reserved no stack for the fragment: the frame of
// __continuation_resume_impl then lies where the fragment would be copied.
static SN_ThreadLocal bool resume_fragment_unreserved = false;

// Whether a fragment of `size` bytes fits on the stack below the caller. Not
// when the caller itself runs on a heap fragment, outside of the bounds.
NO_SANITIZE __attribute__((noinline)) static bool
fragment_fits_on_stack(ptrdiff_t size) {
    ThreadInfo *ti = scalanative_currentThreadInfo();
    if (ti->stackTop == NULL || ti->stackBottom == NULL)
        return true;
    uintptr_t lo = (uintptr_t)ti->stackTop, hi = (uintptr_t)ti->stackBottom;
    uintptr_t sp = (uintptr_t)_lh_get_sp();
    // the guard pages, then the frame of __continuation_resume_impl
    size_t reserve =
        scalanative_StackOverflowGuards_size() + RESUME_STACK_RESERVE;
    return lo <= sp && sp < hi && sp - lo > (size_t)size + reserve;
}

// Resumes the continuation to [tail - size, tail), returning to `ret_addr`.
// `ret_fp`, the resumer's frame pointer, is passed on 64-bit outside Windows.
NO_SANITIZE
void __continuation_resume_impl(void *tail, Continuation *continuation,
                                void *out, void *ret_addr, void *ret_fp) {
    // Allocate all values up front so we know how many to deal with.
    Handler *h_tail, *h_head; // new handler chain
    ptrdiff_t diff;           // pointer difference and stack size
    void *target;             // our target stack
    void **new_return_slot;   // new return slot
    lh_jmp_buf return_buf;
    int use_heap = 0;

    target = (void *)((uintptr_t)tail - (uintptr_t)continuation->size);
    diff = continuation_address_diff(target, continuation->stack_top);

    /* Use a heap-allocated fragment (reused from
     * continuation->heap_stack_fragment or newly allocated via
     * continuation_alloc_fn) if the stack has no room: the resumer has then
     * not reserved any, so this frame overlaps the target. When we later resume
     * on a carrier with enough stack, set heap_stack_fragment = NULL so the GC
     * can reclaim it (no free; allocator is non-moving GC). */
    {
        use_heap = resume_fragment_unreserved ||
                   (uintptr_t)_lh_get_sp() > (uintptr_t)target;
        resume_fragment_unreserved = false;
        if (use_heap) {
            size_t need = (size_t)continuation->size + HEAP_FRAGMENT_SLACK +
                          FRAGMENT_ALIGNMENT;
            if (continuation->heap_stack_fragment != NULL &&
                continuation->heap_fragment_alloc_size >= need) {
                target = continuation->heap_stack_fragment;
            } else {
                /* Drop old fragment (GC will reclaim); alloc via same
                 * allocator as continuation so GC is aware. */
                continuation->heap_stack_fragment = NULL;
                continuation->heap_fragment_alloc_size = 0;
                void *block = continuation_alloc_fn((unsigned long)need,
                                                    continuation->alloc_arg);
                if (block == NULL) {
                    DELIMCC_ERROR_ABORT(
                        "__continuation_resume_impl: continuation_alloc_fn("
                        "%lu) failed for heap fallback; carrier stack "
                        "overflow\n",
                        (unsigned long)need);
                }
                continuation->heap_stack_fragment = block;
                continuation->heap_fragment_alloc_size = need;
                target = block;
            }
            target = (char *)target + HEAP_FRAGMENT_SLACK + FRAGMENT_ALIGNMENT;
            target = (char *)target -
                     fragment_misalignment(continuation, (uintptr_t)target);
            diff = continuation_address_diff(target, continuation->stack_top);
        } else {
            continuation->heap_stack_fragment = NULL;
            continuation->heap_fragment_alloc_size = 0;
        }
    }

    // set up stuff
    memcpy(return_buf, continuation->buf, ASM_JMPBUF_SIZE);

#if !defined(__i386__) // 32 bit platforms don't have an alignment restriction?
    assert((diff & (FRAGMENT_ALIGNMENT - 1)) == 0);
#endif
    debug_printf(
        "diff is %td, stack (size = %td) goes %p~%p -> %p~%p | original "
        "cont = %p [%p]\n",
        diff, continuation->size, continuation->stack_top,
        (void *)((uintptr_t)continuation->stack_top +
                 (uintptr_t)continuation->size),
        target, tail, continuation, continuation->stack);
#define fixed_addr(X)                                                          \
    continuation_rebase_ptr((const void *)(X), continuation->stack_top, target)
/* When resuming to a heap fragment, rebased pointers can land outside the
 * fragment (e.g. continuation_contains_stack_address uses above_slack);
 * clamp so we never store a pointer past the end of the fragment. */
#define fixed_addr_clamped(X)                                                  \
    (use_heap                                                                  \
         ? clamp_ptr_to_fragment(fixed_addr(X), target, continuation->size)    \
         : (fixed_addr(X)))
#define fix_addr(X) X = fixed_addr_clamped(X)
/**
 * Fix stack-derived registers in the saved jmp buffer.
 *
 * Besides SP/FP, some general-purpose callee-saved registers may also hold
 * stack-derived pointers (for example addresses of locals spilled across
 * calls). After stack relocation we must rebase any such values.
 */
#define jmpbuf_fix_slot_if_stack_addr(buf, offset)                             \
    do {                                                                       \
        void *saved_reg = (buf)[(offset)];                                     \
        if (saved_reg != NULL &&                                               \
            continuation_contains_stack_address(continuation, saved_reg)) {    \
            (buf)[(offset)] = fixed_addr_clamped(saved_reg);                   \
        }                                                                      \
    } while (0)

#if defined(__aarch64__)
#if defined(__APPLE__) || defined(_WIN32)
/* x18 is the platform register on Apple and Windows (per-thread TLS base).
   It must never be saved, restored, or rebased across carrier threads.
   setjmp.S keeps slot 0 reserved for layout compatibility, but leaves x18
   untouched there and stores x19 at slot 1. */
#define jmpbuf_fix_general_registers(buf)                                      \
    do {                                                                       \
        /* slot 0 = x18: intentionally skipped on Apple */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 1);  /* x19 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 2);  /* x20 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 3);  /* x21 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 4);  /* x22 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 5);  /* x23 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 6);  /* x24 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 7);  /* x25 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 8);  /* x26 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 9);  /* x27 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 10); /* x28 */                    \
    } while (0)
#else
/* Non-Apple ARM64: x18 may be a general-purpose callee-saved register. */
#define jmpbuf_fix_general_registers(buf)                                      \
    do {                                                                       \
        jmpbuf_fix_slot_if_stack_addr((buf), 0);  /* x18 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 1);  /* x19 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 2);  /* x20 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 3);  /* x21 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 4);  /* x22 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 5);  /* x23 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 6);  /* x24 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 7);  /* x25 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 8);  /* x26 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 9);  /* x27 */                    \
        jmpbuf_fix_slot_if_stack_addr((buf), 10); /* x28 */                    \
    } while (0)
#endif
#elif defined(__x86_64__) &&                                                   \
    (defined(__linux__) || defined(__APPLE__) || defined(__FreeBSD__) ||       \
     defined(__OpenBSD__) || defined(__NetBSD__))
#define jmpbuf_fix_general_registers(buf)                                      \
    do {                                                                       \
        jmpbuf_fix_slot_if_stack_addr((buf), 1); /* rbx */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 4); /* r12 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 5); /* r13 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 6); /* r14 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 7); /* r15 */                     \
    } while (0)
#elif defined(__i386__) && (defined(__linux__) || defined(__APPLE__))
#define jmpbuf_fix_general_registers(buf)                                      \
    do {                                                                       \
        jmpbuf_fix_slot_if_stack_addr((buf), 1); /* ebx */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 2); /* edi */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 3); /* esi */                     \
    } while (0)
#elif defined(__x86_64__) && defined(_WIN64)
#define jmpbuf_fix_general_registers(buf)                                      \
    do {                                                                       \
        jmpbuf_fix_slot_if_stack_addr((buf), 0); /* rdx */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 1); /* rbx */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 4); /* rsi */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 5); /* rdi */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 6); /* r12 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 7); /* r13 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 8); /* r14 */                     \
        jmpbuf_fix_slot_if_stack_addr((buf), 9); /* r15 */                     \
    } while (0)
#else
#define jmpbuf_fix_general_registers(buf) ((void)0)
#endif

/* Rebase stack-derived values in the jmp_buf. SP and FP are always adjusted;
 * callee-saved GPRs are rebased only if they fall in the continuation stack
 * range. The LR/PC slot must NEVER be rebased (C3: it is a code address). */
#define jmpbuf_fix(buf)                                                        \
    do {                                                                       \
        fix_addr((buf)[JMPBUF_STACK_POINTER_OFFSET]);                          \
        jmpbuf_fix_slot_if_stack_addr((buf), JMPBUF_FRAME_POINTER_OFFSET);     \
        jmpbuf_fix_general_registers((buf));                                   \
    } while (0)
    // clone the handler chain, with fixes.
    h_head = h_tail = (Handler *)fixed_addr_clamped(continuation->handlers);
    jmpbuf_fix(return_buf);
    // copy and fix the remaining information in the continuation
    new_return_slot = (void **)fixed_addr_clamped(continuation->return_slot);
    // install the memory
    Asan_unpoison(target, (size_t)continuation->size);
    memcpy(target, continuation->stack, continuation->size);
    /* Do not rewrite arbitrary stack words here.
     * Rewriting non-pointer values that happen to look like stack addresses can
     * corrupt frame data under heavy continuation churn. */
    // fix the handlers in cont->stack (continuation_rebase_ptr preserves NULL)
    for (;;) {
        fix_addr(h_tail->result);
        if (h_tail->stack_btm != NULL) {
            if (continuation_contains_stack_address(continuation,
                                                    h_tail->stack_btm)) {
                fix_addr(h_tail->stack_btm);
            } else {
                /* stack_btm was from another stack (e.g. stale from
                 * same-carrier prior run). Rebase would produce a wrong value;
                 * clamp to the high end of the new fragment so it is in-range
                 * and won't cause SIGBUS when the resumed code uses it. */
                h_tail->stack_btm =
                    (char *)target + (uintptr_t)continuation->size;
            }
        }
        jmpbuf_fix(h_tail->buf);
        if (h_tail->next != NULL) {
            h_tail->next = (Handler *)fixed_addr_clamped(h_tail->next);
            h_tail = h_tail->next;
        } else
            break;
    }
    // install the handlers and fix the return buf
    handler_install(h_head, h_tail);

    // set return value for the return slot (must be non-null; suspend always
    // sets continuation->return_slot)
    if (new_return_slot == NULL) {
        DELIMCC_ERROR_ABORT("__continuation_resume_impl: return_slot is null "
                            "(continuation=%p)\n",
                            (void *)continuation);
    }
    *new_return_slot = out;
    // fix the return address of the bottom of our new stack fragment.
    *(void **)((char *)target + continuation->size - BOUNDARY_LR_OFFSET) =
        ret_addr;
#ifdef BOUNDARY_FRAME_RECORD_OFFSET
    // and link its frame record to the resumer's
    void **bottom = (void **)((char *)target + continuation->size -
                              BOUNDARY_FRAME_RECORD_OFFSET);
    bottom[0] = ret_fp;
#endif
#ifdef SCALANATIVE_FRAME_POINTERS
    // Only reported: foreign code in the fragment may keep no frame records
    bool rebased = rebase_frame_records(
        (void **)return_buf[JMPBUF_FRAME_POINTER_OFFSET], target, bottom, diff);
    if (!rebased)
        debug_printf("continuation %p: frame records not rebased up to the "
                     "boundary\n",
                     (void *)continuation);
    (void)rebased;
#endif
#ifdef _WIN32
    rebase_saved_registers(return_buf, continuation->stack_top,
                           continuation->size, target);
#endif
    _lh_longjmp(return_buf, 1);
#undef fixed_addr
#undef fixed_addr_clamped
#undef fix_addr
#undef jmpbuf_fix_slot_if_stack_addr
#undef jmpbuf_fix_general_registers
#undef jmpbuf_fix
}

/* Returned by `resume_below` when it does not resume. */
static char misaligned_frames;

/* Resumes the continuation right below this frame, or returns
 * `misaligned_frames` if its frames would be misaligned there.
 *
 * This frame and the ones of its callers can be captured and moved while the
 * continuation runs. They must not keep addresses of the stack, except for
 * handlers, or have a dynamic size, which needs a frame pointer: only builds
 * with frame records update it. */
NO_SANITIZE __noinline static void *resume_below(Continuation *continuation,
                                                 void *out) {
#if !defined(__i386__)
    uintptr_t target = (uintptr_t)_lh_get_sp() - RESUME_ENTRY_FRAME -
                       (uintptr_t)continuation->size;
    if (fragment_misalignment(continuation, target) != 0)
        return &misaligned_frames;
#endif
    /*
     * Why we need a setjmp/longjmp.
     *
     * `resume` stack doesn't know which registers are changed, and so we
     * basically need to save all of them. setjmp/longjmp-ing to the same place
     * is the easiest way to do so.
     *
     * Why we need a Handler.
     *
     * Resumed computation might suspend on a parent, and mess up the setjmp
     * buffer that way.
     *
     * Exception escape: when the resumed body throws and unwinding returns
     * _URC_END_OF_STACK, the exception backend longjmps here. Handlers can nest
     * across nested resume calls, so we must restore the previous handler
     * (instead of blindly clearing TLS) on both normal and exceptional paths.
     */
    volatile Exception caught = NULL;
    jmp_buf exception_env;
    volatile Handler *saved_handlers = handlers_load();
    volatile ContinuationBoundaryLabel label = 0;
    volatile int resume_handler_pushed = 0;
    ContinuationExceptionHandler previous_exception_handler =
        scalanative_continuation_exception_handler();
    if (SN_CONTINUATION_SETJMP(exception_env) != 0) {
        if (resume_handler_pushed) {
            handlers_store((Handler *)saved_handlers);
            resume_handler_pushed = 0;
        }
        scalanative_continuation_exception_handler_set(
            previous_exception_handler);
        return scalanative_continuation_exception_to_failure(caught);
    }
#if defined(SCALANATIVE_USING_CPP_EXCEPTIONS) || defined(_WIN32)
    scalanative_terminate_handler_install();
#endif
    ContinuationExceptionHandler exception_handler = {
        .env = &exception_env, .exception_slot = (Exception *)&caught};
    scalanative_continuation_exception_handler_set(exception_handler);

    volatile void *resume_out = out;
    volatile void *result = NULL; // we need to force the compiler to re-read
    // this from stack every time.
    label = next_label_count();
    Handler h = {.id = label, .result = &result, .stack_btm = NULL};
    handler_push(&h);
    resume_handler_pushed = 1;
    if (_lh_setjmp(h.buf) == 0) {
        // Without room for the fragment the stack pointer must not move past
        // the end of the stack; the fragment goes to the heap.
        resume_fragment_unreserved =
            !fragment_fits_on_stack(continuation->size);
        ptrdiff_t reserved =
            resume_fragment_unreserved ? 0 : continuation->size;
        result = _lh_resume_entry(reserved, continuation, (void *)resume_out);
        handler_head_longjmp(1, label);
    }
    // Not `saved_handlers`: when this frame was captured and moved, only the
    // links between handlers were updated.
    handlers_store(h.next);
    resume_handler_pushed = 0;
    scalanative_continuation_exception_handler_set(
        previous_exception_handler); /* normal return path */

    return (void *)result;
}

/* Calls `resume_below` from a frame that is larger by `SIZE`. The frames differ
 * by 16 bytes, so one of the four is right for any alignment. */
#define RESUME_PADDED(SIZE)                                                    \
    NO_SANITIZE __noinline static void *resume_padded_##SIZE(                  \
        Continuation *continuation, void *out) {                               \
        char padding[SIZE];                                                    \
        void *result = resume_below(continuation, out);                        \
        /* Keeps the whole array and this frame during the call */             \
        __asm__ volatile("" : : "r"(padding) : "memory");                      \
        return result;                                                         \
    }
RESUME_PADDED(16)
RESUME_PADDED(32)
RESUME_PADDED(48)
RESUME_PADDED(64)
#undef RESUME_PADDED

void *scalanative_continuation_multishot_resume(Continuation *continuation,
                                                void *out) {
    void *result = resume_below(continuation, out);
    if (result == &misaligned_frames)
        result = resume_padded_16(continuation, out);
    if (result == &misaligned_frames)
        result = resume_padded_32(continuation, out);
    if (result == &misaligned_frames)
        result = resume_padded_48(continuation, out);
    if (result == &misaligned_frames)
        result = resume_padded_64(continuation, out);
    if (result == &misaligned_frames)
        DELIMCC_ERROR_ABORT("continuation_resume: misaligned frames\n");
    return result;
}

#ifdef SN_ASAN
#pragma clang attribute pop
#endif

#endif
