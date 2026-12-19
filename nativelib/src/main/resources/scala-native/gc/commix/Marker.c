#if defined(SCALANATIVE_GC_COMMIX)
#include "immix_commix/ObjectTracer.h"
#include "shared/GCTypes.h"
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <setjmp.h>
#include "Marker.h"
#include "WeakReferences.h"
#include "immix_commix/References.h"
#include "immix_commix/Object.h"
#include "State.h"
#include "immix_commix/ObjectSize.h"
#include "datastructures/GreyPacket.h"
#include "GCThread.h"
#include "Phase.h"
#include "shared/ThreadUtil.h"
#include "SyncGreyLists.h"
#include "stackOverflowGuards.h"

// Marking uses multiple threads in parallel. Note that there is no need to
// synchronize on any of the mark bytes in BlockMeta, LineMeta or ObjectMeta,
// because marking is idempotent. If we mark an object that has been already
// marked, it stays marked. When we check if the object has been marked, it
// could return an older state with allocated. This can cause us to re-trace
// a single object multiple times, but it is not as bad as the overhead caused
// by something like test-and-set or compare-and-swap. Marking uses grey packets
// to synchronize between threads. A grey packet is a fixed size list that
// contains pointers to objects for marking. Grey packets are kept in it own
// separate memory region (see heap->greyPacketsStart).
//
// Marking starts with the application (mutator) thread tracing the roots which
// produces the initial grey packets. See `Marker_MarkRoots`.
// Each marker has a grey packet with references to check ("in" packet).
// When it finds a new unmarked object the marker puts a pointer to
// it in the "out" packet. When the "in" packet is empty it gets
// another from the full packet list and returns the empty one to the empty
// packet list. Similarly, when the "out" packet get full, marker gets another
// empty packet and pushes the full one on the full packet list.
// Marking is done when all the packets are empty in the empty packet list or
// with only WeakRefereces in the WeakReference packet list. weakRefOut packets
// are used to hold weakReferences found during the marking phase. This way, in
// nullify phase it can be checked if their held objects were marked or not and
// their fields can be set accordingly.
//
// An object can have different number of outgoing pointers. Therefore, the
// number of objects to check per packet varies and packets take different
// amount of time to process. Marking cannot complete until the thread with the
// most work is done. Very large packets (in terms of work) can slow the marking
// down. To mitigate this we count the number of objects traced. If it goes over
// a threshold (MARK_MAX_WORK_PER_PACKET) then we transfer half of the remaining
// items to a packet and add that packet to the full packet list. We can also
// get object arrays larger than most packets. The object arrays are split into
// special fixed size (ARRAY_SPLIT_THRESHOLD) range packets which are added to
// full packets. The remainder is processed immediately. See
// `Marker_splitIncomingPacket` and `Marker_splitObjectArray`
//
// Depending on the number of full packets in the list `Marker_MarkAndScale` can
// start new threads. This is done on the master gc thread after each packet
// processed. The mutator and GC marking for the entire marking phase
// see `Marker_MarkUtilDone`, but other threads stop themselves when they cannot
// find any more full packets. If we left these threads running they would
// continuously query for new packets spending CPU resources, slowing other
// threads and not doing any work.
//
// The grey packet pool has a fixed size (GREY_PACKET_RATIO of the max heap),
// while the grey set of a large live heap can exceed it. A marker that needs
// an empty packet must never wait for one while it holds packets: every other
// marker may be doing the same, and nobody would return any. Instead, objects
// that find no packet go to a thread-local overflow stack, which the marker
// drains through its own `in` packet before taking more work or returning its
// packets. While a marker holds `in`, `Marker_IsMarkDone` stays false, so the
// overflow is never lost. WeakReferences that find no packet are handed to
// WeakReferences directly.

typedef struct {
    Object **items;
    size_t size;
    size_t capacity;
} MarkOverflow;

/* Marking runs on GC threads even in single-threaded builds, so this is
 * always thread-local. */
static _Thread_local MarkOverflow overflow;

