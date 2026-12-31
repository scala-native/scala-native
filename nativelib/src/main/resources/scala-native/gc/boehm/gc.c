#if defined(SCALANATIVE_GC_BOEHM)
// Native hosts can create OS workers even in single-threaded Scala builds.
#define GC_THREADS

// The build resolves these legacy compile options into SCALANATIVE_GC_CONFIG_*
// defines, GC_INIT must not apply them again on top of the resolved values.
#undef GC_INITIAL_HEAP_SIZE
#undef GC_MAXIMUM_HEAP_SIZE

#include <gc/gc.h>
#include <gc/gc_mark.h>
#include "shared/ScalaNativeGC.h"
#include "shared/GCHooks.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "shared/GCConfig.h"
#include "shared/Parsing.h"
#include "shared/Time.h"
#include "shared/jmx.h"
#include "shared/AllocationCounter.h"
#include "immix_commix/CommonConstants.h"
#include "nativeThreadTLS.h"
#include "externalThreadGC.h"

static SN_ThreadLocal GC_MutatorThreadState executionState =
    GC_MutatorThreadState_Managed;

// At the moment we rely on the conservative
// mode of Boehm GC as our garbage collector.
static WeakReferencesCollectedCallback weakReferencesCollectedCallback = NULL;
static void GC_CALLBACK handleOnCollectionEvent(GC_EventType event);
static void GC_CALLBACK weakRefFinalizer(void *obj, void *client_data);

// GC_add_roots aborts after a few thousand ranges (e.g. open Zones), so
// custom roots are kept in a list, modified only under the allocation lock.
typedef struct Root {
    void *low, *high;
    struct Root *next;
} Root;
static Root *customRoots = NULL;
// The heap size limit applied by scalanative_GC_init, SIZE_MAX if there is none
static size_t heapLimit = SIZE_MAX;
static GC_push_other_roots_proc defaultPushOtherRoots = NULL;

static void pushRange(void *ctx, void *low, void *high) {
    (void)ctx;
    GC_push_all_eager(low, high);
}

static void GC_CALLBACK pushCustomRoots(void) {
    if (defaultPushOtherRoots != NULL)
        defaultPushOtherRoots();
    for (Root *it = customRoots; it != NULL; it = it->next)
        GC_push_all_eager(it->low, it->high);
    GCHooks_scanDynamicRoots(pushRange, NULL);
}

// =============================
// shared/GCHooks.h

void scalanative_GC_pause_collections(void) { GC_disable(); }
void scalanative_GC_resume_collections(void) { GC_enable(); }

// The low end of the stack set by set_running_stack, NULL on the own one
static SN_ThreadLocal void *runningLow = NULL;

#if GC_VERSION_MAJOR > 8 || (GC_VERSION_MAJOR == 8 && GC_VERSION_MINOR >= 2)
void scalanative_GC_running_stack(void **low, void **bottom) {
    struct GC_stack_base base;
    GC_get_my_stackbottom(&base);
    *low = runningLow;
    *bottom = base.mem_base;
}

static void *GC_CALLBACK setStackBottom(void *bottom) {
    struct GC_stack_base base = {.mem_base = bottom};
    GC_set_stackbottom(NULL, &base);
    return NULL;
}

void scalanative_GC_set_running_stack(void *low, void *bottom) {
    runningLow = low;
    GC_call_with_alloc_lock(setStackBottom, bottom);
}
#elif !defined(_WIN32)
// Before 8.2 the stack bottom of a thread cannot be moved. A thread found on
// its registered alternate stack is scanned from its stack pointer to the
// end of that stack instead, which is what a running coroutine needs.
static SN_ThreadLocal void *runningBottom = NULL;

void scalanative_GC_running_stack(void **low, void **bottom) {
    *low = runningLow;
    *bottom = runningBottom;
}

void scalanative_GC_set_running_stack(void *low, void *bottom) {
    runningLow = low;
    runningBottom = bottom;
    if (low == NULL)
        GC_register_altstack(NULL, 0, NULL, 0);
    else
        GC_register_altstack(NULL, 0, low,
                             (GC_word)((char *)bottom - (char *)low));
}
#else
void scalanative_GC_running_stack(void **low, void **bottom) {
    *low = runningLow;
    *bottom = NULL;
}

void scalanative_GC_set_running_stack(void *low, void *bottom) {
    (void)low;
    (void)bottom;
    fprintf(stderr, "Running on another stack needs Boehm GC 8.2 or newer\n");
    abort();
}
#endif

// Boehm does not know the class of what it marks: owners are traced through
// an anchor, an object of its own kind whose mark procedure calls the
// tracer. Free objects are cleared except for their first word.
static unsigned tracedAnchorKind;
static _Atomic(GC_ObjectTracerFn *) anchorTracer;

