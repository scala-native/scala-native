#ifdef SCALANATIVE_TEST_CUSTOM_MAIN
#include <stdio.h>

int app_main(int argc, char **argv);

int main(int argc, char **argv) {
    printf("custom main\n");
    fflush(stdout);
    return app_main(argc, argv);
}
#endif