static void Marker_pushOverflow(Object *object) {
    if (overflow.size == overflow.capacity) {
        size_t capacity =
            overflow.capacity == 0 ? GREY_PACKET_ITEMS : overflow.capacity * 2;
        Object **items = realloc(overflow.items, capacity * sizeof(Object *));
        if (items == NULL) {
            Heap_exitWithOutOfMemory("for the mark overflow stack");
        }
        overflow.items = items;
        overflow.capacity = capacity;
    }
    overflow.items[overflow.size++] = object;
}

static void Marker_releaseOverflow() {
    assert(overflow.size == 0);
    free(overflow.items);
    overflow.items = NULL;
    overflow.capacity = 0;
}

/* Moves up to a packet worth of overflow objects into an empty packet. */
static void Marker_refillFromOverflow(GreyPacket *packet) {
    assert(GreyPacket_IsEmpty(packet));
    size_t count =
        overflow.size < GREY_PACKET_ITEMS ? overflow.size : GREY_PACKET_ITEMS;
    overflow.size -= count;
    memcpy(packet->items, overflow.items + overflow.size,
           count * sizeof(Stack_Type));
    packet->size = (uint16_t)count;
    packet->type = grey_packet_reflist;
}

/* May return NULL when all grey packets are in flight (e.g. many refrange
 * slices queued). Only a thread that holds no packets may wait for one, see
 * `Marker_takeEmptyPacket`. */
static inline GreyPacket *Marker_tryTakeEmptyPacket(Heap *heap, Stats *stats) {
    return SyncGreyLists_takeEmptyPacket(heap, stats);
}

static GreyPacket *Marker_takeEmptyPacket(Heap *heap, Stats *stats) {
    GreyPacket *packet;
    while ((packet = Marker_tryTakeEmptyPacket(heap, stats)) == NULL) {
        thread_yield();
    }
    return packet;
}

static inline GreyPacket *Marker_takeFullPacket(Heap *heap, Stats *stats) {
    GreyPacket *packet = SyncGreyLists_takeNotEmptyPacket(
        heap, stats, &heap->mark.full, mark_waiting);

    assert(packet == NULL || packet->type == grey_packet_refrange ||
           packet->size > 0);
    return packet;
}

static inline void Marker_giveEmptyPacket(Heap *heap, Stats *stats,
                                          GreyPacket *packet) {
    SyncGreyLists_giveEmptyPacket(heap, stats, packet);
}

static inline void Marker_giveFullPacket(Heap *heap, Stats *stats,
                                         GreyPacket *packet) {
    assert(packet->type == grey_packet_refrange || packet->size > 0);
    SyncGreyLists_giveNotEmptyPacket(heap, stats, &heap->mark.full, packet);
}

static inline void Marker_giveWeakRefPacket(Heap *heap, Stats *stats,
                                            GreyPacket *packet) {
    if (!GreyPacket_IsEmpty(packet)) {
        SyncGreyLists_giveNotEmptyPacket(heap, stats, &heap->mark.foundWeakRefs,
                                         packet);
    } else {
        SyncGreyLists_giveEmptyPacket(heap, stats, packet);
    }
}

void Marker_markObject(Heap *heap, Stats *stats, GreyPacket **outHolder,
                       GreyPacket **outWeakRefHolder, Bytemap *bytemap,
                       Object *object, ObjectMeta *objectMeta) {
    assert(ObjectMeta_IsAllocated(objectMeta) ||
           ObjectMeta_IsMarked(objectMeta));
    assert(Object_Rtti(object) != NULL);
    assert(Object_Size(object) != 0);

    Object_AssertLockWords(object);

    Object_Mark(heap, object, objectMeta);
    // Cleared after marking unless something else marks the referent
    if (UNLIKELY(References_deferReferent(Object_ReferenceKind(object)))) {
        GreyPacket *weakRefOut = *outWeakRefHolder;
        if (weakRefOut == NULL || !GreyPacket_Push(weakRefOut, object)) {
            if (weakRefOut != NULL) {
                Marker_giveWeakRefPacket(heap, stats, weakRefOut);
            }
            *outWeakRefHolder = weakRefOut =
                Marker_tryTakeEmptyPacket(heap, stats);
            if (weakRefOut != NULL) {
                GreyPacket_Push(weakRefOut, object);
            } else {
                WeakReferences_AddOverflow(object);
            }
        }
    }
    GreyPacket *out = *outHolder;
    if (out == NULL || !GreyPacket_Push(out, object)) {
        if (out != NULL) {
            Marker_giveFullPacket(heap, stats, out);
        }
        *outHolder = out = Marker_tryTakeEmptyPacket(heap, stats);
        if (out != NULL) {
            GreyPacket_Push(out, object);
        } else {
            Marker_pushOverflow(object);
        }
    }
}