typedef struct MarkStack {
    struct GC_ms_entry *top;
    struct GC_ms_entry *limit;
} MarkStack;

// Reads stacks and ASan's fake frames, redzones included
NO_SANITIZE static void markRange(void *ctx, void *low, void *high) {
    MarkStack *stack = ctx;
    for (void **word = low; word < (void **)high; word++) {
        stack->top = GC_MARK_AND_PUSH(*word, stack->top, stack->limit, word);
    }
}

static struct GC_ms_entry *GC_CALLBACK
markTracedAnchor(GC_word *anchor, struct GC_ms_entry *markStack,
                 struct GC_ms_entry *markStackLimit, GC_word env) {
    (void)env;
    void **fields = (void **)anchor;
    GC_ObjectTracerFn *tracer = atomic_load(&anchorTracer);
    if (fields[1] == NULL || tracer == NULL)
        return markStack;
    MarkStack stack = {markStack, markStackLimit};
    tracer(fields, markRange, &stack);
    return stack.top;
}

void **scalanative_GC_trace_owned(void *owner, GC_ObjectTracerFn *ownerTracer,
                                  GC_ObjectTracerFn *tracer) {
    (void)owner;
    (void)ownerTracer;
    GC_ObjectTracerFn *current = NULL;
    if (!atomic_compare_exchange_strong(&anchorTracer, &current, tracer) &&
        current != tracer) {
        fprintf(stderr, "Only one kind of memory can be traced by the GC\n");
        abort();
    }
    void **anchor =
        GC_generic_malloc(2 * sizeof(void *), (int)tracedAnchorKind);
    if (anchor == NULL) {
        fprintf(stderr, "Out of memory for an object traced by the GC\n");
        abort();
    }
    return anchor;
}

static void initTracedAnchorKind(void) {
    unsigned proc = GC_new_proc(markTracedAnchor);
    tracedAnchorKind =
        GC_new_kind(GC_new_free_list(), GC_MAKE_PROC(proc, 0), 0, 1);
}

static void *GC_CALLBACK addRoot(void *root) {
    ((Root *)root)->next = customRoots;
    customRoots = (Root *)root;
    return NULL;
}

static void *GC_CALLBACK removeRoots(void *range) {
    Root *r = (Root *)range;
    Root **link = &customRoots;
    while (*link != NULL) {
        Root *it = *link;
        if (it->low >= r->low && it->high <= r->high) {
            *link = it->next;
            free(it);
        } else {
            link = &it->next;
        }
    }
    return NULL;
}

void scalanative_GC_init() {
    /* Boehm GC reads GC_INITIAL_HEAP_SIZE and GC_MAXIMUM_HEAP_SIZE on its own
     * in GC_INIT, the sizes set in the build apply only without them. A value
     * that is not a valid size makes GC_INIT remove the limit, so the sizes of
     * the build are applied after it.
     */
    GC_INIT();
    if (Parse_Env_Is_Size("GC_MAXIMUM_HEAP_SIZE"))
        heapLimit = Parse_Env_Or_Default("GC_MAXIMUM_HEAP_SIZE", 0);
#ifdef SCALANATIVE_GC_CONFIG_MAX_HEAP_SIZE
    else {
        heapLimit = (size_t)SCALANATIVE_GC_CONFIG_MAX_HEAP_SIZE;
        GC_set_max_heap_size((GC_word)heapLimit);
    }
#endif
    // Boehm GC ignores a limit of 0
    if (heapLimit == 0)
        heapLimit = SIZE_MAX;
#ifdef SCALANATIVE_GC_CONFIG_INITIAL_HEAP_SIZE
    if (!Parse_Env_Is_Size("GC_INITIAL_HEAP_SIZE")) {
        size_t initial = (size_t)SCALANATIVE_GC_CONFIG_INITIAL_HEAP_SIZE;
        size_t current = GC_get_heap_size();
        if (initial > current)
            GC_expand_hp(initial - current);
    }
#endif
    // GC_INIT creates the initial heap even when it exceeds the limit
    size_t heapSize = GC_get_heap_size();
    if (heapLimit < heapSize)
        heapLimit = heapSize;
    defaultPushOtherRoots = GC_get_push_other_roots();
    GC_set_push_other_roots(pushCustomRoots);
    initTracedAnchorKind();
    GC_allow_register_threads();
    // Keep this hook enabled at all times to collect Boehm GC statistics.
    GC_set_on_collection_event(handleOnCollectionEvent);
    // Drive Java-side weak reference processing through Boehm finalizers.
    GC_set_java_finalization(1);
    AllocationCounter_init();
}

// Counted like Immix and Commix; also Boehm's granule
static inline void countAllocation(size_t size) {
    AllocationCounter_add((size + ALLOCATION_ALIGNMENT - 1) &
                          ALLOCATION_ALIGNMENT_INVERSE_MASK);
}

