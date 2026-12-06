#include "symbolTable.h"
#include "staticSections.h"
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

enum { NotStarted = 0, Building = 1, Unsorted = 2, Sorted = 3, Missing = -1 };

static int state = NotStarted;
static const SymbolTableHeader *table = NULL;
static SortedEntry *sorted = NULL;

static const SymbolTableHeader *findTable(void) {
    const SNStaticSection *section = scalanative_static_symtab_section();
    uintptr_t start = ((uintptr_t)section->start + 3) & ~(uintptr_t)3;
    uintptr_t end = (uintptr_t)section->end;
    // COFF may pad between the section start marker and the table
    for (uintptr_t p = start; p + sizeof(SymbolTableHeader) <= end; p += 4) {
        const SymbolTableHeader *header = (const SymbolTableHeader *)p;
        if (header->magic != SN_SYMTAB_MAGIC) {
            continue;
        }
        if (header->version != SN_SYMTAB_VERSION ||
            header->stringsOffset !=
                sizeof(SymbolTableHeader) +
                    (uint64_t)header->count * sizeof(SymbolTableEntry) ||
            p + header->stringsOffset > end) {
            return NULL;
        }
        return header;
    }
    return NULL;
}

static void *allocatePages(size_t size) {
#if defined(_WIN32)
    return VirtualAlloc(NULL, size, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
#else
    void *mem =
        mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0);
    return mem == MAP_FAILED ? NULL : mem;
#endif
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

static int initialize(void) {
    int expected = NotStarted;
    if (!__atomic_compare_exchange_n(&state, &expected, Building, 0,
                                     __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
        return expected;
    }
    const SymbolTableHeader *header = findTable();
    if (header == NULL) {
        __atomic_store_n(&state, Missing, __ATOMIC_RELEASE);
        return Missing;
    }
    table = header;
    const SymbolTableEntry *entries = (const SymbolTableEntry *)(header + 1);
    SortedEntry *index =
        header->count > 0
            ? (SortedEntry *)allocatePages(header->count * sizeof(SortedEntry))
            : NULL;
    int result = Unsorted;
    if (index != NULL) {
        for (uint32_t i = 0; i < header->count; i++) {
            index[i].function = entries[i].function;
            index[i].index = i;
        }
        sortEntries(index, header->count);
        sorted = index;
        result = Sorted;
    }
    __atomic_store_n(&state, result, __ATOMIC_RELEASE);
    return result;
}

int scalanative_symbol_table_lookup(uintptr_t ip, uintptr_t start, char *buffer,
                                    size_t length, size_t *offset) {
    int current = __atomic_load_n(&state, __ATOMIC_ACQUIRE);
    if (current == NotStarted) {
        current = initialize();
    }
    if (current == Missing) {
        return -1;
    }
    // While another thread (or a crash on this one) is sorting, scan linearly
    const SymbolTableHeader *header = current == Building ? findTable() : table;
    if (header == NULL) {
        return -1;
    }
    const SymbolTableEntry *entries = (const SymbolTableEntry *)(header + 1);

    int64_t key = (int64_t)((start != 0 ? start : ip) - (uintptr_t)header);
    if (key < INT32_MIN || key > INT32_MAX) {
        return -1;
    }
    // The last entry at or below key, and the first entry above it
    int64_t best = INT64_MIN, next = INT64_MAX;
    uint32_t bestIndex = 0;
    if (current == Sorted) {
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
            int64_t f = entries[i].function;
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
    if (start != 0
            ? best != key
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
    if (len < 0) {
        return -1;
    }
    if (offset != NULL) {
        *offset = ip - ((uintptr_t)header + (intptr_t)best);
    }
    return 0;
}
