#include <jni.h>
#include <sys/ioctl.h>
#include <termios.h>

JNIEXPORT jint JNICALL Java_com_termux_terminal_JNI_setPtyWindowSizeWithPixels(
    JNIEnv *env, jclass type, jint fd, jint rows, jint columns, jint width, jint height
) {
    (void)env;
    (void)type;
    struct winsize size = {
        .ws_row = (unsigned short)rows,
        .ws_col = (unsigned short)columns,
        .ws_xpixel = (unsigned short)width,
        .ws_ypixel = (unsigned short)height,
    };
    return ioctl(fd, TIOCSWINSZ, &size);
}