static inline bool Marker_markField(Heap *heap, Stats *stats,
                                    GreyPacket **outHolder,
                                    GreyPacket **outWeakRefHolder,
                                    Field_t field) {
    if (Heap_IsWordInHeap(heap, field)) {
        ObjectMeta *fieldMeta = Bytemap_Get(heap->bytemap, field);
        if (ObjectMeta_IsAllocated(fieldMeta)) {
            Marker_markObject(heap, stats, outHolder, outWeakRefHolder,
                              heap->bytemap, (Object *)field, fieldMeta);
            return true;
        }
    }
    return false;
}

void Marker_markConservative(Heap *heap, Stats *stats, GreyPacket **outHolder,
                             GreyPacket **outWeakRefHolder, word_t *address) {
    assert(Heap_IsWordInHeap(heap, address));
    Object *object = Object_GetUnmarkedObject(heap, address);
    Bytemap *bytemap = heap->bytemap;
    if (object != NULL) {
        ObjectMeta *objectMeta = Bytemap_Get(bytemap, (word_t *)object);
        if (ObjectMeta_IsAllocated(objectMeta)) {
            Marker_markObject(heap, stats, outHolder, outWeakRefHolder, bytemap,
                              object, objectMeta);
        }
    }
}

NO_SANITIZE int Marker_markRange(Heap *heap, Stats *stats,
                                 GreyPacket **outHolder,
                                 GreyPacket **outWeakRefHolder, word_t **from,
                                 size_t wordsLength, const size_t stride) {
    int objectsTraced = 0;
    const intptr_t alignmentMask = ~(sizeof(word_t) - 1);
    ubyte_t *alignedFrom = (ubyte_t *)((intptr_t)from & alignmentMask);
    ubyte_t *to = alignedFrom + wordsLength * sizeof(word_t);
    ubyte_t *limit = (ubyte_t *)((uintptr_t)to & alignmentMask);
    for (ubyte_t *current = alignedFrom; current < limit; current += stride) {
        word_t *field = *(word_t **)current;
        if (Heap_IsWordInHeap(heap, field)) {
            Marker_markConservative(heap, stats, outHolder, outWeakRefHolder,
                                    field);
            objectsTraced += 1;
        }
    }
    return objectsTraced;
}

// What the callbacks of shared/GCHooks.h scan into.
typedef struct ScanContext {
    Heap *heap;
    Stats *stats;
    GreyPacket **outHolder;
    GreyPacket **outWeakRefHolder;
    int objectsTraced;
} ScanContext;

static void Marker_scanRange(void *ctx, void *low, void *high) {
    ScanContext *context = ctx;
    size_t words = ((uintptr_t)high - (uintptr_t)low) / sizeof(word_t);
    context->objectsTraced += Marker_markRange(
        context->heap, context->stats, context->outHolder,
        context->outWeakRefHolder, (word_t **)low, words, sizeof(word_t));
}

