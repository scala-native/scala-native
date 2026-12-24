#include <stddef.h>

#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define SN_TEST_ASAN 1
#endif
#endif

extern void scalanative_GC_collect(void);

#ifdef SN_TEST_ASAN
extern int __asan_option_detect_stack_use_after_return;
void *__asan_get_current_fake_stack(void);
void *__asan_addr_is_in_fake_stack(void *fake_stack, void *addr, void **beg,
                                   void **end);
#endif

// 1 if slot is in a frame of the fake stack, 0 if not, -1 if ASan puts no
// frames there
static int slotIsInFakeStack(void **slot) {
#ifdef SN_TEST_ASAN
    if (!__asan_option_detect_stack_use_after_return)
        return -1;
    void *fakeStack = __asan_get_current_fake_stack();
    void *begin = NULL;
    void *end = NULL;
    return fakeStack != NULL &&
           __asan_addr_is_in_fake_stack(fakeStack, slot, &begin, &end) != NULL;
#else
    (void)slot;
    return -1;
#endif
}

// Collects while a local of this frame holds the only reference to what store
// put in it. With ASan's detect_stack_use_after_return the local is on the
// fake stack, its address escapes; the real stack only points at the frame.
// No inline asm here: ASan does not use the fake stack in such functions.
int scalanative_test_collect_from_fake_frame(void (*store)(void **),
                                             void (*check)(void)) {
    void *slot[1] = {NULL};
    store(slot);
    int inFakeStack = slotIsInFakeStack(slot);
    scalanative_GC_collect();
    check();
    return inFakeStack;
}
