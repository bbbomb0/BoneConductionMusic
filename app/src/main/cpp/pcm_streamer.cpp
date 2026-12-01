#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <sys/prctl.h>

enum pcm_format { PCM_FORMAT_S16_LE = 0 };
struct pcm;
// Layout matches AOSP tinyalsa asoundlib.h: no silence_size member.
struct pcm_config {
    unsigned int channels;
    unsigned int rate;
    unsigned int period_size;
    unsigned int period_count;
    enum pcm_format format;
    unsigned int start_threshold;
    unsigned int stop_threshold;
    unsigned int silence_threshold;
    int avail_min;
};
extern "C" {
struct pcm *pcm_open(unsigned int, unsigned int, unsigned int, struct pcm_config *);
int pcm_is_ready(const struct pcm *);
const char *pcm_get_error(const struct pcm *);
int pcm_write(struct pcm *, const void *, unsigned int);
void pcm_close(struct pcm *);
}

// Returns 0 on clean EOF, 1 on a complete period, 2 on a final partial period, -1 on I/O error.
static int read_period(int fd, void *buffer, size_t bytes, size_t *read_bytes) {
    uint8_t *p = static_cast<uint8_t *>(buffer);
    *read_bytes = 0;
    while (*read_bytes < bytes) {
        ssize_t n = read(fd, p + *read_bytes, bytes - *read_bytes);
        if (n == 0) return *read_bytes == 0 ? 0 : 2;
        if (n < 0) {
            if (errno == EINTR) continue;
            // adb shell / su may report a closed pipe as ENXIO at EOF.
            if (errno == ENXIO) return *read_bytes == 0 ? 0 : 2;
            return -1;
        }
        *read_bytes += static_cast<size_t>(n);
    }
    return 1;
}

int main(int argc, char **argv) {
    // Close the fork/register window: no orphan can outlive the route wrapper.
    pid_t parent = getppid();
    if (parent == 1 || prctl(PR_SET_PDEATHSIG, SIGTERM) != 0 || getppid() != parent) {
        fputs("PCM_ERROR=parent_identity_lost\n", stdout);
        return 7;
    }
    unsigned int card = 0, device = 8, channels = 1, rate = 48000;
    unsigned int period = 512, periods = 4;
    if (argc > 1) card = strtoul(argv[1], nullptr, 10);
    if (argc > 2) device = strtoul(argv[2], nullptr, 10);
    if (argc > 3) channels = strtoul(argv[3], nullptr, 10);
    if (argc > 4) rate = strtoul(argv[4], nullptr, 10);
    if (argc > 5) period = strtoul(argv[5], nullptr, 10);
    if (channels != 1 || rate != 48000 || period == 0) {
        printf("PCM_ERROR=unsupported_config: require mono 48000Hz and nonzero period\n");
        fflush(stdout);
        fputs("unsupported_config: require mono 48000Hz and nonzero period\n", stderr);
        return 2;
    }

    struct pcm_config config = {};
    config.channels = channels;
    config.rate = rate;
    config.period_size = period;
    config.period_count = periods;
    config.format = PCM_FORMAT_S16_LE;

    struct pcm *pcm = pcm_open(card, device, 0, &config);
    if (!pcm || !pcm_is_ready(pcm)) {
        const char *message = pcm ? pcm_get_error(pcm) : "null handle";
        printf("PCM_ERROR=pcm_open_failed: %s\n", message);
        fflush(stdout);
        fprintf(stderr, "pcm_open_failed: %s\n", message);
        if (pcm) pcm_close(pcm);
        return 3;
    }

    printf("PCM_READY card=%u device=%u channels=%u rate=%u period=%u\n",
           card, device, channels, rate, period);
    fflush(stdout);

    const size_t bytes = static_cast<size_t>(period) * channels * sizeof(int16_t);
    void *buffer = malloc(bytes);
    if (!buffer) {
        printf("PCM_ERROR=buffer_alloc_failed\n");
        fflush(stdout);
        fputs("buffer_alloc_failed\n", stderr);
        pcm_close(pcm);
        return 4;
    }

    int rc = 0;
    for (;;) {
        size_t got = 0;
        int status = read_period(STDIN_FILENO, buffer, bytes, &got);
        if (status == 0) break;
        if (status < 0) {
            fprintf(stderr, "stdin_read_failed: errno=%d\n", errno);
            rc = 5;
            break;
        }
        if (status == 2) memset(static_cast<uint8_t *>(buffer) + got, 0, bytes - got);
        // pcm_open prepares the stream; pcm_write performs auto-start on the first write.
        if (pcm_write(pcm, buffer, static_cast<unsigned int>(bytes)) < 0) {
            fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
            rc = 6;
            break;
        }
        if (status == 2) break;
    }

    free(buffer);
    pcm_close(pcm);
    return rc;
}