int Marker_markRegularObject(Heap *heap, Stats *stats, Object *object,
                             GreyPacket **outHolder,
                             GreyPacket **outWeakRefHolder, Bytemap *bytemap) {
    int objectsTraced = 0;
    int32_t *refFieldOffsets = Object_Rtti(object)->refFieldOffsets;
    int i = 0;
    for (; refFieldOffsets[i] != LAST_FIELD_OFFSET; i++) {
        size_t fieldOffset = (size_t)refFieldOffsets[i];
        Field_t *fieldRef = (Field_t *)((int8_t *)object + fieldOffset);
        Field_t fieldReferant = *fieldRef;
        objectsTraced += Marker_markField(heap, stats, outHolder,
                                          outWeakRefHolder, fieldReferant);
    }
    // Raw pointer fields that may point into the heap
    for (i++; refFieldOffsets[i] != LAST_FIELD_OFFSET; i++) {
        word_t *rawPtr = *(word_t **)((int8_t *)object + refFieldOffsets[i]);
        if (Heap_IsWordInHeap(heap, rawPtr)) {
            Marker_markConservative(heap, stats, outHolder, outWeakRefHolder,
                                    rawPtr);
            objectsTraced += 1;
        }
    }
    if (UNLIKELY(References_markSoftReferent(Object_ReferenceKind(object))))
        objectsTraced +=
            Marker_markField(heap, stats, outHolder, outWeakRefHolder,
                             References_softReferent(object));
    if (UNLIKELY(
            Rtti_HasFlag(Object_Rtti(object), RTTI_FLAG_HAS_OBJECT_TRACER))) {
        // Not set before the first owner registers it
        GC_ObjectTracerFn *trace = atomic_load(&ObjectTracer_trace);
        if (trace != NULL) {
            ScanContext context = {heap, stats, outHolder, outWeakRefHolder, 0};
            trace((void **)object->fields, Marker_scanRange, &context);
            objectsTraced += context.objectsTraced;
        }
    }
    return objectsTraced;
}

int Marker_splitObjectArray(Heap *heap, Stats *stats, GreyPacket **outHolder,
                            GreyPacket **outWeakRefHolder, word_t **fields,
                            size_t length) {
    word_t **limit = fields + length;
    word_t **lastBatch =
        fields + (length / ARRAY_SPLIT_BATCH) * ARRAY_SPLIT_BATCH;

    assert(lastBatch <= limit);
    int objectsTraced = 0;
    /* Full batches only; remainder is `lastBatchSize` below. */
    for (word_t **batchFields = fields; batchFields < lastBatch;
         batchFields += ARRAY_SPLIT_BATCH) {
        GreyPacket *slice = Marker_tryTakeEmptyPacket(heap, stats);
        if (slice == NULL) {
            /* Not enough grey packets to enqueue one refrange slice per batch
             * (pool size scales with max heap; batch count scales with array
             * length). Mark this batch on the current thread instead. */
            objectsTraced += Marker_markRange(
                heap, stats, outHolder, outWeakRefHolder, batchFields,
                ARRAY_SPLIT_BATCH, sizeof(word_t));
        } else {
            slice->type = grey_packet_refrange;
            slice->items[0] = (Stack_Type)batchFields;
            // no point writing the size, because it is constant
            Marker_giveFullPacket(heap, stats, slice);
        }
    }

    size_t lastBatchSize = limit - lastBatch;
    if (lastBatchSize > 0) {
        objectsTraced +=
            Marker_markRange(heap, stats, outHolder, outWeakRefHolder,
                             lastBatch, lastBatchSize, sizeof(word_t));
    }
    return objectsTraced;
}

static inline int Marker_markObjectArray(Heap *heap, Stats *stats,
                                         Object *object, GreyPacket **outHolder,
                                         GreyPacket **outWeakRefHolder,
                                         bool singleThreaded) {
    ArrayHeader *arrayHeader = (ArrayHeader *)object;
    size_t length = arrayHeader->length;
    word_t **fields = (word_t **)(arrayHeader + 1);
    int objectsTraced;
    if (singleThreaded || length <= ARRAY_SPLIT_THRESHOLD) {
        objectsTraced =
            Marker_markRange(heap, stats, outHolder, outWeakRefHolder, fields,
                             length, sizeof(word_t));
    } else {
        // object array is too large, split it into pieces for multiple threads
        // to handle
        objectsTraced = Marker_splitObjectArray(
            heap, stats, outHolder, outWeakRefHolder, fields, length);
    }
    return objectsTraced;
}