void *scalanative_GC_alloc(Rtti *info, size_t size) {
    Object *alloc = (Object *)GC_malloc(size);
    countAllocation(size);
    Object_SetRtti((Object *)alloc, info);
    return (void *)alloc;
}

void *scalanative_GC_alloc_small(Rtti *info, size_t size) {
    return scalanative_GC_alloc(info, size);
}

void *scalanative_GC_alloc_large(Rtti *info, size_t size) {
    return scalanative_GC_alloc(info, size);
}

void *scalanative_GC_alloc_array(Rtti *info, size_t length, size_t stride) {
    size_t size = info->size + length * stride;
    ArrayHeader *alloc;
    if (Rtti_ArrayScan(info) != RTTI_ARRAY_SCAN_NONE)
        alloc = (ArrayHeader *)GC_malloc(size);
    else
        alloc = (ArrayHeader *)GC_malloc_atomic(size);
    memset(alloc, 0, size);
    countAllocation(size);
    Object_SetRtti((Object *)alloc, info);
    alloc->length = length;
    alloc->stride = stride;
    return (void *)alloc;
}

size_t scalanative_GC_get_init_heapsize() {
    return Parse_Env_Or_Default("GC_INITIAL_HEAP_SIZE",
                                GC_CONFIG_INITIAL_HEAP_SIZE_OR(0L));
}

size_t scalanative_GC_get_max_heapsize() {
    struct GC_prof_stats_s *stats =
        (struct GC_prof_stats_s *)malloc(sizeof(struct GC_prof_stats_s));
    GC_get_prof_stats(stats, sizeof(struct GC_prof_stats_s));
    size_t heap_sz = stats->heapsize_full;
    free(stats);
    return Parse_Env_Or_Default("GC_MAXIMUM_HEAP_SIZE",
                                GC_CONFIG_MAX_HEAP_SIZE_OR(heap_sz));
}

size_t scalanative_GC_get_used_heapsize() {
    struct GC_prof_stats_s stats = {};
    GC_get_prof_stats(&stats, sizeof(struct GC_prof_stats_s));
    size_t heap_sz = stats.heapsize_full;
    size_t unmapped_bytes = stats.unmapped_bytes;
    return heap_sz - unmapped_bytes;
}

size_t scalanative_GC_get_total_heapsize() {
    GC_word heapSize = 0;
    GC_get_heap_usage_safe(&heapSize, NULL, NULL, NULL, NULL);
    return (size_t)heapSize;
}

size_t scalanative_GC_get_free_heapsize() {
    GC_word heapSize = 0, freeBytes = 0;
    GC_get_heap_usage_safe(&heapSize, &freeBytes, NULL, NULL, NULL);
    return freeBytes < heapSize ? (size_t)freeBytes : (size_t)heapSize;
}

void scalanative_GC_get_heap_usage(size_t *total, size_t *free) {
    GC_word heapSize = 0, freeBytes = 0;
    GC_get_heap_usage_safe(&heapSize, &freeBytes, NULL, NULL, NULL);
    *total = (size_t)heapSize;
    *free = freeBytes < heapSize ? (size_t)freeBytes : (size_t)heapSize;
}

size_t scalanative_GC_get_heap_limit() { return heapLimit; }

size_t scalanative_GC_stats_collection_total() {
    return jmx_stats_get_collection_total();
}

size_t scalanative_GC_stats_collection_duration_total() {
    return jmx_stats_get_collection_duration_total();
}

void scalanative_GC_collect() { GC_gcollect(); }

void scalanative_GC_set_weak_references_collected_callback(
    WeakReferencesCollectedCallback callback) {
    weakReferencesCollectedCallback = callback;
}

// Weak and phantom referents are hidden pointers, cleared once collected
void scalanative_GC_weak_ref_init(void **field) {
    void *referent = *field;
    if (referent == NULL)
        return;
    *field = (void *)GC_HIDE_POINTER(referent);
    GC_general_register_disappearing_link(field, referent);
    GC_register_finalizer_no_order(referent, weakRefFinalizer, NULL, NULL,
                                   NULL);
}

static void *GC_CALLBACK revealReferent(void *field) {
    GC_hidden_pointer hidden = *(GC_hidden_pointer *)field;
    return hidden == 0 ? NULL : GC_REVEAL_POINTER(hidden);
}

void *scalanative_GC_weak_ref_get(void **field) {
    // Under the lock, so that the referent is not collected while revealed
    return GC_call_with_alloc_lock(revealReferent, field);
}

/* Compares hidden pointers: nothing is revealed, so no lock is needed. The
 * caller holds `object`, its link is not cleared meanwhile. */
