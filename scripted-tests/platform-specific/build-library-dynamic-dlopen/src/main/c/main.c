#include <stdio.h>

#ifdef _WIN32
#include <windows.h>

int wmain(int argc, wchar_t **argv) {
    HMODULE lib = LoadLibraryW(argv[1]);
    if (!lib) {
        fprintf(stderr, "LoadLibraryW failed: %lu\n", GetLastError());
        return 1;
    }
    int (*answer)(void) = (int (*)(void))GetProcAddress(lib, "answer");
    return answer == NULL || answer() != 42;
}
#else
#include <dlfcn.h>

int main(int argc, char **argv) {
    void *lib = dlopen(argv[1], RTLD_NOW);
    if (!lib) {
        fprintf(stderr, "%s\n", dlerror());
        return 1;
    }
    int (*answer)(void) = (int (*)(void))dlsym(lib, "answer");
    return answer == NULL || answer() != 42;
}
#endif