static inline int Marker_markBlobArray(Heap *heap, Stats *stats, Object *object,
                                       GreyPacket **outHolder,
                                       GreyPacket **outWeakRefHolder,
                                       bool singleThreaded) {
    ArrayHeader *arrayHeader = (ArrayHeader *)object;
    size_t bytesLength = BlobArray_ScannableLimit(arrayHeader);
    size_t objectsLength = (bytesLength + sizeof(word_t) - 1) / sizeof(word_t);
    word_t **blobStart = (word_t **)(arrayHeader + 1);
    int objectsTraced;
    // From that point we can treat it similarly as object array
    if (singleThreaded || objectsLength <= ARRAY_SPLIT_THRESHOLD) {
        objectsTraced =
            Marker_markRange(heap, stats, outHolder, outWeakRefHolder,
                             blobStart, objectsLength, sizeof(word_t));
    } else {
        // object array is too large, split it into pieces for multiple threads
        // to handle
        objectsTraced = Marker_splitObjectArray(
            heap, stats, outHolder, outWeakRefHolder, blobStart, objectsLength);
    }
    return objectsTraced;
}

static inline void Marker_splitIncomingPacket(Heap *heap, Stats *stats,
                                              GreyPacket *in) {
    int toMove = in->size / 2;
    if (toMove > 0) {
        GreyPacket *slice = Marker_tryTakeEmptyPacket(heap, stats);
        if (slice != NULL) {
            GreyPacket_MoveItems(in, slice, toMove);
            Marker_giveFullPacket(heap, stats, slice);
        }
    }
}

/* Stays NULL when no packet is free; Marker_markObject then overflows. */
static inline void Marker_RetakeIfNull(Heap *heap, Stats *stats,
                                       GreyPacket **outHolder) {
    if (*outHolder == NULL) {
        *outHolder = Marker_tryTakeEmptyPacket(heap, stats);
    }
}

static inline void Marker_markPacketImpl(Heap *heap, Stats *stats,
                                         GreyPacket *in, GreyPacket **outHolder,
                                         GreyPacket **outWeakRefHolder,
                                         bool singleThreaded) {
    Bytemap *bytemap = heap->bytemap;
    Marker_RetakeIfNull(heap, stats, outHolder);
    Marker_RetakeIfNull(heap, stats, outWeakRefHolder);
    int objectsTraced = 0;
    while (!GreyPacket_IsEmpty(in)) {
        Object *object = GreyPacket_Pop(in);
        if (Object_IsArray(object)) {
            const Rtti *rtti = Object_Rtti(object);
            if (Rtti_ArrayScan(rtti) == RTTI_ARRAY_SCAN_REFERENCES) {
                objectsTraced +=
                    Marker_markObjectArray(heap, stats, object, outHolder,
                                           outWeakRefHolder, singleThreaded);
            } else if (Rtti_ArrayScan(rtti) == RTTI_ARRAY_SCAN_CONSERVATIVE) {
                objectsTraced +=
                    Marker_markBlobArray(heap, stats, object, outHolder,
                                         outWeakRefHolder, singleThreaded);
            }
            // non-object arrays do not contain pointers
        } else {
            objectsTraced += Marker_markRegularObject(
                heap, stats, object, outHolder, outWeakRefHolder, bytemap);
        }
        if (!singleThreaded && objectsTraced > MARK_MAX_WORK_PER_PACKET) {
            // the packet has a lot of work split the remainder in two
            Marker_splitIncomingPacket(heap, stats, in);
            objectsTraced = 0;
        }
    }
}

void Marker_markPacket(Heap *heap, Stats *stats, GreyPacket *in,
                       GreyPacket **outHolder, GreyPacket **outWeakRefHolder) {
    Marker_markPacketImpl(heap, stats, in, outHolder, outWeakRefHolder, false);
}

