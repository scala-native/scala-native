#ifndef SCALANATIVE_OBJECT_HEADER_H
#define SCALANATIVE_OBJECT_HEADER_H

/* Layout of objects and of their class metadata (RTTI), shared by the runtime
 * and by every GC. Keep in sync with codegen.CommonMemoryLayouts and
 * codegen.RuntimeTypeInformation. */

#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <wchar.h>
#include "gc/shared/GCTypes.h"
#include "limits.h"
#include "assert.h"

/* Bits of BaseRtti.flags, keep in sync with
 * codegen.RuntimeTypeInformation.Flags */
#define RTTI_FLAG_IS_INTERFACE (1 << 0)
#define RTTI_FLAG_IS_PRIMITIVE (1 << 1)
#define RTTI_FLAG_IS_ARRAY (1 << 2)
/* Arrays only, bits 3-4: how the GC scans the elements */
#define RTTI_ARRAY_SCAN_MASK (3 << 3)
#define RTTI_ARRAY_SCAN_NONE (0 << 3)         // primitive values
#define RTTI_ARRAY_SCAN_REFERENCES (1 << 3)   // references
#define RTTI_ARRAY_SCAN_CONSERVATIVE (2 << 3) // raw bytes, up to a limit
/* Bits 5-6: subclasses of java.lang.ref.Reference */
#define RTTI_REFERENCE_KIND_MASK (3 << 5)
#define RTTI_REFERENCE_KIND_WEAK (1 << 5)
#define RTTI_REFERENCE_KIND_SOFT (2 << 5)
#define RTTI_REFERENCE_KIND_PHANTOM (3 << 5)
/* Traits only, bits 8-31: low 24 bits of the itable key */
#define RTTI_TRAIT_KEY_SHIFT 8
/* Classes only, bit 7: the GC calls the object tracer for every marked
 * instance, see shared/GCHooks.h */
#define RTTI_FLAG_HAS_OBJECT_TRACER (1 << 7)
/* Arrays only, bits 8-15: number of dimensions */
#define RTTI_ARRAY_DIMENSIONS_SHIFT 8
/* Classes, bits 16-31: hash of the class name, see codegen.StableHash */
#define RTTI_CLASS_KEY_SHIFT 16

/* Terminates each section of a class reference map, see Rtti.refFieldOffsets */
#define LAST_FIELD_OFFSET -1

/* Length of the lineage stored inline in class RTTI, keep in sync with
 * codegen.CommonMemoryLayouts.LineageSize */
#define SCALANATIVE_RTTI_LINEAGE_SIZE 8

/* The lock state of an object: a 2-bit tag and the contended bit, see
 * runtime.monitor.LockWord. It never refers to the heap. */
#define LOCK_WORD_STATE_MASK ((uint32_t)0x7)

/* Only multithreaded programs have lock words. A compact header is a single
 * word, its lower half is the lock word. The build defines
 * SCALANATIVE_COMPACT_OBJECT_HEADER, see codegen.ClassReference. */
#if defined(SCALANATIVE_MULTITHREADING_ENABLED) &&                             \
    !defined(SCALANATIVE_COMPACT_OBJECT_HEADER)
#define USES_LOCKWORD 1
#endif

typedef struct StringObject StringObject;

struct BaseRtti;
struct Rtti;

/* Header of every object, of arrays and of the RTTI itself, which is an
 * instance of java.lang.Class. Read and write it only with the Object_*
 * functions defined below.
 *
 * On 64-bit targets the first word holds a class reference: the signed
 * offset in bytes from __scalanative_class_base to the class RTTI. It is in
 * the bits SCALANATIVE_COMPACT_CLASS_REF_SHIFT and above. The bits below are
 * reserved and zero, except for the lock state of a compact header. The build
 * sets the shift, see codegen.ClassReference.
 * If the shift is not defined, the first word is a pointer to the class
 * RTTI. */
#ifdef SCALANATIVE_COMPACT_CLASS_REF_SHIFT
#define USES_COMPACT_CLASS_REF 1
_Static_assert(sizeof(void *) == 8,
               "compact class references need a 64-bit target");
#ifdef SCALANATIVE_COMPACT_OBJECT_HEADER
_Static_assert(__BYTE_ORDER__ == __ORDER_LITTLE_ENDIAN__,
               "the lock word is at the address of a compact header");
_Static_assert(SCALANATIVE_COMPACT_CLASS_REF_SHIFT == 32,
               "the class reference is the upper half of a compact header");
#define OBJECT_HEADER_LOCK_MASK ((uint64_t)LOCK_WORD_STATE_MASK)
#else
#define OBJECT_HEADER_LOCK_MASK ((uint64_t)0)
#endif
#define OBJECT_HEADER_RESERVED_MASK                                            \
    (((((uint64_t)1) << SCALANATIVE_COMPACT_CLASS_REF_SHIFT) - 1) &            \
     ~OBJECT_HEADER_LOCK_MASK)

