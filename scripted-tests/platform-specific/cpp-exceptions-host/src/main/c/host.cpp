// Host program for a Scala Native library built with C++ exceptions.
// Scala exceptions escaping to C++ must be descriptive (#3595).
#include <cassert>
#include <cstdio>
#include <cstring>
#include <exception>

extern "C" {
int ScalaNativeInit(void);
int sn_throwing(void);
}

int main(int argc, char **argv) {
    assert(ScalaNativeInit() == 0);
    if (argc > 1 && strcmp(argv[1], "uncaught") == 0) {
        // Let the exception reach std::terminate; the runtime reports it.
        sn_throwing();
        return 0;
    }

    bool caught = false;
    try {
        sn_throwing();
    } catch (const std::exception &e) {
        caught = true;
        printf("what(): %s\n", e.what());
        assert(strstr(e.what(), "libtest$ScalaBoom: boom from Scala") !=
               nullptr);
    }
    assert(caught);
    return 0;
}
