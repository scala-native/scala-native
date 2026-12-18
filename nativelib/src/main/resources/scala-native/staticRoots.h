#ifndef SCALANATIVE_STATIC_ROOTS_H
#define SCALANATIVE_STATIC_ROOTS_H

#include "staticSections.h"
#include <stdbool.h>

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

#ifdef __cplusplus
}
#endif

#endif