/* Defined by generated code, see codegen.ClassBase. Hidden: do not load its
 * address from the global offset table. */
#ifdef _WIN32
extern char __scalanative_class_base[];
#else
extern char __scalanative_class_base[] __attribute__((visibility("hidden")));
#endif
#endif

typedef struct ObjectHeader {
#if defined(SCALANATIVE_COMPACT_OBJECT_HEADER)
    // Separate fields: the class is read while other threads lock the object
    _Alignas(uint64_t) uint32_t lockWord; // lock state and reserved bits
    int32_t classRef;
#elif defined(USES_COMPACT_CLASS_REF)
    uint64_t classRef; // class reference, the bits below it are zero
#else
    struct Rtti *rtti; // class of the object
#endif
#ifdef USES_LOCKWORD
    // Lock state only, see LOCK_WORD_STATE_MASK. An Int at the start of a word
    _Alignas(word_t) uint32_t lockWord;
#endif
} ObjectHeader;

/* Slot of an open-addressing table of implemented traits, see codegen.ITable.
 * A NULL trait marks an empty slot. */
typedef struct ITableEntry {
    struct BaseRtti *trait;
    void **vtable;
} ITableEntry;

typedef struct Rtti {
    // Fields shared by all classes
    struct BaseRtti {
        ObjectHeader header; // of a java.lang.Class
        int32_t flags;       // RTTI_FLAG_*
        int32_t interfacesCount;
        struct BaseRtti **interfaces; // all implemented traits
        StringObject *name;
    } rt;
    // Fields defined only for instantiable types (classes)
    int32_t size;
    int32_t superclassCount; // 0 for java.lang.Object and primitives
    union {
        // Classes: offsets in bytes, from the object start, of reference
        // fields, -1, then of raw pointer fields scanned conservatively, -1
        int32_t *refFieldOffsets;
        // Arrays: RTTI of the element type
        struct Rtti *componentType;
    };
    int32_t itableMask;  // itable size - 1, size is a power of two
    int32_t itableShift; // lookups start at (key >> shift) & mask
    ITableEntry *itable; // ITableEntry[itableMask + 1]
    // Superclasses from the root, then the class itself, then NULLs:
    // lineage[superclassCount] is the class itself
    struct Rtti *lineage[SCALANATIVE_RTTI_LINEAGE_SIZE];
    // Classes with more superclasses: the next entries of the lineage, laid
    // out like `lineage` and this link; NULL otherwise
    void **nextLineage;
} Rtti;

typedef word_t *Field_t;

typedef struct {
    ObjectHeader header;
    Field_t fields[0];
} Object;

typedef struct {
    ObjectHeader header;
    int32_t length;
    int32_t stride;
} ArrayHeader;

typedef struct {
    ArrayHeader header;
    uint16_t values[0];
} CharArray;

typedef struct StringObject {
    ObjectHeader header;
    // Object fields
    // Best effort, order of fields is not guaranteed
    CharArray *value;
    int32_t offset;
    int32_t count;
    int32_t cached_hash_code;
} StringObject;

/* java.lang.ref.Reference: codegen.FieldLayout pins the referent right after
 * the header in every reference object */
typedef struct {
    ObjectHeader header;
    Object *referent;
} ReferenceObject;

#ifdef USES_COMPACT_CLASS_REF
/* Checks that the reserved bits of a header are zero. Only in builds with
 * GC_ASSERTIONS or without NDEBUG. */
static inline void ObjectHeader_CheckReserved(const ObjectHeader *header) {
#if defined(GC_ASSERTIONS) || !defined(NDEBUG)
#ifdef SCALANATIVE_COMPACT_OBJECT_HEADER
    uint64_t bits = __atomic_load_n(&header->lockWord, __ATOMIC_RELAXED);
#else
    uint64_t bits = header->classRef;
#endif
    if ((bits & OBJECT_HEADER_RESERVED_MASK) != 0) {
        fprintf(stderr,
                "Fatal error: reserved bits of an object header are set: "
                "0x%016llx\n",
                (unsigned long long)bits);
        abort();
    }
#else
    (void)header;
#endif
}
#endif

/* The class of an object */
static inline Rtti *Object_Rtti(const Object *object) {
#ifdef USES_COMPACT_CLASS_REF
    ObjectHeader_CheckReserved(&object->header);
#ifdef SCALANATIVE_COMPACT_OBJECT_HEADER
    int64_t offset = object->header.classRef;
#else
    int64_t offset =
        (int64_t)object->header.classRef >> SCALANATIVE_COMPACT_CLASS_REF_SHIFT;
#endif
    return (Rtti *)(__scalanative_class_base + offset);
#else
    return object->header.rtti;
#endif
}

