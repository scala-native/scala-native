/* Allocates from short-lived threads attached to Commix, and checks that
 * reachable objects keep their contents. Usage: stress sweep|weak|release
 * SECONDS */
#include "externalThreadGC.h"
#include "gc/shared/Time.h"
#include "objectHeader.h"
#include <limits.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/* Runtime functions the collector refers to, defined in Scala */
#define UNEXPECTED(name)                                                       \
    void name(void) {                                                          \
        fprintf(stderr, "unexpected " #name "\n");                             \
        abort();                                                               \
    }
UNEXPECTED(scalanative_createOutOfMemoryError)
UNEXPECTED(scalanative_throw)
UNEXPECTED(scalanative_throwOutOfMemoryErrorFallback)
UNEXPECTED(scalanative_throwStackOverflowError)
void StackTrace_PrintStackTrace(void) {}
size_t scalanative_page_size(void) { return sysconf(_SC_PAGESIZE); }

/* Compact headers hold the offset of the class from this symbol, 0 is free */
extern struct Classes {
    int64_t unused;
    Rtti class, node, weak, bytes, refs;
} classes __asm__("__scalanative_class_base");

typedef struct Node {
    ObjectHeader header;
    struct Node *next;
    ArrayHeader *data;
    int64_t id;
} Node;
typedef struct Weak {
    ReferenceObject reference;
    struct Weak *next;
} Weak;
typedef struct Refs {
    ArrayHeader header;
    Weak *items[];
} Refs;

#define END LAST_FIELD_OFFSET
static int32_t noRefs[] = {END, END};
static int32_t nodeRefs[] = {offsetof(Node, next), offsetof(Node, data), END,
                             END};
static int32_t weakRefs[] = {offsetof(Weak, next), END, END};
struct Classes classes = {
    .class = {.size = 72, .superclassCount = 1, .refFieldOffsets = noRefs},
    .node = {.size = sizeof(Node),
             .superclassCount = 1,
             .refFieldOffsets = nodeRefs},
    .weak = {.rt = {.flags = RTTI_REFERENCE_KIND_WEAK},
             .size = sizeof(Weak),
             .superclassCount = 1,
             .refFieldOffsets = weakRefs},
    .bytes = {.rt = {.flags = RTTI_FLAG_IS_ARRAY}, .size = 16},
    .refs = {.rt = {.flags = RTTI_FLAG_IS_ARRAY | RTTI_ARRAY_SCAN_REFERENCES},
             .size = 16}};

#define CHECK(condition, id)                                                   \
    do {                                                                       \
        if (!(condition)) {                                                    \
            fprintf(stderr, "corrupted: %s, id %ld\n", #condition,             \
                    (long)(id));                                               \
            abort();                                                           \
        }                                                                      \
    } while (0)

static ArrayHeader *newBytes(size_t length, uint8_t tag) {
    ArrayHeader *array = scalanative_GC_alloc_array(&classes.bytes, length, 1);
    uint8_t *data = (uint8_t *)(array + 1);
    for (size_t i = 0; i < length; i += 64)
        CHECK(data[i] == 0, i);
    memset(data, tag, length);
    return array;
}

static void checkNodes(Node *node, int max) {
    for (int i = 0; node != NULL && i < max; i++, node = node->next) {
        CHECK(Object_Rtti((Object *)node) == &classes.node, node->id);
        CHECK(Object_Rtti((Object *)node->data) == &classes.bytes, node->id);
        size_t length = node->data->length;
        uint8_t *data = (uint8_t *)(node->data + 1);
        CHECK(data[0] == (uint8_t)node->id, node->id);
        CHECK(data[length / 2] == (uint8_t)node->id, node->id);
        CHECK(data[length - 1] == (uint8_t)node->id, node->id);
    }
}

/* Keeps the last 8 to 72 nodes. Locals are volatile to be on the stack. */
static void NOINLINE stressSweep(void) {
    enum { ALLOCATIONS = 1000, LARGE_EVERY = 20 };
    Node *volatile kept = NULL;
    for (int i = 0; i < ALLOCATIONS; i++) {
        size_t length = i % LARGE_EVERY == 0 ? 9000 + (i * 3701L) % 1000000
                                             : 256 + (i & 255);
        ArrayHeader *volatile data = newBytes(length, (uint8_t)i);
        Node *node = scalanative_GC_alloc_small(&classes.node, sizeof(Node));
        node->next = kept;
        node->data = data;
        node->id = i;
        kept = node;
        if (i % 64 == 0) {
            checkNodes(kept, 72);
            for (int k = 0; k < 7 && node->next != NULL; k++)
                node = node->next;
            node->next = NULL;
        }
        scalanative_GC_yield();
    }
    checkNodes(kept, 72);
}

/* Chains of weak references to the last of the chain. It is reachable, but
 * marked after all the others, and few long chains outlast the other work. */
static void NOINLINE stressWeak(void) {
    enum { CHAINS = 700, COLLECTIONS = 20 };
#define CHAIN_LENGTH(chain) ((chain) % 100 == 50 ? 20000 : 3)
    Refs *volatile chains =
        scalanative_GC_alloc_array(&classes.refs, CHAINS, sizeof(Weak *));
    for (int chain = 0; chain < CHAINS; chain++) {
        Weak *volatile last = NULL;
        for (int i = 0; i < CHAIN_LENGTH(chain); i++) {
            Weak *weak =
                scalanative_GC_alloc_small(&classes.weak, sizeof(Weak));
            if (last == NULL)
                last = weak;
            weak->reference.referent = (Object *)last;
            weak->next = chains->items[chain];
            chains->items[chain] = weak;
            scalanative_GC_yield();
        }
    }
    for (int i = 0; i < COLLECTIONS; i++) {
        scalanative_GC_collect();
        for (int k = 0; k < 2000; k++) {
            newBytes(256, 1);
            scalanative_GC_yield();
        }
        for (int chain = 0; chain < CHAINS; chain++) {
            int length = 0;
            for (Weak *weak = chains->items[chain]; weak != NULL;
                 weak = weak->next, length++) {
                CHECK(Object_Rtti((Object *)weak) == &classes.weak, chain);
                CHECK(weak->reference.referent != NULL, chain);
            }
            CHECK(length == CHAIN_LENGTH(chain), chain);
        }
    }
}

static atomic_int shrinks;

/* About 36 MB, of which it returns one array in 16 */
static Node *NOINLINE growHeap(void) {
    enum { ALLOCATIONS = 400, KEPT_EVERY = 16 };
    Node *volatile all = NULL;
    Node *volatile kept = NULL;
    for (int i = 0; i < ALLOCATIONS; i++) {
        size_t length =
            i % 4 == 0 ? 9000 + (i * 370111L) % 500000 : 256 + (i & 255);
        if (i % 100 == 99)
            length = 2500 << 10; /* 79 blocks */
        ArrayHeader *volatile data = newBytes(length, (uint8_t)i);
        bool keep = i % KEPT_EVERY == 0;
        Node *node = scalanative_GC_alloc_small(&classes.node, sizeof(Node));
        node->next = keep ? kept : all;
        node->data = data;
        node->id = i;
        if (keep)
            kept = node;
        else
            all = node;
        scalanative_GC_yield();
    }
    checkNodes(all, ALLOCATIONS);
    return kept;
}

/* The heap grows, gives scattered free blocks back to the OS and grows into
 * them again */
static void NOINLINE stressRelease(void) {
    enum { ROUNDS = 4 };
    for (int i = 0; i < ROUNDS; i++) {
        Node *volatile kept = growHeap();
        size_t grown = scalanative_GC_get_total_heapsize();
        /* The second one waits for the sweep of the first, which releases */
        scalanative_GC_collect();
        scalanative_GC_collect();
        if (scalanative_GC_get_total_heapsize() < grown)
            atomic_fetch_add(&shrinks, 1);
        checkNodes(kept, INT_MAX);
    }
}

static void (*scenario)(void);
static int repeat;
static long long deadline;

static void *runAttached(void *unused) {
    ThreadInfo info = {0};
    if (!scalanative_detectExternalThreadStack(&info))
        abort();
    currentThreadInfo = info;
    if (!scalanative_externalGC_register())
        abort();
    scalanative_externalGC_saveContext(&info);
    for (int i = 0; i < repeat; i++) {
        scalanative_externalGC_admit();
        scenario();
        scalanative_GC_set_mutator_thread_state(
            GC_MutatorThreadState_Unmanaged);
        scalanative_externalGC_returnToHost();
    }
    scalanative_externalGC_unregister();
    return NULL;
}

static void *spawnThreads(void *unused) {
    while (Time_current_millis() < deadline) {
        pthread_t thread;
        if (pthread_create(&thread, NULL, runAttached, NULL) != 0)
            abort();
        pthread_join(thread, NULL);
    }
    return NULL;
}

int main(int argc, char **argv) {
    if (argc != 3)
        return 2;
    bool weak = strcmp(argv[1], "weak") == 0;
    bool release = strcmp(argv[1], "release") == 0;
    scenario = weak ? stressWeak : release ? stressRelease : stressSweep;
    repeat = weak || release ? 1 : 8;
    int threadCount = weak ? 1 : release ? 4 : 8;
    pthread_t threads[8];

    scalanative_setupCurrentThreadInfo(__builtin_frame_address(0), 1 << 20,
                                       true);
    scalanative_GC_init();
    scalanative_GC_set_mutator_thread_state(GC_MutatorThreadState_Unmanaged);
    deadline = Time_current_millis() + atoi(argv[2]) * 1000LL;
    for (int i = 0; i < threadCount; i++)
        if (pthread_create(&threads[i], NULL, spawnThreads, NULL) != 0)
            abort();
    for (int i = 0; i < threadCount; i++)
        pthread_join(threads[i], NULL);
    if (release)
        CHECK(shrinks > 0, 0);
    printf("%zu collections\n", scalanative_GC_stats_collection_total());
    fflush(stdout);
    _Exit(0);
}
