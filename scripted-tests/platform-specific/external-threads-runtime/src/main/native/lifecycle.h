#include <setjmp.h>

typedef struct identity_arg {
    int64_t id;
    int64_t value;
} identity_arg;
static void *identity_worker(void *raw) {
    identity_arg *arg = (identity_arg *)raw;

    CHECK(external_local_get() == -1);
    arg->id = external_identity();
    external_local_set(arg->value);

    callback_pressure();

    CHECK(external_identity() == arg->id);
    CHECK(external_local_get() == arg->value);

    return NULL;
}
static jmp_buf abandoned_return;
static int64_t abandon_callback(void) {
    milestone("abandoning-live-scope");
    longjmp(abandoned_return, 1);
    return 0;
}
static void *exit_abandoned(void *unused) {
    (void)unused;
    // Skip the managed return without asking pthread_exit to unwind Scala
    // frames. glibc forced unwinding can terminate before TLS destructors run.
    if (setjmp(abandoned_return) == 0)
        external_nested(abandon_callback);
    worker_exit();
    return NULL;
}
static void abandoned_scopes(void) {
    worker_join(worker_start(exit_abandoned, NULL));
    CHECK(0); /* Must terminate, never silently transfer live frames. */
}
static int64_t reclaimed_identity;
static void *reclaim_worker(void *raw) {
    (void)raw;

    reclaimed_identity = external_identity();
#ifdef EXTERNAL_RECLAIMING_GC
    external_test_track_identity();
#endif

    return NULL;
}
static void *reclaim_owner(void *unused) {
    (void)unused;
    worker_join(worker_start(reclaim_worker, NULL));
    // Drain deferred identities on a stack that exits before weak-ref checks.
    callback_collect();
    return NULL;
}
static void reclaim_cycles(void) {
    int64_t previous = -1;
    for (int i = 0; i < iterations; ++i) {
        worker_join(worker_start(reclaim_owner, NULL));
        CHECK(reclaimed_identity != previous);
        previous = reclaimed_identity;
#ifdef EXTERNAL_RECLAIMING_GC
        external_test_check_reclaimed(1);
#else
        callback_collect();
#endif
    }
}
static event retired_ready = EVENT_INIT;
static event retired_exit = EVENT_INIT;
static void *retired_worker(void *unused) {
    (void)unused;
    external_test_track_identity();
    event_set(&retired_ready);
    event_wait(&retired_exit);
    return NULL;
}
static host_thread_t retiring_worker;
static int64_t join_retiring_worker(void) {
    event_set(&retired_exit);
    worker_join(retiring_worker);
    milestone("identity-retired");
    return 0;
}
static void *retirement_owner(void *unused) {
    (void)unused;
    retiring_worker = worker_start(retired_worker, NULL);
    event_wait(&retired_ready);
    CHECK(external_nested(join_retiring_worker) == 0);
    return NULL;
}
static void deferred_retirement(void) {
    CHECK(!multithreaded);
    for (int i = 0; i < iterations; ++i) {
        event_reset(&retired_ready);
        event_reset(&retired_exit);
        // Let the cleanup owner's stack disappear before checking weak refs:
        // native argument slots/registers can conservatively retain the
        // identity.
        worker_join(worker_start(retirement_owner, NULL));
        external_test_check_reclaimed(1);
    }
    event_close(&retired_ready);
    event_close(&retired_exit);
    milestone("deferred-resources-reclaimed");
}

static void automatic_before_init(void) {
    milestone("entry-before-init");
    external_identity();
    CHECK(0);
}
static void identities(void) {
    int64_t coordinator = external_identity();
    external_local_set(71);
    /* Concurrent first-time adoption is the Windows/Commix flake surface:
     * workers briefly share MainThread fallback identity. Stress that path. */
    int count = multithreaded ? workers + 4 : workers;
    identity_arg *args = (identity_arg *)calloc((size_t)count, sizeof(*args));
    host_thread_t *threads =
        (host_thread_t *)calloc((size_t)count, sizeof(*threads));
    CHECK(args && threads);
    for (int i = 0; i < count; ++i) {
        args[i].value = i + 100;
        threads[i] = worker_start(identity_worker, &args[i]);
    }
    for (int i = 0; i < count; ++i)
        worker_join(threads[i]);
    for (int i = 0; i < count; ++i) {
        CHECK(args[i].id != coordinator);
        for (int j = 0; j < i; ++j)
            CHECK(args[i].id != args[j].id);
    }
    callback_collect();
    CHECK(external_identity() == coordinator && external_local_get() == 71);
    free(args);
    free(threads);
}
static void *handoff_worker(void *raw) {
    CHECK(external_get_value() == 117);
    identity_worker(raw);
    external_set_value(119);
    return NULL;
}
static void handoff(void) {
    int64_t a = external_identity();
    external_local_set(73);
    external_set_value(117);
    identity_arg b = {0, 74};
    worker_join(worker_start(handoff_worker, &b));
    CHECK(external_identity() == a && a != b.id);
    CHECK(external_local_get() == 73 && external_get_value() == 119);
}
static void idle_exit(void) { reclaim_cycles(); }

static event host_exited = EVENT_INIT;
static event priority_set = EVENT_INIT;
static int64_t await_host_exit(void) {
    event_wait(&host_exited);
    return 0;
}
static int64_t signal_priority_set(void) {
    event_set(&priority_set);
    return 0;
}
static void *exiting_host(void *initialize) {
    if (initialize)
        CHECK(ScalaNativeInit() == 0);
    external_test_set_priority_later(await_host_exit, signal_priority_set);
    return NULL;
}
static int native_priority(void) {
#ifdef _WIN32
    return GetThreadPriority(GetCurrentThread());
#else
    int policy;
    struct sched_param param;
    CHECK(pthread_getschedparam(pthread_self(), &policy, &param) == 0);
    return param.sched_priority;
#endif
}
// Never enters Scala. Usually gets the pthread_t of the exited host thread.
static void *unrelated_thread(void *unused) {
    (void)unused;
    int before = native_priority();
    event_set(&host_exited);
    event_wait(&priority_set);
    CHECK(native_priority() == before);
    return NULL;
}
static void set_priority_of_exited(void *initialize) {
    host_thread_t host = worker_start(exiting_host, initialize);
    worker_join(host);
    host_thread_t unrelated = worker_start(unrelated_thread, NULL);
#ifndef _WIN32
    printf("pthread_t reused: %d\n", pthread_equal(host, unrelated) != 0);
#endif
    worker_join(unrelated);
    event_reset(&host_exited);
    event_reset(&priority_set);
}
static void priority_of_exited_threads(void) {
    int initialize = 1;
    set_priority_of_exited(&initialize);
    milestone("library-main-thread");
    for (int i = 0; i < iterations; ++i)
        set_priority_of_exited(NULL);
    milestone("external-thread");
}