void Marker_markRangePacket(Heap *heap, Stats *stats, GreyPacket *in,
                            GreyPacket **outHolder,
                            GreyPacket **outWeakRefHolder) {
    Bytemap *bytemap = heap->bytemap;
    (void)bytemap;
    Marker_RetakeIfNull(heap, stats, outHolder);
    Marker_RetakeIfNull(heap, stats, outWeakRefHolder);
    word_t **fields = (word_t **)in->items[0];
    Marker_markRange(heap, stats, outHolder, outWeakRefHolder, fields,
                     ARRAY_SPLIT_BATCH, sizeof(word_t));
    in->type = grey_packet_reflist;
    in->size = 0;
}

static inline void Marker_markBatch(Heap *heap, Stats *stats, GreyPacket *in,
                                    GreyPacket **outHolder,
                                    GreyPacket **outWeakRefHolder,
                                    bool singleThreaded) {
    Stats_RecordTimeBatch(stats, start_ns);
    if (singleThreaded || in->type == grey_packet_reflist) {
        Marker_markPacketImpl(heap, stats, in, outHolder, outWeakRefHolder,
                              singleThreaded);
    } else {
        Marker_markRangePacket(heap, stats, in, outHolder, outWeakRefHolder);
    }
    Stats_RecordTimeBatch(stats, end_ns);
    Stats_RecordEventBatches(stats, event_mark_batch, start_ns, end_ns);
}

/* Picks the next packet to mark after `in` has been emptied, or returns NULL
 * after giving back all packets held by this thread. */
static inline GreyPacket *Marker_nextPacket(Heap *heap, Stats *stats,
                                            GreyPacket *in,
                                            GreyPacket **outHolder,
                                            GreyPacket **outWeakRefHolder,
                                            bool scale, bool singleThreaded) {
    assert(GreyPacket_IsEmpty(in));
    if (overflow.size > 0) {
        if (!singleThreaded) {
            // Let other markers help when packets are free again.
            while (overflow.size > GREY_PACKET_ITEMS) {
                GreyPacket *slice = Marker_tryTakeEmptyPacket(heap, stats);
                if (slice == NULL) {
                    break;
                }
                Marker_refillFromOverflow(slice);
                Marker_giveFullPacket(heap, stats, slice);
            }
        }
        Marker_refillFromOverflow(in);
        return in;
    }
    GreyPacket *out = *outHolder;
    if (singleThreaded && out != NULL && !GreyPacket_IsEmpty(out)) {
        // Stay thread-local without atomic GreyList traffic when collecting
        // synchronously on the mutator thread.
        *outHolder = in;
        return out;
    }
    GreyPacket *next = Marker_takeFullPacket(heap, stats);
    if (next != NULL) {
        Marker_giveEmptyPacket(heap, stats, in);
        if (scale) {
            uint32_t remainingFullPackets =
                UInt24_toUInt32(next->next.sep.size);
            // Make sure than enough worker threads are running
            // given the number of packets available.
            // They will automatically stop if they run out of full packets.
            // If too many threads are started only a fraction of them would
            // get a packet and do useful work. Others would add unnecessary
            // overhead by checking the list of full packets.
            GCThread_ScaleMarkerThreads(heap, remainingFullPackets);
        }
    } else if (!singleThreaded && out != NULL && !GreyPacket_IsEmpty(out)) {
        // use the out packet as source
        next = out;
        *outHolder = in;
    } else {
        // next == NULL, exits
        Marker_giveEmptyPacket(heap, stats, in);
        if (out != NULL) {
            Marker_giveEmptyPacket(heap, stats, out);
        }
        if (*outWeakRefHolder != NULL) {
            Marker_giveWeakRefPacket(heap, stats, *outWeakRefHolder);
        }
        Marker_releaseOverflow();
    }
    return next;
}

