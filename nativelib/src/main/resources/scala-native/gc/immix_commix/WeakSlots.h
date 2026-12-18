#ifndef IMMIX_COMMIX_WEAK_SLOTS_H
#define IMMIX_COMMIX_WEAK_SLOTS_H

void WeakSlots_Init(void);

// Arrays of object pointers outside the heap that the collector does not
// trace: once marking is done, slots whose object was not marked are set to
// NULL. Called with the world stopped.
void WeakSlots_Clear(void);

#endif // IMMIX_COMMIX_WEAK_SLOTS_H
