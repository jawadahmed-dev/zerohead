/* The small window while an update is put in place: one look for the three systems. The colours are those of
   Ashfall in the dark (design/tokens.css), and moving water means work, as in the app. */
#include <math.h>
enum {
    LOADER_SIDE = 260, LOADER_ICON = 76, LOADER_ICON_TOP = 58, LOADER_WORDS_TOP = 154,
    LOADER_DOTS_TOP = 200, LOADER_DOTS = 9, LOADER_DOT = 4, LOADER_STEP = 12, LOADER_ROUND = 12
};
#define LOADER_WORDS "Updating zerohead"
#define LOADER_PAGE 0x151413
#define LOADER_TEXT 0xebe6df
#define LOADER_WATER 0x8fb3b0

/* How bright one dot is, from 0 to 1. With reduced motion all of them stand still. */
static double loader_dot(int dot, double seconds, int still) {
    if (still) return 0.6;
    double from = fabs(fmod(seconds * 9, LOADER_DOTS + 6) - 3 - dot);
    return from < 3 ? 1 - from / 4 : 0.25;
}
static int loader_dot_left(int dot) {
    return (LOADER_SIDE - (LOADER_DOTS - 1) * LOADER_STEP - LOADER_DOT) / 2 + dot * LOADER_STEP;
}
