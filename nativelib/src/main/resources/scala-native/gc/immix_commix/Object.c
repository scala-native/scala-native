#if defined(SCALANATIVE_GC_IMMIX) || defined(SCALANATIVE_GC_COMMIX)

#include <stddef.h>
#include <stdio.h>
#include "immix_commix/Object.h"
#include "immix_commix/utils/MathUtils.h"

word_t *Object_LastWord(Object *object) {
    size_t size = Object_Size(object);
    assert(size < LARGE_BLOCK_SIZE);
    word_t *last = (word_t *)((ubyte_t *)object + size) - 1;
    return last;
}

Object *Object_getInnerPointer(Heap *heap, BlockMeta *blockMeta, word_t *word,
                               ObjectMeta *wordMeta) {
    word_t *current = word;
    ObjectMeta *currentMeta = wordMeta;
    if (BlockMeta_ContainsLargeObjects(blockMeta)) {
        /* The first object of a superblock starts with it and reaches into
         * its last block; any other object lies in the last block. Only that
         * block is searched: a search through the first object would take a
         * step per MIN_BLOCK_SIZE of it, for every word that points into it. */
        const int stride = MIN_BLOCK_SIZE / ALLOCATION_ALIGNMENT;
        BlockMeta *superblockStart =
            BlockMeta_GetSuperblockStart(heap->blockMetaStart, blockMeta);
        word_t *firstObject = BlockMeta_GetBlockStart(
            heap->blockMetaStart, heap->heapStart, superblockStart);
        size_t superblockSize = BlockMeta_SuperblockSize(superblockStart);
        word_t *lastBlock = firstObject + (superblockSize - 1) * WORDS_IN_BLOCK;
        while (current > lastBlock && ObjectMeta_IsFree(currentMeta)) {
            current -= ALLOCATION_ALIGNMENT_WORDS * stride;
            currentMeta -= stride;
        }
        if (current <= lastBlock) {
            current = firstObject;
            currentMeta = Bytemap_Get(heap->bytemap, firstObject);
        }
    } else {
        word_t *blockStart = Block_GetBlockStartForWord(word);
        while (current >= blockStart && ObjectMeta_IsFree(currentMeta)) {
            current -= ALLOCATION_ALIGNMENT_WORDS;
            currentMeta -= 1;
        }
    }
    Object *object = (Object *)current;
    if (ObjectMeta_IsAllocated(currentMeta) &&
        (ubyte_t *)word < (ubyte_t *)current + Object_Size(object)) {
        return object;
    } else {
        return NULL;
    }
}

Object *Object_GetUnmarkedObject(Heap *heap, word_t *word) {
    BlockMeta *blockMeta =
        Block_GetBlockMeta(heap->blockMetaStart, heap->heapStart, word);

    if (BlockMeta_ContainsLargeObjects(blockMeta)) {
        word = (word_t *)((word_t)word & LARGE_BLOCK_MASK);
    } else {
        word = (word_t *)((word_t)word & ALLOCATION_ALIGNMENT_INVERSE_MASK);
    }

    ObjectMeta *wordMeta = Bytemap_Get(heap->bytemap, word);
    if (ObjectMeta_IsPlaceholder(wordMeta) || ObjectMeta_IsMarked(wordMeta)) {
        return NULL;
    } else if (ObjectMeta_IsAllocated(wordMeta)) {
        return (Object *)word;
    } else {
        return Object_getInnerPointer(heap, blockMeta, word, wordMeta);
    }
}

void Object_Mark(Heap *heap, Object *object, ObjectMeta *objectMeta) {
    // Mark the object itself
    ObjectMeta_SetMarked(objectMeta);

    BlockMeta *blockMeta = Block_GetBlockMeta(
        heap->blockMetaStart, heap->heapStart, (word_t *)object);
    if (!BlockMeta_ContainsLargeObjects(blockMeta)) {
        // Mark the block
        word_t *blockStart = Block_GetBlockStartForWord((word_t *)object);
        BlockMeta_Mark(blockMeta);

        // Mark all Lines
        word_t *lastWord = Object_LastWord(object);

        assert(blockMeta == Block_GetBlockMeta(heap->blockMetaStart,
                                               heap->heapStart, lastWord));
        LineMeta *firstLineMeta = Heap_LineMetaForWord(heap, (word_t *)object);
        LineMeta *lastLineMeta = Heap_LineMetaForWord(heap, lastWord);
        assert(firstLineMeta <= lastLineMeta);
        for (LineMeta *lineMeta = firstLineMeta; lineMeta <= lastLineMeta;
             lineMeta++) {
            Line_Mark(lineMeta);
        }
    }
}

#endif
