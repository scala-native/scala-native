#include "shared/ThreadUtil.h"
#include <stdio.h>
#include <limits.h>
#include <stdatomic.h>
#include <stdlib.h>

#if !(defined SCALANATIVE_GC_COMMIX ||                                         \
      defined SCALANATIVE_MULTITHREADING_ENABLED)

// If neither multithreading nor Commix GC is enabled, there's no concurrency
// so we don't need to involve actual mutexes.

INLINE
bool mutex_init(mutex_t *ref) { return true; }

INLINE bool mutex_lock(mutex_t *ref) { return true; }

INLINE bool mutex_unlock(mutex_t *ref) { return true; }
#else

INLINE
bool thread_create(thread_t *ref, routine_fn routine, void *data) {
#ifdef _WIN32
    *ref =
        CreateThread(NULL, 0, (LPTHREAD_START_ROUTINE)routine, data, 0, NULL);
    return *ref != NULL;
#else
    return thread_createSignalsBlocked(pthread_create, ref, NULL, routine, data,
                                       NULL) == 0;
#endif
}

#ifndef _WIN32
int thread_createSignalsBlocked(pthread_create_fn create, pthread_t *thread,
                                const pthread_attr_t *attr, routine_fn routine,
                                void *data, signal_mask_t *creatorMask) {
    signal_mask_t signalMask;
    scalanative_blockSignals(&signalMask);
    if (creatorMask != NULL)
        *creatorMask = signalMask;
    int status = create(thread, attr, routine, data);
    scalanative_restoreSignals(&signalMask);
    return status;
}
#endif

INLINE thread_id thread_getid() {
#ifdef _WIN32
    return GetCurrentThreadId();
#else
    return pthread_self();
#endif
}
INLINE bool thread_equals(thread_id l, thread_id r) {
#ifdef _WIN32
    return l == r;
#else
    return pthread_equal(l, r);
#endif
}

INLINE
void thread_yield() {
#ifdef _WIN32
    SwitchToThread();
#else
    sched_yield();
#endif
}

INLINE
bool mutex_init(mutex_t *ref) {
#ifdef _WIN32
    *ref = CreateMutex(NULL, FALSE, NULL);
    return *ref != NULL;
#else
    pthread_mutexattr_t attr;
    pthread_mutexattr_init(&attr);
    pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
    return pthread_mutex_init(ref, &attr) == 0;
#endif
}

INLINE
bool mutex_lock(mutex_t *ref) {
#ifdef _WIN32
    return WaitForSingleObject(*ref, INFINITE) == WAIT_OBJECT_0;
#else
    return pthread_mutex_lock(ref) == 0;
#endif
}

INLINE
bool mutex_tryLock(mutex_t *ref) {
#ifdef _WIN32
    return WaitForSingleObject(*ref, 0) == WAIT_OBJECT_0;
#else
    return pthread_mutex_trylock(ref) == 0;
#endif
}

INLINE
bool mutex_unlock(mutex_t *ref) {
#ifdef _WIN32
    return ReleaseMutex(*ref);
#else
    return pthread_mutex_unlock(ref) == 0;
#endif
}

// The semaphore is used only by this process and is never released.
bool semaphore_init(semaphore_t *ref, unsigned int initValue) {
#ifdef _WIN32
    HANDLE sem = CreateSemaphore(NULL, initValue, LONG_MAX, NULL);
    *ref = sem;
    return sem != NULL;
#elif defined(__APPLE__)
    // Unnamed semaphores are not supported. The name is limited to 31
    // characters, and is unlinked at once as nothing else opens it.
    static atomic_uint counter = 0;
    char name[32];
    snprintf(name, sizeof(name), "sn_%d_%u", getpid(),
             atomic_fetch_add(&counter, 1));
    sem_t *sem = sem_open(name, O_CREAT | O_EXCL, 0644, initValue);
    if (sem == SEM_FAILED)
        return false;
    *ref = sem;
    return sem_unlink(name) == 0;
#else
    // Named semaphores would need a mounted /dev/shm on Linux
    sem_t *sem = malloc(sizeof(sem_t));
    if (sem == NULL)
        return false;
    if (sem_init(sem, 0, initValue) != 0) {
        free(sem);
        return false;
    }
    *ref = sem;
    return true;
#endif
}

INLINE
bool semaphore_wait(semaphore_t ref) {
#ifdef _WIN32
    return WaitForSingleObject(ref, INFINITE) == WAIT_OBJECT_0;
#else
    return sem_wait(ref) == 0;
#endif
}

INLINE
bool semaphore_unlock(semaphore_t ref) {
#ifdef _WIN32
    return ReleaseSemaphore(ref, 1, NULL);
#else
    return sem_post(ref) == 0;
#endif
}

bool rwlock_init(rwlock_t *ref) {
#ifdef _WIN32
    InitializeSRWLock(ref);
    return true;
#else
    return pthread_rwlock_init(ref, NULL) == 0;
#endif
}

bool rwlock_lockRead(rwlock_t *ref) {
#ifdef _WIN32
    AcquireSRWLockShared(ref);
    return true;
#else
    return pthread_rwlock_rdlock(ref) == 0;
#endif
}
bool rwlock_tryLockRead(rwlock_t *ref) {
#ifdef _WIN32
    return TryAcquireSRWLockShared(ref) != 0;
#else
    return pthread_rwlock_tryrdlock(ref) == 0;
#endif
}
bool rwlock_lockWrite(rwlock_t *ref) {
#ifdef _WIN32
    AcquireSRWLockExclusive(ref);
    return true;
#else
    return pthread_rwlock_wrlock(ref) == 0;
#endif
}

bool rwlock_unlockWrite(rwlock_t *ref) {
#ifdef _WIN32
    ReleaseSRWLockExclusive(ref);
    return true;
#else
    return pthread_rwlock_unlock(ref) == 0;
#endif
}

bool rwlock_unlockRead(rwlock_t *ref) {
#ifdef _WIN32
    ReleaseSRWLockShared(ref);
    return true;
#else
    return pthread_rwlock_unlock(ref) == 0;
#endif
}

#endif
//(defined SCALANATIVE_GC_COMMIX || defined SCALANATIVE_MULTITHREADING_ENABLED)
