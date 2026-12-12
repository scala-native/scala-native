#include "objectHeader.h"

/* The class of an object, see runtime.ObjectHeader in Scala. Generated code
 * reads the header inline instead of calling it, see codegen.Lower. */
Rtti *scalanative_object_rtti(Object *object) { return Object_Rtti(object); }

/* Initializes the header word of an object allocated by Scala code, see
 * runtime.ObjectHeader. */
void scalanative_object_set_rtti(Object *object, Rtti *rtti) {
    Object_SetRtti(object, rtti);
}
