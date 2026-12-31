// A fixed pool of threads which the Scala Native runtime did not create.
#include <stdlib.h>

#ifdef _WIN32
#include <process.h>
#include <windows.h>

typedef HANDLE Thread;
typedef SRWLOCK Mutex;
typedef CONDITION_VARIABLE Condition;
#define WORKER static unsigned __stdcall
#define mutex_init InitializeSRWLock
#define mutex_lock AcquireSRWLockExclusive
#define mutex_unlock ReleaseSRWLockExclusive
#define mutex_destroy(mutex) ((void)(mutex))
#define cond_init InitializeConditionVariable
#define cond_wait(cond, mutex)                                                 \
    SleepConditionVariableSRW(cond, mutex, INFINITE, 0)
#define cond_signal WakeConditionVariable
#define cond_broadcast WakeAllConditionVariable
#define cond_destroy(cond) ((void)(cond))

static int thread_start(Thread *thread, unsigned(__stdcall *routine)(void *),
                        void *arg) {
    *thread = (HANDLE)_beginthreadex(NULL, 0, routine, arg, 0, NULL);
    return *thread != NULL;
}
static void thread_join(Thread thread) {
    WaitForSingleObject(thread, INFINITE);
    CloseHandle(thread);
}
#else
#include <pthread.h>

typedef pthread_t Thread;
typedef pthread_mutex_t Mutex;
typedef pthread_cond_t Condition;
#define WORKER static void *
#define mutex_init(mutex) pthread_mutex_init(mutex, NULL)
#define mutex_lock pthread_mutex_lock
#define mutex_unlock pthread_mutex_unlock
#define mutex_destroy pthread_mutex_destroy
#define cond_init(cond) pthread_cond_init(cond, NULL)
#define cond_wait pthread_cond_wait
#define cond_signal pthread_cond_signal
#define cond_broadcast pthread_cond_broadcast
#define cond_destroy pthread_cond_destroy

static int thread_start(Thread *thread, void *(*routine)(void *), void *arg) {
    return pthread_create(thread, NULL, routine, arg) == 0;
}
static void thread_join(Thread thread) { pthread_join(thread, NULL); }
#endif

typedef void (*TaskFn)(void *);

typedef struct Task {
    TaskFn fn;
    void *context;
    struct Task *next;
} Task;

typedef struct Pool {
    Mutex lock;
    Condition wake;
    Task *head;
    Task *tail;
    int stopping;
    int size;
    Thread *threads;
} Pool;

WORKER worker(void *raw) {
    Pool *pool = raw;
    for (;;) {
        mutex_lock(&pool->lock);
        while (pool->head == NULL && !pool->stopping)
            cond_wait(&pool->wake, &pool->lock);
        Task *task = pool->head;
        if (task == NULL) {
            mutex_unlock(&pool->lock);
            return 0;
        }
        pool->head = task->next;
        if (pool->head == NULL)
            pool->tail = NULL;
        mutex_unlock(&pool->lock);
        task->fn(task->context);
        free(task);
    }
}

Pool *test_pool_create(int size) {
    Pool *pool = calloc(1, sizeof(Pool));
    if (pool == NULL)
        abort();
    mutex_init(&pool->lock);
    cond_init(&pool->wake);
    pool->size = size;
    pool->threads = calloc((size_t)size, sizeof(Thread));
    if (pool->threads == NULL)
        abort();
    for (int i = 0; i < size; i++)
        if (!thread_start(&pool->threads[i], worker, pool))
            abort();
    return pool;
}

void test_pool_submit(Pool *pool, TaskFn fn, void *context) {
    Task *task = malloc(sizeof(Task));
    if (task == NULL)
        abort();
    task->fn = fn;
    task->context = context;
    task->next = NULL;
    mutex_lock(&pool->lock);
    if (pool->tail == NULL)
        pool->head = task;
    else
        pool->tail->next = task;
    pool->tail = task;
    cond_signal(&pool->wake);
    mutex_unlock(&pool->lock);
}

// Runs the queued tasks, then waits for every worker to exit.
void test_pool_destroy(Pool *pool) {
    mutex_lock(&pool->lock);
    pool->stopping = 1;
    cond_broadcast(&pool->wake);
    mutex_unlock(&pool->lock);
    for (int i = 0; i < pool->size; i++)
        thread_join(pool->threads[i]);
    mutex_destroy(&pool->lock);
    cond_destroy(&pool->wake);
    free(pool->threads);
    free(pool);
}