bool scalanative_GC_weak_ref_refers_to(void **field, void *object) {
    GC_hidden_pointer expected = object == NULL ? 0 : GC_HIDE_POINTER(object);
    return *(volatile GC_hidden_pointer *)field == expected;
}

void scalanative_GC_weak_ref_clear(void **field) {
    GC_unregister_disappearing_link(field);
    *field = NULL;
}

static void GC_CALLBACK handleOnCollectionEvent(GC_EventType event) {
    static volatile size_t gcCollectionStart_ns = -1L;
    switch (event) {
    case GC_EVENT_START:
        gcCollectionStart_ns = (size_t)Time_current_nanos();
        break;

    case GC_EVENT_MARK_START:
        GCHooks_markStarted();
        break;

    case GC_EVENT_MARK_END:
        GCHooks_markCompleted();
        break;

    case GC_EVENT_END: {
        if (gcCollectionStart_ns > 0) {
            size_t end_ns = (size_t)Time_current_nanos();
            jmx_stats_record_collection(gcCollectionStart_ns, end_ns);
            gcCollectionStart_ns = 0;
        }
        break;
    }

    default:
        break;
    }
}

static void GC_CALLBACK weakRefFinalizer(void *obj, void *client_data) {
    (void)obj;
    (void)client_data;
    if (weakReferencesCollectedCallback != NULL &&
        currentThreadInfo.isInitialized) {
        weakReferencesCollectedCallback();
    }
}

#ifdef SCALANATIVE_MULTITHREADING_ENABLED
#ifdef _WIN32
HANDLE scalanative_GC_CreateThread(LPSECURITY_ATTRIBUTES threadAttributes,
                                   SIZE_T stackSize, ThreadStartRoutine routine,
                                   RoutineArgs args, DWORD creationFlags,
                                   DWORD *threadId) {
    return AllocationCounter_createThread(
        (AllocationCounter_CreateThreadFn)GC_CreateThread, threadAttributes,
        stackSize, routine, args, creationFlags, threadId);
}
#else
int scalanative_GC_pthread_create(pthread_t *thread, pthread_attr_t *attr,
                                  ThreadStartRoutine routine,
                                  RoutineArgs args) {
    return AllocationCounter_createThread(
        (AllocationCounter_CreateThreadFn)GC_pthread_create, thread, attr,
        routine, args);
}
#endif
#endif // SCALANATIVE_MULTITHREADING_ENABLED

// ScalaNativeGC interface stubs. Boehm GC relies on STW using signal handlers
void scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState state) {
    executionState = state;
}

bool scalanative_externalGC_isRegistered(void) {
    return GC_thread_is_registered() != 0;
}
bool scalanative_externalGC_register(void) {
    struct GC_stack_base base;
    if (GC_get_stack_base(&base) != GC_SUCCESS)
        return false;
    base.mem_base = currentThreadInfo.stackBottom;
    int status = GC_register_my_thread(&base);
    executionState = GC_MutatorThreadState_Unmanaged;
    AllocationCounter_register();
    return status == GC_SUCCESS || status == GC_DUPLICATE;
}
bool scalanative_externalGC_rebind(void) {
    // Boehm registration belongs to the OS thread. An existing registration
    // already describes this thread's stack; a new owner registers its own.
    return scalanative_externalGC_isRegistered() ||
           scalanative_externalGC_register();
}
void scalanative_externalGC_unregister(void) {
    AllocationCounter_unregister();
    GC_unregister_my_thread();
}
void *scalanative_externalGC_saveContext(ThreadInfo *info) {
    (void)info;
    return (void *)(uintptr_t)1;
}
bool scalanative_externalGC_restoreContext(void *context) {
    (void)context;
    executionState = GC_MutatorThreadState_Unmanaged;
    return scalanative_externalGC_isRegistered() ||
           scalanative_externalGC_register();
}
void scalanative_externalGC_returnToHost(void) {}
void scalanative_externalGC_admit(void) {
    executionState = GC_MutatorThreadState_Managed;
}
GC_MutatorThreadState scalanative_externalGC_state(void) {
    return executionState;
}
bool scalanative_externalGC_addRoots(void *low, void *high) {
    Root *root = malloc(sizeof(Root));
    if (root == NULL)
        return false;
    root->low = low;
    root->high = high;
    GC_call_with_alloc_lock(addRoot, root);
    return true;
}

void scalanative_GC_yield() {}

void scalanative_GC_add_roots(void *addr_low, void *addr_high) {
    if (!scalanative_externalGC_addRoots(addr_low, addr_high))
        abort();
}

void scalanative_GC_remove_roots(void *addr_low, void *addr_high) {
    Root range = {addr_low, addr_high, NULL};
    GC_call_with_alloc_lock(removeRoots, &range);
}
#endif