static inline void Marker_markLoop(Heap *heap, Stats *stats, bool scale,
                                   bool singleThreaded) {
    GreyPacket *in = Marker_takeFullPacket(heap, stats);
    GreyPacket *out = NULL;
    GreyPacket *weakRefOut = NULL;
    while (in != NULL) {
        Marker_markBatch(heap, stats, in, &out, &weakRefOut, singleThreaded);
        in = Marker_nextPacket(heap, stats, in, &out, &weakRefOut, scale,
                               singleThreaded);
    }
}

void Marker_Mark(Heap *heap, Stats *stats) {
    Marker_markLoop(heap, stats, false, false);
}

static NOINLINE bool Marker_tryEscalateToParallel(Heap *heap) {
    if (!Heap_SpawnGCThreads(heap)) {
        return false;
    }
    Phase_ResumeParallelMark(heap);
    return true;
}

bool Marker_MarkSync(Heap *heap, Stats *stats) {
    bool canEscalate = Heap_CanSpawnGCThreads(heap);
    if (UNLIKELY(canEscalate && GreyList_Size(&heap->mark.full) >=
                                    MARK_SPAWN_THREADS_MIN_PACKETS)) {
        if (Marker_tryEscalateToParallel(heap)) {
            Marker_MarkUntilDone(heap, stats);
            return false;
        }
        canEscalate = false;
    }

    GreyPacket *in = Marker_takeFullPacket(heap, stats);
    GreyPacket *out = NULL;
    GreyPacket *weakRefOut = NULL;
    while (in != NULL) {
        Marker_markBatch(heap, stats, in, &out, &weakRefOut, true);
        if (UNLIKELY(canEscalate && GreyList_Size(&heap->mark.full) >=
                                        MARK_SPAWN_THREADS_MIN_PACKETS)) {
            if (Marker_tryEscalateToParallel(heap)) {
                // Switch seamlessly to parallel marking while preserving our
                // current out/weakRefOut packets and overflow stack.
                in = Marker_nextPacket(heap, stats, in, &out, &weakRefOut,
                                       false, false);
                while (in != NULL) {
                    Marker_markBatch(heap, stats, in, &out, &weakRefOut, false);
                    in = Marker_nextPacket(heap, stats, in, &out, &weakRefOut,
                                           false, false);
                }
                Marker_MarkUntilDone(heap, stats);
                return false;
            }
            canEscalate = false;
        }
        in = Marker_nextPacket(heap, stats, in, &out, &weakRefOut, false, true);
    }
    assert(Marker_IsMarkDone(heap));
    return true;
}

void Marker_MarkAndScale(Heap *heap, Stats *stats) {
    Marker_markLoop(heap, stats, true, false);
}

void Marker_MarkUntilDone(Heap *heap, Stats *stats) {
    while (!Marker_IsMarkDone(heap)) {
        Marker_Mark(heap, stats);
        if (!Marker_IsMarkDone(heap)) {
            thread_yield();
        }
    }
}

