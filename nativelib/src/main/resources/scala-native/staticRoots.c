#include "staticRoots.h"
#include "gc/shared/ScalaNativeGC.h"
#include <stdbool.h>
#include <stdint.h>

static void registerSection(const SNStaticSection *section) {
    if (section->start != section->end)
        scalanative_GC_add_roots(section->start, section->end);
}

static bool containsObject(const SNStaticSection *section, void *object) {
    uintptr_t address = (uintptr_t)object;
    return address >= (uintptr_t)section->start &&
           address < (uintptr_t)section->end;
}

/* Lock words hold no reference, so static objects need no roots of their
 * own: the monitor table keeps their monitors. */
SN_SECTION_LOCAL void scalanative_register_static_roots(void) {
    registerSection(scalanative_static_globals_section());
}

SN_SECTION_LOCAL bool scalanative_is_static_object(void *object) {
    return containsObject(scalanative_static_classinfo_section(), object) ||
           containsObject(scalanative_static_strings_section(), object) ||
           containsObject(scalanative_static_globals_section(), object);
}
