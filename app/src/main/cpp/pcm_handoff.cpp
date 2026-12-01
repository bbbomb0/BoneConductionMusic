// Current-ROM haptic stream STOP notification. No PCM or HAL memory writes.
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/stat.h>
#include <sys/file.h>
#include <sys/wait.h>
#include <sys/system_properties.h>
#include <poll.h>
#include <fcntl.h>
#include <unistd.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <ctype.h>
#include <errno.h>

static bool trusted(int fd, bool directory) {
    struct stat st = {};
    return !fstat(fd, &st) && st.st_uid == 0 && !(st.st_mode & 0022)
        && (directory ? S_ISDIR(st.st_mode) : S_ISREG(st.st_mode));
}
static bool field(int dir, const char* name, char* out, size_t cap) {
    int fd = openat(dir, name, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    ssize_t n = trusted(fd, false) ? read(fd, out, cap - 1) : -1;
    close(fd);
    if (n <= 0 || n >= (ssize_t)cap - 1) return false;
    out[n] = 0;
    while (n && (out[n-1] == '\n' || out[n-1] == '\r')) out[--n] = 0;
    return n > 0;
}
// All executables and arguments are fixed; wrapper bounds total runtime to 2 s.
static bool capture(const char* exe, const char* a, const char* b, const char* c, char* out, size_t cap) {
    int p[2]; if (pipe2(p, O_CLOEXEC)) return false;
    pid_t pid = fork();
    if (pid == 0) {
        dup2(p[1], STDOUT_FILENO); close(p[0]); close(p[1]); close(9);
        execl(exe, exe, a, b, c, (char*)nullptr); _exit(127);
    }
    close(p[1]);
    if (pid < 0) { close(p[0]); return false; }
    size_t used = 0; ssize_t n;
    while (used < cap - 1 && (n = read(p[0], out + used, cap - 1 - used)) > 0) used += n;
    out[used] = 0; close(p[0]); int status = 0;
    while (waitpid(pid, &status, 0) < 0) if (errno != EINTR) return false;
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}
static bool profile() {
    char device[PROP_VALUE_MAX] = {}, rom[PROP_VALUE_MAX] = {}, hash[256] = {};
    __system_property_get("ro.product.device", device);
    __system_property_get("ro.build.version.incremental", rom);
    return !strcmp(device, "dali") && !strcmp(rom, "OS4.0.3.0.XONCNXM")
        && capture("/system/bin/sha256sum", "/vendor/lib64/hw/audio.primary.mediatek.so", nullptr, nullptr, hash, sizeof(hash))
        && !strncmp(hash, "e65ebef97c34c0dd7e1b586f683e742238d56bcfaa85715a8c6b1c630b603af8  ", 66);
}
static bool controls_off() {
    const char* names[] = {"Haptics Source", "I2SOUT4_CH3 DL8_CH1", "I2SOUT4_CH4 DL8_CH2"};
    char text[256];
    for (int i = 0; i < 3; ++i) {
        if (!capture("/system/bin/tinymix", "-D", "0", names[i], text, sizeof(text))) return false;
        if (i == 0 ? !strstr(text, ">Off ") : !strstr(text, ": Off\n")) return false;
    }
    return true;
}
static bool writer_gone(int dir) {
    char pid[32], start[32], path[80], stat[1024];
    if (!field(dir, "writer_pid", pid, sizeof(pid)) || !field(dir, "writer_start", start, sizeof(start))) return false;
    for (const char* p = pid; *p; ++p) if (!isdigit(*p)) return false;
    if (!strcmp(pid, "0")) return true;
    snprintf(path, sizeof(path), "/proc/%s/stat", pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return errno == ENOENT;
    ssize_t n = read(fd, stat, sizeof(stat)-1); close(fd);
    if (n <= 0) return false;
    stat[n] = 0; char* p = strrchr(stat, ')');
    if (!p || p[1] != ' ') return false;
    p += 2;
    if (*p == 'Z') return true;
    char* save = nullptr; char* part = strtok_r(p, " ", &save);
    for (int i = 0; i < 19 && part; ++i) part = strtok_r(nullptr, " ", &save);
    return part && strcmp(part, start);
}
static int failure(const char* reason, int code) {
    printf("HAL_STOP=failed reason=%s errno=%d\n", reason, errno); return code;
}
int main(int argc, char** argv) {
    if (getuid() != 0 || argc != 2 || !*argv[1] || strlen(argv[1]) > 80) return failure("arguments_or_uid", 2);
    for (const char* p = argv[1]; *p; ++p) if (!isalnum(*p) && *p != '-' && *p != '_') return failure("token", 2);
    int root = open("/data/adb/soundengine", O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
    int dir = root < 0 ? -1 : openat(root, "pcm-state", O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW);
    struct stat held = {}, gate = {};
    if (root < 0 || dir < 0 || !trusted(root, true) || !trusted(dir, true)
        || fstat(9, &held) || fstatat(root, "pcm-gate", &gate, AT_SYMLINK_NOFOLLOW)
        || held.st_dev != gate.st_dev || held.st_ino != gate.st_ino || !S_ISREG(gate.st_mode)
        || flock(9, LOCK_EX | LOCK_NB)) return failure("ownership_lock", 3);
    char token[128], released[128], boot[128], current[128] = {};
    int bootfd = open("/proc/sys/kernel/random/boot_id", O_RDONLY | O_CLOEXEC);
    ssize_t n = bootfd < 0 ? -1 : read(bootfd, current, sizeof(current)-1);
    if (bootfd >= 0) close(bootfd);
    if (n > 0 && current[n-1] == '\n') current[n-1] = 0;
    if (n <= 0 || !field(dir, "token", token, sizeof(token)) || strcmp(token, argv[1])
        || !field(dir, "released", released, sizeof(released)) || strcmp(released, token)
        || !field(dir, "boot", boot, sizeof(boot)) || strcmp(boot, current) || !writer_gone(dir)) return failure("release_receipt", 4);
    if (!profile()) { puts("HAL_STOP=unsupported_profile"); return 10; }
    // Exclusive ALSA substream open excludes foreign PCM during notification.
    int pcm = open("/dev/snd/pcmC0D8p", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (pcm < 0) return failure("pcm_reservation", 5);
    if (!controls_off()) return failure("controls_not_off", 6);
    int fd = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
    sockaddr_un a = {}; a.sun_family = AF_UNIX;
    strcpy(a.sun_path, "/dev/socket/vibrator_audio_socket_0");
    if (fd < 0 || connect(fd, (sockaddr*)&a, sizeof(a)) < 0) return failure("connect", 7);
    uint8_t message[72] = {}; message[0] = 42; message[4] = 1;
    if (send(fd, message, sizeof(message), MSG_NOSIGNAL) != sizeof(message)) return failure("send", 8);
    pollfd poller = {fd, POLLIN, 0}; uint8_t ack[4] = {};
    if (poll(&poller, 1, 700) <= 0 || recv(fd, ack, sizeof(ack), 0) != 2 || ack[0] != 1 || ack[1] != 0) return failure("ack", 9);
    close(fd); close(pcm); close(dir); close(root);
    puts("HAL_STOP=confirmed ack=0100 no_pcm_data_written=1"); return 0;
}
