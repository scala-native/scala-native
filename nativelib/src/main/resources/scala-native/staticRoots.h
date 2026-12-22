#ifndef SCALANATIVE_STATIC_ROOTS_H
#define SCALANATIVE_STATIC_ROOTS_H

#include "staticSections.h"
#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Registers the global objects section as GC roots. Called after GC
 * initialization, before Scala initializers.
 */
SN_SECTION_LOCAL void scalanative_register_static_roots(void);

/* Whether `object` lives in static storage (a class, a string literal, a
 * constant module) and so is never collected.
 */
SN_SECTION_LOCAL bool scalanative_is_static_object(void *object);

/* The 256 entries of the cache of array classes by component. */
SN_SECTION_LOCAL extern void **scalanative_array_class_cache;

/* Zeroed, never freed memory for a class created at runtime, within reach of
 * compact class references; NULL when the pool is full.
 */
SN_SECTION_LOCAL void *scalanative_alloc_runtime_class(size_t size);

/* Usable size in bytes of the pool of classes created at runtime: 8 bytes
 * per class of the program, from 4 KiB to 64 KiB. */
SN_SECTION_LOCAL size_t scalanative_runtime_class_pool_size(void);

/* Start of the pool and the bytes taken in it: classes follow one another in
 * the order of their creation, each aligned to 16 bytes. */
SN_SECTION_LOCAL void *scalanative_runtime_class_pool(void);
SN_SECTION_LOCAL size_t scalanative_runtime_class_pool_used(void);

#ifdef __cplusplus
}
#endif

#endif