NO_SANITIZE void Marker_markProgramStack(MutatorThread *thread, Heap *heap,
                                         Stats *stats, GreyPacket **outHolder,
                                         GreyPacket **outWeakRefHolder) {
    if (atomic_load_explicit(&thread->inHost, memory_order_acquire))
        return;
    word_t **stackBottom = thread->stackBottom;
    word_t **stackTop = NULL;
    do {
        // Can spuriously fail, very rare, yet deadly
        stackTop = MutatorThread_getStackTop(thread, false);
    } while (stackTop == NULL);

    stackBottom = (word_t **)threadStackScanBottom(thread->threadInfo, stackTop,
                                                   stackBottom);
#ifdef SCALANATIVE_THREAD_ALT_STACK
    // Keep the captured SP until stack bounds are known.
    if (thread->threadInfo != NULL && thread->threadInfo->stackTop != NULL &&
        thread->threadInfo->stackBottom != NULL &&
        (isOnSignalHandlerStack(thread->threadInfo, stackTop) ||
         !isOnThreadStack(thread->threadInfo, stackTop))) {
        void *stackScanLimit = threadStackScanableLimit(thread->threadInfo);
        // Host stacks may lack a Scala guard.
        stackTop =
            (word_t **)(stackScanLimit != NULL ? stackScanLimit
                                               : thread->threadInfo->stackTop);
        if (thread->threadInfo->signalHandlerStack != NULL) {
            // Signal stacks can retain managed references.
            Marker_markRange(heap, stats, outHolder, outWeakRefHolder,
                             (word_t **)thread->threadInfo->signalHandlerStack,
                             thread->threadInfo->signalHandlerStackSize /
                                 sizeof(word_t),
                             sizeof(word_t));
        }
    }
#endif
    word_t **rangeStart = stackTop < stackBottom ? stackTop : stackBottom;
    word_t **rangeEnd = stackTop < stackBottom ? stackBottom : stackTop;
    StackScanRange ranges[2];
    int nRanges = threadStackScanableRanges(rangeStart, rangeEnd,
                                            thread->threadInfo, ranges);
    for (int i = 0; i < nRanges; i++) {
        word_t **from = (word_t **)ranges[i].from;
        word_t **to = (word_t **)ranges[i].to;
        Marker_markRange(heap, stats, outHolder, outWeakRefHolder, from,
                         (size_t)(to - from), sizeof(word_t));
    }

    // Mark registers buffer
    size_t registersBufferBytes = sizeof(thread->registersBuffer);
    size_t registerBufferStride =
#if defined(CAPTURE_SETJMP)
        // Pointers in jmp_bufr might be non word-size aligned
        sizeof(uint32_t);
#else
        sizeof(word_t);
#endif
    Marker_markRange(heap, stats, outHolder, outWeakRefHolder,
                     (word_t **)&thread->registersBuffer,
                     registersBufferBytes / sizeof(word_t),
                     registerBufferStride);
}

void Marker_markCustomRoots(Heap *heap, Stats *stats, GreyPacket **outHolder,
                            GreyPacket **outWeakRefHolder, GC_Roots *roots) {
    mutex_lock(&roots->modificationLock);
    for (GC_Root *it = roots->head; it != NULL; it = it->next) {
        size_t size = it->range.address_high - it->range.address_low;
        Marker_markRange(heap, stats, outHolder, outWeakRefHolder,
                         (word_t **)it->range.address_low, size,
                         sizeof(word_t));
    }
    mutex_unlock(&roots->modificationLock);
}

void Marker_MarkRoots(Heap *heap, Stats *stats) {
    atomic_thread_fence(memory_order_seq_cst);

    GreyPacket *out = Marker_tryTakeEmptyPacket(heap, stats);
    GreyPacket *weakRefOut = Marker_tryTakeEmptyPacket(heap, stats);
    MutatorThreads_foreach(mutatorThreads, node) {
        MutatorThread *thread = node->value;
        Marker_markProgramStack(thread, heap, stats, &out, &weakRefOut);
    }
    Marker_markCustomRoots(heap, stats, &out, &weakRefOut, customRoots);
    ScanContext context = {heap, stats, &out, &weakRefOut, 0};
    GCHooks_scanDynamicRoots(Marker_scanRange, &context);
    if (out != NULL) {
        if (GreyPacket_IsEmpty(out)) {
            Marker_giveEmptyPacket(heap, stats, out);
        } else {
            Marker_giveFullPacket(heap, stats, out);
        }
    }
    if (weakRefOut != NULL) {
        Marker_giveWeakRefPacket(heap, stats, weakRefOut);
    }
    // Roots that found no packet. This thread holds no packets now, so it can
    // wait for the markers to return some.
    while (overflow.size > 0) {
        GreyPacket *packet = Marker_takeEmptyPacket(heap, stats);
        Marker_refillFromOverflow(packet);
        Marker_giveFullPacket(heap, stats, packet);
    }
    Marker_releaseOverflow();
}

bool Marker_IsMarkDone(Heap *heap) {
    uint32_t emptySize = GreyList_Size(&heap->mark.empty);
    uint32_t weakRefSize = GreyList_Size(&heap->mark.foundWeakRefs);
    uint32_t size = emptySize + weakRefSize;
    return size == heap->mark.total;
}

#endif
