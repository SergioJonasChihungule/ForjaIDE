// Abre a shell num pseudo-terminal: o Android não o permite a partir do Kotlin.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **strings(JNIEnv *env, jobjectArray a) {
    jsize n = (*env)->GetArrayLength(env, a);
    char **r = calloc((size_t) n + 1, sizeof(char *));
    for (jsize i = 0; r && i < n; i++) {
        jstring s = (jstring) (*env)->GetObjectArrayElement(env, a, i);
        const char *c = (*env)->GetStringUTFChars(env, s, NULL);
        r[i] = c ? strdup(c) : NULL;
        if (c) (*env)->ReleaseStringUTFChars(env, s, c);
        (*env)->DeleteLocalRef(env, s);
    }
    return r;
}
static void release(char **l) { if (l) { for (char **p = l; *p; p++) free(*p); free(l); } }
static void size(int fd, int cols, int rows) {
    struct winsize w = { .ws_row = (unsigned short) rows, .ws_col = (unsigned short) cols };
    ioctl(fd, TIOCSWINSZ, &w);
}

/** Linhas inteiras e CTRL+C, sem eco: quem o faz é a Forja, na linha onde se escreve. */
static void cook(int fd) {
    struct termios t;
    if (tcgetattr(fd, &t)) return;
    t.c_lflag |= ICANON | ISIG | IEXTEN;
    t.c_lflag &= (tcflag_t) ~(ECHO | ECHOE | ECHOK | ECHONL | ECHOCTL);
    t.c_oflag |= OPOST | ONLCR;
    t.c_iflag |= IUTF8 | ICRNL;
    t.c_iflag &= (tcflag_t) ~(IXON | IXOFF);
    tcsetattr(fd, TCSANOW, &t);
}

/**
 * Os comandos chegam à shell por um tubo, para ela não fazer eco nem mostrar a linha de comandos; o que ela corre escreve no terminal
 * e lê de /dev/tty. Devolve { terminal, tubo, pid }, ou { -1, errno, 0 }.
 */
JNIEXPORT jintArray JNICALL Java_pt_forja_ide_Pty_start(JNIEnv *env, jclass type, jstring shell, jstring dir, jobjectArray vars, jint cols, jint rows) {
    (void) type;
    jint out[3] = { -1, 0, 0 };
    jintArray result = (*env)->NewIntArray(env, 3);
    if (!result) return NULL;
    const char *cmd = (*env)->GetStringUTFChars(env, shell, NULL);
    const char *cwd = (*env)->GetStringUTFChars(env, dir, NULL);
    char **envp = strings(env, vars);
    char slave[64];
    int in[2] = { -1, -1 };
    int master = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (master < 0 || !envp || grantpt(master) || unlockpt(master) || ptsname_r(master, slave, sizeof slave) || pipe2(in, O_CLOEXEC)) goto fail;

    cook(master);
    size(master, cols, rows);

    pid_t pid = fork();
    if (pid < 0) goto fail;
    if (pid == 0) {
        setsid();
        int s = open(slave, O_RDWR);
        if (s < 0) _exit(126);
        ioctl(s, TIOCSCTTY, 0);
        dup2(in[0], 0); dup2(s, 1); dup2(s, 2);
        for (int i = (int) sysconf(_SC_OPEN_MAX) < 4096 ? (int) sysconf(_SC_OPEN_MAX) : 4096; i > 2; i--) close(i);
        sigset_t none; sigemptyset(&none); sigprocmask(SIG_SETMASK, &none, NULL);
        for (int i = 1; i < 32; i++) signal(i, SIG_DFL);
        if (chdir(cwd)) { /* a shell arranca onde estiver */ }
        char *argv[] = { (char *) cmd, NULL };
        execve(cmd, argv, envp);
        _exit(127);
    }
    close(in[0]);
    out[0] = master; out[1] = in[1]; out[2] = pid;
    goto end;
fail:
    out[1] = errno;
    if (master >= 0) close(master);
    if (in[0] >= 0) { close(in[0]); close(in[1]); }
end:
    release(envp);
    (*env)->ReleaseStringUTFChars(env, shell, cmd);
    (*env)->ReleaseStringUTFChars(env, dir, cwd);
    (*env)->SetIntArrayRegion(env, result, 0, 3, out);
    return result;
}

JNIEXPORT void JNICALL Java_pt_forja_ide_Pty_resize(JNIEnv *env, jclass type, jint fd, jint cols, jint rows) { (void) env; (void) type; size(fd, cols, rows); }
/** Um programa de ecrã inteiro morto à força deixa o terminal a meio. */
JNIEXPORT void JNICALL Java_pt_forja_ide_Pty_reset(JNIEnv *env, jclass type, jint fd) { (void) env; (void) type; cook(fd); }
JNIEXPORT void JNICALL Java_pt_forja_ide_Pty_hangup(JNIEnv *env, jclass type, jint pid) { (void) env; (void) type; if (pid > 1) kill(pid, SIGHUP); }
/** Espera que a shell acabe, para não ficar um processo por recolher. */
JNIEXPORT jint JNICALL Java_pt_forja_ide_Pty_await(JNIEnv *env, jclass type, jint pid) {
    (void) env; (void) type;
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) if (errno != EINTR) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}
