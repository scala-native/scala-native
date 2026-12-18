#include "symbolTable.h"

#if defined(SCALANATIVE_SYMBOL_TABLE)

#include <stdatomic.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>

#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <sys/mman.h>
#endif

// Layout emitted by codegen.llvm.SymbolTableCodeGen
#define SN_SYMTAB_MAGIC 0x54534e53u
#define SN_SYMTAB_VERSION 1u
// Without an exact function start (leaf functions have no unwind info), an
// address is attributed to the preceding method only up to this distance.
#define SN_SYMTAB_MAX_LEAF_SIZE (64 * 1024)

typedef struct {
    uint32_t magic;
    uint32_t version;
    uint32_t count;
    uint32_t stringsOffset;
} SymbolTableHeader;

typedef struct {
    int32_t function; // relative to the header
    uint32_t owner;   // offsets into the strings
    uint32_t method;
} SymbolTableEntry;

typedef struct {
    int32_t function;
    uint32_t index;
} SortedEntry;

// Offset of the function's first instruction
static inline int32_t entryFunction(const SymbolTableEntry *entry) {
    return (int32_t)((uintptr_t)entry->function & ~SCALANATIVE_THUMB_BIT);
}

static atomic_bool indexStarted = false;
static _Atomic(SortedEntry *) sortedIndex = NULL;

// Emitted by SymbolTableCodeGen
#if defined(_WIN32)
#define SN_HIDDEN
#else
#define SN_HIDDEN __attribute__((visibility("hidden")))
#endif
extern const SymbolTableHeader __scalanative_symbol_table SN_HIDDEN;

static const SymbolTableHeader *findTable(void) {
    const SymbolTableHeader *header = &__scalanative_symbol_table;
    if (header->magic != SN_SYMTAB_MAGIC ||
        header->version != SN_SYMTAB_VERSION ||
        header->stringsOffset !=
            sizeof(SymbolTableHeader) +
                (uint64_t)header->count * sizeof(SymbolTableEntry)) {
        return NULL;
    }
    return header;
}

static void siftDown(SortedEntry *a, size_t root, size_t n) {
    for (;;) {
        size_t child = 2 * root + 1;
        if (child >= n) {
            return;
        }
        if (child + 1 < n && a[child + 1].function > a[child].function) {
            child++;
        }
        if (a[root].function >= a[child].function) {
            return;
        }
        SortedEntry tmp = a[root];
        a[root] = a[child];
        a[child] = tmp;
        root = child;
    }
}

// Heap sort: no allocation or recursion, usable when the process crashed
static void sortEntries(SortedEntry *a, size_t n) {
    for (size_t i = n / 2; i > 0; i--) {
        siftDown(a, i - 1, n);
    }
    for (size_t i = n; i > 1; i--) {
        SortedEntry tmp = a[0];
        a[0] = a[i - 1];
        a[i - 1] = tmp;
        siftDown(a, 0, i - 1);
    }
}

// Built once, by the first caller. Others scan linearly until it is ready.
static SortedEntry *buildIndex(const SymbolTableHeader *header) {
    bool expected = false;
    if (header->count == 0 ||
        !atomic_compare_exchange_strong(&indexStarted, &expected, true)) {
        return NULL;
    }
    size_t size = header->count * sizeof(SortedEntry);
#if defined(_WIN32)
    SortedEntry *index =
        VirtualAlloc(NULL, size, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (index == NULL) {
        return NULL;
    }
#else
    SortedEntry *index = mmap(NULL, size, PROT_READ | PROT_WRITE,
                              MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (index == MAP_FAILED) {
        return NULL;
    }
#endif
    const SymbolTableEntry *entries = (const SymbolTableEntry *)(header + 1);
    for (uint32_t i = 0; i < header->count; i++) {
        index[i].function = entryFunction(&entries[i]);
        index[i].index = i;
    }
    sortEntries(index, header->count);
    atomic_store_explicit(&sortedIndex, index, memory_order_release);
    return index;
}

int scalanative_symbol_table_lookup(uintptr_t ip, uintptr_t start, char *buffer,
                                    size_t length, size_t *offset) {
    const SymbolTableHeader *header = findTable();
    if (header == NULL) {
        return -1;
    }
    SortedEntry *sorted =
        atomic_load_explicit(&sortedIndex, memory_order_acquire);
    if (sorted == NULL) {
        sorted = buildIndex(header);
    }
    const SymbolTableEntry *entries = (const SymbolTableEntry *)(header + 1);

    // Return addresses may point past the end of a call's function
    int64_t key =
        (int64_t)(intptr_t)((start != 0 ? ip - 1 : ip) - (uintptr_t)header);
    if (key < INT32_MIN || key > INT32_MAX) {
        return -1;
    }
    // The last entry at or below key, and the first entry above it
    int64_t best = INT64_MIN, next = INT64_MAX;
    uint32_t bestIndex = 0;
    if (sorted != NULL) {
        size_t lo = 0, hi = header->count;
        while (lo < hi) {
            size_t mid = lo + (hi - lo) / 2;
            if (sorted[mid].function <= key) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        if (lo > 0) {
            best = sorted[lo - 1].function;
            bestIndex = sorted[lo - 1].index;
        }
        if (lo < header->count) {
            next = sorted[lo].function;
        }
    } else {
        for (uint32_t i = 0; i < header->count; i++) {
            int64_t f = entryFunction(&entries[i]);
            if (f <= key && f > best) {
                best = f;
                bestIndex = i;
            } else if (f > key && f < next) {
                next = f;
            }
        }
    }
    if (best == INT64_MIN) {
        return -1;
    }
    // The unwinder's start is a lower bound: linkers merge identical adjacent
    // ARM EHABI entries, so it may be a preceding function's start
    if (start != 0
            ? best < (int64_t)(intptr_t)(start - (uintptr_t)header)
            : key - best >= SN_SYMTAB_MAX_LEAF_SIZE || next == INT64_MAX) {
        return -1;
    }

    const char *strings = (const char *)header + header->stringsOffset;
    const char *owner = strings + entries[bestIndex].owner;
    const char *method = strings + entries[bestIndex].method;
    int len = owner[0] == '\0'
                  ? snprintf(buffer, length, "%s", method)
                  : snprintf(buffer, length, "_SM%zu%sD%zu%sE", strlen(owner),
                             owner, strlen(method), method);
    if (len < 0 || (size_t)len >= length) {
        return -1;
    }
    if (offset != NULL) {
        *offset = ip - ((uintptr_t)header + (intptr_t)best);
    }
    return 0;
}

#endif