/* Sets the class of a new object and clears the reserved bits */
static inline void Object_SetRtti(Object *object, Rtti *rtti) {
#ifdef USES_COMPACT_CLASS_REF
    ptrdiff_t offset = (const char *)rtti - __scalanative_class_base;
    assert(offset == (ptrdiff_t)(int32_t)offset);
#ifdef SCALANATIVE_COMPACT_OBJECT_HEADER
    object->header.lockWord = 0;
    object->header.classRef = (int32_t)offset;
#else
    object->header.classRef = ((uint64_t)offset)
                              << SCALANATIVE_COMPACT_CLASS_REF_SHIFT;
#endif
#else
    object->header.rtti = rtti;
#endif
}

#ifdef USES_LOCKWORD
/* The lock word of an object, see runtime.monitor in Scala */
static inline uint32_t Object_LockWord(const Object *object) {
    return __atomic_load_n(&object->header.lockWord, __ATOMIC_RELAXED);
}
#endif

static inline bool Rtti_HasFlag(const Rtti *rtti, int32_t flag) {
    return (rtti->rt.flags & flag) != 0;
}

static inline bool Object_IsArray(const Object *object) {
    return Rtti_HasFlag(Object_Rtti(object), RTTI_FLAG_IS_ARRAY);
}

static inline int32_t Rtti_ArrayScan(const Rtti *rtti) {
    return rtti->rt.flags & RTTI_ARRAY_SCAN_MASK;
}

static inline size_t Array_Stride(const ArrayHeader *header) {
    // clang would optimize it to llvm.max(stride, 1)
    // negative stride is used only for blob array
    int32_t stride = header->stride;
    return (stride > 0) ? (size_t)stride : 1;
}

static inline size_t BlobArray_ScannableLimit(const ArrayHeader *header) {
    assert(Rtti_ArrayScan(Object_Rtti((const Object *)header)) ==
           RTTI_ARRAY_SCAN_CONSERVATIVE);
    size_t length = (size_t)header->length;
    size_t limit = (size_t)-header->stride; // limit is stored as negative
    return (limit < length) ? limit : length;
}

static inline int32_t Rtti_ReferenceKind(const Rtti *rtti) {
    return rtti->rt.flags & RTTI_REFERENCE_KIND_MASK;
}

/* RTTI_REFERENCE_KIND_*, 0 for objects other than references */
static inline int32_t Object_ReferenceKind(const Object *object) {
    return Rtti_ReferenceKind(Object_Rtti(object));
}

/* Not in the reference map, see immix_commix/References.h */
static inline Field_t *Reference_ReferentField(const Object *object) {
    assert(Object_ReferenceKind(object) != 0);
    return (Field_t *)&((ReferenceObject *)object)->referent;
}

/* Debug check, with -DGC_ASSERTIONS: the lock words of `object` and of its
 * class hold only lock state; of compact headers, the reserved bits are zero.
 * Run for every object a collection marks. */
static inline void Object_AssertLockWords(const Object *object) {
#if defined(USES_LOCKWORD) && defined(GC_ASSERTIONS)
    uint32_t objectLock = Object_LockWord(object);
    uint32_t classLock = Object_LockWord((const Object *)Object_Rtti(object));
    if (((objectLock | classLock) & ~LOCK_WORD_STATE_MASK) != 0) {
        fprintf(stderr,
                "Fatal error: lock word of object %p or of its class holds "
                "more than lock state: 0x%08x, 0x%08x\n",
                (void *)object, objectLock, classLock);
        abort();
    }
#elif defined(SCALANATIVE_COMPACT_OBJECT_HEADER) && defined(GC_ASSERTIONS)
    // The header of the object was checked when its class was decoded
    ObjectHeader_CheckReserved(&Object_Rtti(object)->rt.header);
#else
    (void)object;
#endif
}

/* Returns a wide string containg Class.name of given object based on UTF-8
 * java.lang.String value.
 * Caller of this function is responsible for freeing returned pointer. Function
 * can fail if StringObject layout does not match the runtime layout
 */
static inline wchar_t *Object_nameWString(Object *object) {
    // Depending on platform wchar_t might be 2 or 4 bytes
    // Always convert Scala Char to wchar_t
    CharArray *strChars = Object_Rtti(object)->rt.name->value;
    int nameLength = strChars->header.length;
    wchar_t *buf = calloc(nameLength + 1, sizeof(wchar_t));
    for (int i = 0; i < nameLength; i++) {
        buf[i] = (wchar_t)strChars->values[i];
    }
    buf[nameLength] = 0;
    return buf;
}

#endif // SCALANATIVE_OBJECT_HEADER_H
