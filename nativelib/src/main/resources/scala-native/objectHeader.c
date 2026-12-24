#include "objectHeader.h"

/* runtime.ObjectHeader.rtti. Generated code reads the header inline, see
 * codegen.Lower. */
Rtti *scalanative_object_rtti(Object *object) { return Object_Rtti(object); }

/* runtime.ObjectHeader.hasRtti, also read inline */
bool scalanative_object_has_rtti(Object *object, Rtti *rtti) {
    return Object_Rtti(object) == rtti;
}

/* runtime.ObjectHeader.setRtti */
void scalanative_object_set_rtti(Object *object, Rtti *rtti) {
    Object_SetRtti(object, rtti);
}
