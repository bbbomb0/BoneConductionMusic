#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <math.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

enum pcm_format { PCM_FORMAT_S16_LE = 0 };
struct pcm;
// Layout matches verified /system/lib64/libtinyalsa.so (40 bytes): silence_size +0x20, avail_min +0x24.
struct pcm_config {
    unsigned int channels;
    unsigned int rate;
    unsigned int period_size;
    unsigned int period_count;
    enum pcm_format format;
    unsigned int start_threshold;
    unsigned int stop_threshold;
    unsigned int silence_threshold;
    unsigned int silence_size;
    int avail_min;
};
extern "C" {
struct pcm *pcm_open(unsigned int, unsigned int, unsigned int, struct pcm_config *);
int pcm_is_ready(const struct pcm *);
const char *pcm_get_error(const struct pcm *);
int pcm_write(struct pcm *, const void *, unsigned int);
unsigned int pcm_get_buffer_size(const struct pcm *);
unsigned int pcm_get_xruns(const struct pcm *);
void pcm_close(struct pcm *);
}

// Linux uapi sched_attr for uclamp.min hints (CONFIG_UCLAMP_TASK=y on K80U kernel 6.6).
struct kernel_sched_attr {
    uint32_t size;
    uint32_t sched_policy;
    uint64_t sched_flags;
    int32_t  sched_nice;
    uint32_t sched_priority;
    uint64_t sched_runtime;
    uint64_t sched_deadline;
    uint64_t sched_period;
    uint32_t sched_util_min;
    uint32_t sched_util_max;
};
static constexpr uint64_t kSchedFlagKeepPolicy    = 0x08ull;
static constexpr uint64_t kSchedFlagKeepParams    = 0x10ull;
static constexpr uint64_t kSchedFlagUtilClampMin  = 0x20ull;
static constexpr uint64_t kSchedFlagKeepAll       = kSchedFlagKeepPolicy | kSchedFlagKeepParams;

static volatile sig_atomic_t g_stop_requested = 0;

static void handle_stop_signal(int) {
    g_stop_requested = 1;
}

static void install_signal_handlers() {
    struct sigaction sa = {};
    sa.sa_handler = handle_stop_signal;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = 0; // Do NOT set SA_RESTART so poll()/read() wakes immediately on SIGTERM.
    sigaction(SIGTERM, &sa, nullptr);
    sigaction(SIGINT, &sa, nullptr);
    signal(SIGPIPE, SIG_IGN);
}

static bool set_uclamp_min(pid_t tid, uint32_t util_min) {
#ifdef SYS_sched_setattr
    kernel_sched_attr attr = {};
    attr.size = sizeof(attr);
    attr.sched_flags = kSchedFlagKeepAll | kSchedFlagUtilClampMin;
    attr.sched_util_min = util_min;
    return syscall(SYS_sched_setattr, tid, &attr, 0u) == 0;
#else
    (void)tid;
    (void)util_min;
    return false;
#endif
}

static bool set_mid_cluster_affinity(pid_t tid, const char** label_out) {
    long cpus = sysconf(_SC_NPROCESSORS_CONF);
    cpu_set_t set;
    CPU_ZERO(&set);
    if (cpus >= 7) {
        // MT6991 (Dimensity 9400+): cpu0 carries Mali/display IRQs; cpu4-6 are quiet mid cores (cap=880).
        for (long c = 4; c <= 6 && c < CPU_SETSIZE; ++c) CPU_SET(c, &set);
        if (sched_setaffinity(tid, sizeof(set), &set) == 0) {
            if (label_out) *label_out = "4-6";
            return true;
        }
    }
    if (cpus >= 4) {
        CPU_ZERO(&set);
        for (long c = 1; c < cpus && c < CPU_SETSIZE; ++c) CPU_SET(c, &set);
        if (sched_setaffinity(tid, sizeof(set), &set) == 0) {
            if (label_out) *label_out = "no-cpu0";
            return true;
        }
    }
    if (label_out) *label_out = "default";
    return false;
}

static void configure_realtime_thread() {
    bool rt_ok = false;
    struct sched_param sp = {};
    sp.sched_priority = 3;
    if (sched_setscheduler(0, SCHED_FIFO, &sp) == 0) {
        rt_ok = true;
    }
    const char* aff_label = "default";
    set_mid_cluster_affinity(0, &aff_label);
    bool uclamp_ok = set_uclamp_min(0, 256u);
    bool mlock_ok = (mlockall(MCL_CURRENT | MCL_FUTURE) == 0);
    printf("PCM_RT_SCHED=%s affinity=%s uclamp=%u mlock=%d\n",
           rt_ok ? "fifo:3" : "default", aff_label, uclamp_ok ? 256u : 0u, mlock_ok ? 1 : 0);
    fflush(stdout);
}

// One-time best-effort hint for app's bone-capture & pcm-pipe-writer threads: keep SCHED_OTHER
// nice=-19 (safe for ART GC safepoints), move off GPU-crowded cpu0 to mid cluster 4-6, set uclamp.min.
static bool boost_app_audio_threads(pid_t app_pid) {
    if (app_pid <= 1) return true;
    char task_dir[64];
    snprintf(task_dir, sizeof(task_dir), "/proc/%d/task", static_cast<int>(app_pid));
    DIR* dir = opendir(task_dir);
    if (!dir) return false;
    int boosted = 0;
    struct dirent* ent;
    while ((ent = readdir(dir)) != nullptr) {
        if (ent->d_name[0] < '0' || ent->d_name[0] > '9') continue;
        char comm_path[96], comm[32] = {};
        snprintf(comm_path, sizeof(comm_path), "/proc/%d/task/%s/comm",
                 static_cast<int>(app_pid), ent->d_name);
        int fd = open(comm_path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        ssize_t n = read(fd, comm, sizeof(comm) - 1);
        close(fd);
        if (n <= 0) continue;
        while (n > 0 && (comm[n - 1] == '\n' || comm[n - 1] == '\r')) comm[--n] = '\0';
        if (strcmp(comm, "bone-capture") == 0 || strcmp(comm, "pcm-pipe-writer") == 0) {
            pid_t tid = static_cast<pid_t>(strtol(ent->d_name, nullptr, 10));
            if (tid > 0) {
                const char* aff = "default";
                bool a_ok = set_mid_cluster_affinity(tid, &aff);
                bool u_ok = set_uclamp_min(tid, 192u);
                if (a_ok || u_ok) {
                    printf("PCM_APP_RT_HINT thread=%s tid=%d affinity=%s uclamp=%u\n",
                           comm, static_cast<int>(tid), aff, u_ok ? 192u : 0u);
                    ++boosted;
                }
            }
        }
    }
    closedir(dir);
    if (boosted > 0) fflush(stdout);
    return boosted >= 2;
}

static bool valid_buffer(unsigned int period, unsigned int periods) {
    return (period == 128 || period == 256 || period == 512) && periods >= 2 && periods <= 4;
}

static struct pcm* open_buffer(unsigned int card, unsigned int device, unsigned int period, unsigned int periods) {
    struct pcm_config c = {};
    c.channels = 1;
    c.rate = 48000;
    c.period_size = period;
    c.period_count = periods;
    c.format = PCM_FORMAT_S16_LE;
    // Start DMA after 2 periods so the initial cushion + first burst begin immediately with headroom.
    c.start_threshold = period * 2;
    c.avail_min = static_cast<int>(period);
    return pcm_open(card, device, 0, &c);
}

// Allocation-free buffer-control watcher: checks stat() inode+mtime first, only calls open/read/close
// when the app atomically replaced the control file (zero fopen/malloc on the RT thread).
struct ControlWatcher {
    const char* path = nullptr;
    ino_t last_ino = 0;
    time_t last_sec = 0;
    long last_nsec = 0;
    bool have_stat = false;

    bool poll_update(uint64_t* revision, unsigned int* period, unsigned int* periods) {
        if (!path || !*path) return false;
        struct stat st = {};
        if (stat(path, &st) != 0 || !S_ISREG(st.st_mode)) return false;
        if (have_stat && st.st_ino == last_ino
            && st.st_mtim.tv_sec == last_sec && st.st_mtim.tv_nsec == last_nsec) {
            return false;
        }
        last_ino = st.st_ino;
        last_sec = st.st_mtim.tv_sec;
        last_nsec = st.st_mtim.tv_nsec;
        have_stat = true;

        int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
        if (fd < 0) return false;
        char line[96];
        ssize_t n = read(fd, line, sizeof(line) - 1);
        close(fd);
        if (n <= 0 || n >= static_cast<ssize_t>(sizeof(line) - 1)) return false;
        line[n] = '\0';
        for (ssize_t i = 0; i < n; ++i) {
            char ch = line[i];
            if ((ch < '0' || ch > '9') && ch != ' ' && ch != '\n' && ch != '\r') return false;
        }
        unsigned long long r = 0;
        char extra = 0;
        if (sscanf(line, "%llu %u %u %c", &r, period, periods, &extra) != 3 || r > LLONG_MAX) return false;
        *revision = r;
        return true;
    }
};

static inline uint64_t monotonic_ns() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return uint64_t(t.tv_sec) * 1000000000ull + uint64_t(t.tv_nsec);
}

static inline uint32_t read_le32(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}

static inline uint64_t read_le64(const uint8_t* p) {
    uint64_t value = 0;
    for (unsigned int i = 0; i < 8; ++i) value |= uint64_t(p[i]) << (i * 8);
    return value;
}

static inline uint64_t acquire_slot_generation(const uint8_t* slot) {
    const uint64_t* generation = reinterpret_cast<const uint64_t*>(slot + 8);
    return __atomic_load_n(generation, __ATOMIC_ACQUIRE);
}

// Raised-cosine Q15 fade table (192 frames = 4.0 ms @ 48 kHz) for clickless anti-pop transitions
// across startup, XRUN recovery, resync/trim, buffer hot-switch, pause bridge, and SIGTERM stop.
static constexpr unsigned int kFadeSamples = 192;
static int32_t g_cos_ramp[kFadeSamples];

static void init_cos_ramp() {
    constexpr double kPi = 3.14159265358979323846;
    for (unsigned int i = 0; i < kFadeSamples; ++i) {
        double phase = kPi * double(i + 1) / double(kFadeSamples);
        g_cos_ramp[i] = static_cast<int32_t>(llround(0.5 * (1.0 - cos(phase)) * 32768.0));
    }
}

static inline void apply_fade_in(int16_t* samples, unsigned int count,
                                 unsigned int* fade_left, int16_t fade_from, int16_t* last_sample) {
    unsigned int rem = *fade_left;
    if (rem == 0) {
        if (count > 0) *last_sample = samples[count - 1];
        return;
    }
    unsigned int n = rem < count ? rem : count;
    unsigned int start_idx = kFadeSamples - rem;
    for (unsigned int i = 0; i < n; ++i) {
        int32_t w = g_cos_ramp[start_idx + i];
        int32_t mixed = (int32_t(fade_from) * (32768 - w) + int32_t(samples[i]) * w + 16384) >> 15;
        samples[i] = static_cast<int16_t>(mixed);
    }
    *fade_left = rem - n;
    if (count > 0) *last_sample = samples[count - 1];
}

static void build_fade_out_period(int16_t* samples, unsigned int period, int16_t* last_sample) {
    int16_t from = *last_sample;
    if (from == 0) {
        memset(samples, 0, static_cast<size_t>(period) * sizeof(int16_t));
        return;
    }
    unsigned int n = period < kFadeSamples ? period : kFadeSamples;
    for (unsigned int i = 0; i < n; ++i) {
        unsigned int idx = ((i + 1u) * kFadeSamples) / n - 1u;
        int32_t w = g_cos_ramp[idx];
        samples[i] = static_cast<int16_t>((int32_t(from) * (32768 - w) + 16384) >> 15);
    }
    if (n < period) {
        memset(samples + n, 0, static_cast<size_t>(period - n) * sizeof(int16_t));
    }
    *last_sample = 0;
}

static inline unsigned int round_up_period(unsigned int frames, unsigned int period) {
    return ((frames + period - 1u) / period) * period;
}

// Lockstep SHM-v2 reader + internal 8192-frame (170.7 ms) burst-absorbing FIFO.
// Copies directly from SHM slot into the userspace FIFO (single copy, no intermediate bounce buffer),
// enforces AArch64 dmb ishld (atomic_thread_fence(__ATOMIC_ACQUIRE)) before the trailing seqlock load,
// and treats torn metadata during slot wraparound as overwritten_doorbells resync instead of fatal exit.
struct alignas(64) StreamInput {
    static constexpr uint32_t kFramedMagic = 0x31504453u; // "SDP1"
    static constexpr uint32_t kShmMagic    = 0x32534453u; // "SDS2"
    static constexpr size_t   kShmSlots    = 32;          // 32 x 2048B = 64 KiB (85.3 ms @ 128fr)
    static constexpr size_t   kShmStride   = 2048;        // 32 x 64B cache lines; zero false sharing
    static constexpr size_t   kShmHeaderBytes = 24;
    static constexpr size_t   kMaxPayloadBytes = 1920;    // 960 mono S16 frames
    static constexpr size_t   kShmTotal    = kShmSlots * kShmStride;
    static constexpr size_t   kFifoFrames  = 8192;        // power-of-2; 170.67 ms @ 48 kHz
    static constexpr size_t   kFifoMask    = kFifoFrames - 1;
    static constexpr uint64_t kIngressMaxAgeNs = 70000000ull; // 70 ms (above PcmPipe's 65 ms cap)

    enum Mode { kRaw, kFramedV1, kShmV2 };

    alignas(64) int16_t fifo[kFifoFrames];
    size_t fifo_head = 0;
    size_t fifo_count = 0;

    // Non-blocking stdin assembly buffer: drains up to 32 SHM doorbells (256 B) in one read() syscall.
    uint8_t rx_buf[2048];
    size_t rx_len = 0;
    size_t rx_off = 0;
    uint8_t raw_pending_byte = 0;
    bool has_raw_pending = false;

    Mode mode = kRaw;
    const uint8_t* shm_base = nullptr;
    int shm_fd = -1;
    bool eof = false;
    bool fatal = false;
    const char* fatal_reason = "ok";
    int fatal_errno = 0;
    bool resync_pending = false;

    uint64_t dropped_frames = 0;
    uint64_t resyncs = 0;
    uint64_t overwritten_doorbells = 0;

    bool attach_shm(const char* path) {
        if (!path || !*path) return false;
        shm_fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
        if (shm_fd < 0) return false;
        struct stat st = {};
        if (fstat(shm_fd, &st) != 0 || !S_ISREG(st.st_mode) || static_cast<size_t>(st.st_size) < kShmTotal) {
            close(shm_fd);
            shm_fd = -1;
            return false;
        }
        void* p = mmap(nullptr, kShmTotal, PROT_READ, MAP_SHARED, shm_fd, 0);
        if (p == MAP_FAILED) {
            close(shm_fd);
            shm_fd = -1;
            return false;
        }
        shm_base = static_cast<const uint8_t*>(p);
        mode = kShmV2;
        return true;
    }

    void detach_shm() {
        if (shm_base) {
            munmap(const_cast<uint8_t*>(shm_base), kShmTotal);
            shm_base = nullptr;
        }
        if (shm_fd >= 0) {
            close(shm_fd);
            shm_fd = -1;
        }
    }

    void drop_oldest(size_t frames, bool mark_resync) {
        if (frames == 0) return;
        if (frames > fifo_count) frames = fifo_count;
        fifo_head = (fifo_head + frames) & kFifoMask;
        fifo_count -= frames;
        dropped_frames += frames;
        if (mark_resync) {
            ++resyncs;
            resync_pending = true;
        }
    }

    void stage_copy_into_fifo(const uint8_t* src_bytes, size_t frames) {
        if (frames > kFifoFrames - fifo_count) {
            drop_oldest(frames - (kFifoFrames - fifo_count), true);
        }
        size_t tail = (fifo_head + fifo_count) & kFifoMask;
        size_t first = kFifoFrames - tail;
        if (first > frames) first = frames;
        memcpy(fifo + tail, src_bytes, first * sizeof(int16_t));
        if (frames > first) {
            memcpy(fifo, src_bytes + first * sizeof(int16_t), (frames - first) * sizeof(int16_t));
        }
    }

    void consume_shm_doorbell(uint64_t seq, uint64_t* cached_now) {
        const uint8_t* slot = shm_base + (static_cast<size_t>(seq & (kShmSlots - 1)) * kShmStride);
        if (acquire_slot_generation(slot) != seq) {
            ++overwritten_doorbells;
            ++resyncs;
            resync_pending = true;
            return;
        }
        const uint32_t magic = read_le32(slot);
        const uint32_t payload_size = read_le32(slot + 4);
        const uint64_t captured_at = read_le64(slot + 16);

        bool header_ok = (magic == kShmMagic) && (payload_size > 0)
                      && (payload_size <= kMaxPayloadBytes) && ((payload_size & 1u) == 0u)
                      && (captured_at != 0);
        if (header_ok && captured_at > *cached_now) {
            // Re-sample CLOCK_MONOTONIC once in case producer wrote after our batch timestamp.
            *cached_now = monotonic_ns();
            if (captured_at > *cached_now) header_ok = false;
        }
        if (!header_ok) {
            // AArch64 seqlock load-load fence: confirm whether writer overwrote slot mid-header-read.
            __atomic_thread_fence(__ATOMIC_ACQUIRE);
            if (acquire_slot_generation(slot) != seq) {
                ++overwritten_doorbells;
                ++resyncs;
                resync_pending = true;
                return;
            }
            fatal = true;
            fatal_reason = (magic != kShmMagic) ? "shm_bad_magic"
                         : (captured_at == 0 || captured_at > *cached_now) ? "shm_bad_timestamp"
                         : "shm_bad_payload_size";
            fatal_errno = 0;
            return;
        }

        const size_t frames = payload_size / sizeof(int16_t);
        if (*cached_now > captured_at && (*cached_now - captured_at) > kIngressMaxAgeNs) {
            __atomic_thread_fence(__ATOMIC_ACQUIRE);
            if (acquire_slot_generation(slot) != seq) {
                ++overwritten_doorbells;
            } else {
                dropped_frames += frames;
            }
            ++resyncs;
            resync_pending = true;
            return;
        }

        // Single direct copy from SHM slot into uncommitted FIFO tail (no intermediate bounce buffer).
        stage_copy_into_fifo(slot + kShmHeaderBytes, frames);

        // CRITICAL ARMv8 barrier (dmb ishld): prevents preceding memcpy plain loads from sinking
        // after the trailing generation load on out-of-order Cortex-X925/X4/A720 cores.
        __atomic_thread_fence(__ATOMIC_ACQUIRE);
        if (acquire_slot_generation(slot) != seq) {
            // Uncommitted tail bytes are discarded simply by not advancing fifo_count.
            ++overwritten_doorbells;
            ++resyncs;
            resync_pending = true;
            return;
        }
        fifo_count += frames;
    }

    void compact_rx() {
        if (rx_off == 0) return;
        size_t rem = rx_len - rx_off;
        if (rem > 0) memmove(rx_buf, rx_buf + rx_off, rem);
        rx_len = rem;
        rx_off = 0;
    }

    void parse_rx_buffer() {
        if (rx_off == rx_len) return;
        uint64_t now = (mode == kRaw) ? 0 : monotonic_ns();
        if (mode == kShmV2) {
            while (!fatal && (rx_len - rx_off) >= 8) {
                uint64_t seq = read_le64(rx_buf + rx_off);
                rx_off += 8;
                consume_shm_doorbell(seq, &now);
            }
        } else if (mode == kFramedV1) {
            while (!fatal && (rx_len - rx_off) >= 16) {
                const uint8_t* h = rx_buf + rx_off;
                uint32_t magic = read_le32(h);
                uint32_t payload_size = read_le32(h + 4);
                uint64_t captured_at = read_le64(h + 8);
                if (magic != kFramedMagic || payload_size == 0 || payload_size > kMaxPayloadBytes
                    || (payload_size & 1u) != 0u || captured_at == 0) {
                    fatal = true;
                    fatal_reason = "framed_bad_header";
                    fatal_errno = 0;
                    return;
                }
                if (captured_at > now) {
                    now = monotonic_ns();
                    if (captured_at > now) {
                        fatal = true;
                        fatal_reason = "framed_future_timestamp";
                        fatal_errno = 0;
                        return;
                    }
                }
                if ((rx_len - rx_off) < 16u + payload_size) break;
                const size_t frames = payload_size / sizeof(int16_t);
                if (now > captured_at && (now - captured_at) > kIngressMaxAgeNs) {
                    dropped_frames += frames;
                    ++resyncs;
                    resync_pending = true;
                } else {
                    stage_copy_into_fifo(h + 16, frames);
                    fifo_count += frames;
                }
                rx_off += 16u + payload_size;
            }
        } else {
            // Raw S16_LE mono fallback
            const uint8_t* p = rx_buf + rx_off;
            size_t avail = rx_len - rx_off;
            if (has_raw_pending && avail > 0) {
                uint8_t pair[2] = { raw_pending_byte, p[0] };
                stage_copy_into_fifo(pair, 1);
                fifo_count += 1;
                p += 1;
                avail -= 1;
                has_raw_pending = false;
            }
            size_t frames = avail / sizeof(int16_t);
            if (frames > 0) {
                stage_copy_into_fifo(p, frames);
                fifo_count += frames;
                p += frames * sizeof(int16_t);
                avail -= frames * sizeof(int16_t);
            }
            if (avail == 1) {
                raw_pending_byte = p[0];
                has_raw_pending = true;
            }
            rx_off = rx_len;
        }
        compact_rx();
    }

    // Drains all immediately available bytes from non-blocking STDIN_FILENO.
    void drain_nonblocking() {
        while (!eof && !fatal && !g_stop_requested) {
            if (rx_len == sizeof(rx_buf)) compact_rx();
            size_t space = sizeof(rx_buf) - rx_len;
            if (space == 0) break;
            ssize_t n = read(STDIN_FILENO, rx_buf + rx_len, space);
            if (n > 0) {
                rx_len += static_cast<size_t>(n);
                parse_rx_buffer();
                if (static_cast<size_t>(n) < space) break;
            } else if (n == 0) {
                eof = true;
                break;
            } else {
                if (errno == EINTR) continue;
                if (errno == EAGAIN || errno == EWOULDBLOCK) break;
                // adb shell / su may report a closed pipe as ENXIO at EOF.
                if (errno == ENXIO) {
                    eof = true;
                    break;
                }
                fatal = true;
                fatal_reason = "stdin_io_error";
                fatal_errno = errno;
                break;
            }
        }
    }

    // Waits via poll() up to timeout_ms (-1 = indefinite). Returns 1 if readable/EOF, 0 on timeout, -1 on signal/error.
    int wait_stdin(int timeout_ms) {
        if (eof || fatal || g_stop_requested) return g_stop_requested ? -1 : 1;
        struct pollfd pfd = {};
        pfd.fd = STDIN_FILENO;
        pfd.events = POLLIN;
        int r = poll(&pfd, 1, timeout_ms);
        if (r > 0) {
            drain_nonblocking();
            return 1;
        }
        if (r == 0) return 0;
        if (errno == EINTR) return -1;
        fatal = true;
        fatal_reason = "poll_error";
        fatal_errno = errno;
        return -1;
    }

    size_t pop_frames(int16_t* dst, size_t max_frames) {
        size_t n = fifo_count < max_frames ? fifo_count : max_frames;
        if (n == 0) return 0;
        size_t first = kFifoFrames - fifo_head;
        if (first > n) first = n;
        memcpy(dst, fifo + fifo_head, first * sizeof(int16_t));
        if (n > first) {
            memcpy(dst + first, fifo, (n - first) * sizeof(int16_t));
        }
        fifo_head = (fifo_head + n) & kFifoMask;
        fifo_count -= n;
        return n;
    }
};

static StreamInput g_input;
static char g_stdout_buf[4096];

static bool write_period_checked(struct pcm* pcm, const int16_t* samples, unsigned int period,
                                 uint32_t* xruns_delta_out) {
    const uint32_t before = pcm_get_xruns(pcm); // Pure memory load; NEVER call pcm_state.
    const unsigned int bytes = period * sizeof(int16_t);
    if (pcm_write(pcm, samples, bytes) < 0) {
        if (xruns_delta_out) *xruns_delta_out = 0;
        return false;
    }
    const uint32_t after = pcm_get_xruns(pcm);
    if (xruns_delta_out) *xruns_delta_out = (after >= before) ? (after - before) : 0;
    return true;
}

static bool write_graceful_silence(struct pcm* pcm, int16_t* scratch, unsigned int period,
                                   unsigned int periods_to_write, int16_t* last_sample,
                                   uint64_t* written_frames, uint64_t* padded_frames) {
    for (unsigned int k = 0; k < periods_to_write; ++k) {
        build_fade_out_period(scratch, period, last_sample);
        if (pcm_write(pcm, scratch, period * sizeof(int16_t)) < 0) return false;
        *written_frames += period;
        *padded_frames += period;
    }
    return true;
}

int main(int argc, char **argv) {
    // Close the fork/register window: no orphan can outlive the route wrapper.
    pid_t parent = getppid();
    if (parent == 1 || prctl(PR_SET_PDEATHSIG, SIGTERM) != 0 || getppid() != parent) {
        fputs("PCM_ERROR=parent_identity_lost\n", stdout);
        return 7;
    }
    install_signal_handlers();
    init_cos_ramp();

    unsigned int card = 0, device = 8, channels = 1, rate = 48000;
    unsigned int period = 128, periods = 4;
    if (argc > 1) card = strtoul(argv[1], nullptr, 10);
    if (argc > 2) device = strtoul(argv[2], nullptr, 10);
    if (argc > 3) channels = strtoul(argv[3], nullptr, 10);
    if (argc > 4) rate = strtoul(argv[4], nullptr, 10);
    if (argc > 5) period = strtoul(argv[5], nullptr, 10);
    if (argc > 6) periods = strtoul(argv[6], nullptr, 10);
    const char* control_path = argc > 7 ? argv[7] : nullptr;
    const bool framed_v1 = argc > 8 && strcmp(argv[8], "framed-v1") == 0;
    const bool shm_mode = argc > 8 && strcmp(argv[8], "shm-v2") == 0;
    const char* shm_path = argc > 9 ? argv[9] : nullptr;
    const pid_t app_pid = (argc > 10 && argv[10][0] >= '0' && argv[10][0] <= '9')
                        ? static_cast<pid_t>(strtol(argv[10], nullptr, 10)) : 0;

    if (channels != 1 || rate != 48000 || !valid_buffer(period, periods)) {
        printf("PCM_ERROR=unsupported_config: require mono 48000Hz and nonzero period\n");
        fflush(stdout);
        fputs("unsupported_config: require mono 48000Hz and nonzero period\n", stderr);
        return 2;
    }

    // Set stdin non-blocking for zero-stall batch doorbell draining with poll().
    int stdin_flags = fcntl(STDIN_FILENO, F_GETFL, 0);
    if (stdin_flags >= 0) fcntl(STDIN_FILENO, F_SETFL, stdin_flags | O_NONBLOCK);

    configure_realtime_thread();

    StreamInput& input = g_input;
    if (shm_mode) {
        if (!input.attach_shm(shm_path)) {
            printf("PCM_ERROR=shm_attach_failed\n");
            fflush(stdout);
            return 3;
        }
    } else if (framed_v1) {
        input.mode = StreamInput::kFramedV1;
    } else {
        input.mode = StreamInput::kRaw;
    }

    struct pcm *pcm = open_buffer(card, device, period, periods);
    if (!pcm || !pcm_is_ready(pcm)) {
        const char *message = pcm ? pcm_get_error(pcm) : "null handle";
        printf("PCM_ERROR=pcm_open_failed: %s\n", message);
        fflush(stdout);
        fprintf(stderr, "pcm_open_failed: %s\n", message);
        if (pcm) pcm_close(pcm);
        input.detach_shm();
        return 3;
    }

    setvbuf(stdout, g_stdout_buf, _IOFBF, sizeof(g_stdout_buf));

    printf("PCM_READY card=%u device=%u channels=%u rate=%u period=%u periods=%u buffer_frames=%u ipc=%s fmt=s16le slots=%zu\n",
           card, device, channels, rate, period, periods, pcm_get_buffer_size(pcm),
           shm_mode ? "shm-v2" : (framed_v1 ? "framed-v1" : "raw"),
           shm_mode ? StreamInput::kShmSlots : 0u);
    printf("PCM_BUFFER_APPLIED revision=0 period=%u periods=%u buffer_frames=%u\n",
           period, periods, pcm_get_buffer_size(pcm));

    alignas(64) int16_t out_period[512];
    alignas(64) int16_t silence_period[512];

    ControlWatcher ctrl;
    ctrl.path = control_path;

    // Self-healing burst-aware playout cushion parameters:
    // REMOTE_SUBMIX emits 1024-frame (21.33 ms) bursts with up to 26.83 ms (+5.50 ms) wait jitter.
    // A 512-frame (10.67 ms) cushion ensures 1024 + 512 = 1536 fr (32.0 ms) buffered right after each
    // burst across ALSA (768 fr for 256x3) + userspace FIFO (768 fr), giving 10.67 ms nominal margin
    // (5.17 ms even on a 26.83 ms spike) and breaking any phase-locked XRUN limit cycle automatically.
    static constexpr unsigned int kExpectedBurstFrames = 1024;
    static constexpr unsigned int kBaseCushionFrames   = 512;
    static constexpr unsigned int kMaxCushionFrames    = 1024;

    unsigned int base_cushion = round_up_period(kBaseCushionFrames, period);
    unsigned int cushion_frames = base_cushion;
    uint64_t last_xrun_ns = 0;

    int rc = 0;
    uint64_t written_frames = 0, padded_frames = 0, bridge_pads = 0, next_report = rate;
    uint64_t counter_offset = 0, seen_revision = 0, next_config_check = rate / 5;
    int16_t last_sample = 0;
    int16_t fade_from = 0;
    unsigned int fade_left = 0;
    bool needs_prime = true;
    unsigned int idle_bridge_count = 0;
    bool app_threads_boosted = (app_pid <= 1);
    bool pcm_failed = false;

    // On the verified ROM pcm_get_xruns is one memory load. pcm_state instead sends
    // SYNC_PTR with flags=0 and can overwrite the RW stream's appl_ptr.
    printf("PCM_PROGRESS frames=0 padded_frames=0 recovered_xruns=%u discarded_frames=0 resyncs=0 overwritten_doorbells=0 cushion_frames=%u bridge_pads=0\n",
           pcm_get_xruns(pcm), cushion_frames);
    fflush(stdout);

    // Avoid blocking the SCHED_FIFO loop if stdout pipe fills transiently during playback.
    int stdout_flags = fcntl(STDOUT_FILENO, F_GETFL, 0);
    if (stdout_flags >= 0) fcntl(STDOUT_FILENO, F_SETFL, stdout_flags | O_NONBLOCK);

    for (;;) {
        if (g_stop_requested) break;

        // 1. Check for hot buffer change at most 5 Hz via stat() mtime/inode (zero fopen/malloc).
        if (written_frames >= next_config_check) {
            next_config_check = written_frames + rate / 5;
            uint64_t revision = 0;
            unsigned int requested_period = 0, requested_periods = 0;
            if (ctrl.poll_update(&revision, &requested_period, &requested_periods) && revision > seen_revision) {
                seen_revision = revision;
                if (!valid_buffer(requested_period, requested_periods)) {
                    printf("PCM_BUFFER_REJECTED revision=%llu reason=unsupported_config\n",
                           (unsigned long long)revision);
                    fflush(stdout);
                } else {
                    if (period != requested_period || periods != requested_periods) {
                        // Graceful ramp-to-zero before reopening our owned PCM fd to prevent switch click.
                        if (!needs_prime) {
                            write_graceful_silence(pcm, silence_period, period, 1, &last_sample,
                                                   &written_frames, &padded_frames);
                        }
                        counter_offset += pcm_get_xruns(pcm);
                        pcm_close(pcm);
                        pcm = open_buffer(card, device, requested_period, requested_periods);
                        if (pcm && pcm_is_ready(pcm)) {
                            period = requested_period;
                            periods = requested_periods;
                            base_cushion = round_up_period(kBaseCushionFrames, period);
                            cushion_frames = base_cushion;
                            last_sample = 0;
                            fade_from = 0;
                            fade_left = kFadeSamples;
                            needs_prime = true;
                            idle_bridge_count = 0;
                        } else {
                            if (pcm) pcm_close(pcm);
                            pcm = open_buffer(card, device, period, periods);
                            if (!pcm || !pcm_is_ready(pcm)) {
                                if (stdout_flags >= 0) fcntl(STDOUT_FILENO, F_SETFL, stdout_flags);
                                fputs("PCM_ERROR=buffer_switch_and_restore_failed\n", stdout);
                                fflush(stdout);
                                rc = 6;
                                pcm_failed = true;
                                break;
                            }
                            last_sample = 0;
                            needs_prime = true;
                            printf("PCM_BUFFER_REJECTED revision=%llu reason=open_failed kept_period=%u kept_periods=%u\n",
                                   (unsigned long long)revision, period, periods);
                            fflush(stdout);
                            continue;
                        }
                    }
                    printf("PCM_BUFFER_APPLIED revision=%llu period=%u periods=%u buffer_frames=%u\n",
                           (unsigned long long)revision, period, periods, pcm_get_buffer_size(pcm));
                    fflush(stdout);
                }
            }
        }

        // 2. Drain any immediately ready doorbells/frames from stdin in one syscall.
        input.drain_nonblocking();
        if (input.fatal) {
            fprintf(stderr, "stdin_read_failed: reason=%s errno=%d\n", input.fatal_reason, input.fatal_errno);
            rc = 5;
            break;
        }

        // 3. Wait if we do not yet have a full ALSA period queued.
        while (input.fifo_count < period && !input.eof && !input.fatal && !g_stop_requested) {
            int timeout_ms = -1;
            const unsigned int ring_ms = (period * periods * 1000u) / rate;
            if (!needs_prime && idle_bridge_count < 2 && ring_ms >= 8u) {
                // Leave ~3 ms safety margin before DMA empties to prevent hard EPIPE clicks on rare >29 ms spikes.
                timeout_ms = static_cast<int>(ring_ms - 3u);
            }
            int wr = input.wait_stdin(timeout_ms);
            if (wr < 0) {
                if (g_stop_requested) break;
                if (input.fatal) break;
                continue;
            }
            if (wr == 0 && !needs_prime) {
                // Bridge brief extreme spike (or fade cleanly into pause) without triggering ALSA EPIPE.
                build_fade_out_period(silence_period, period, &last_sample);
                uint32_t xr_delta = 0;
                if (!write_period_checked(pcm, silence_period, period, &xr_delta)) {
                    fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
                    rc = 6;
                    pcm_failed = true;
                    break;
                }
                written_frames += period;
                padded_frames += period;
                ++bridge_pads;
                ++idle_bridge_count;
                fade_from = 0;
                fade_left = kFadeSamples;
                if (idle_bridge_count >= 2) {
                    // Source is paused/silent: enter indefinite zero-CPU wait and re-prime on resume.
                    needs_prime = true;
                }
            }
        }
        if (g_stop_requested || pcm_failed) break;
        if (input.fatal) {
            fprintf(stderr, "stdin_read_failed: reason=%s errno=%d\n", input.fatal_reason, input.fatal_errno);
            rc = 5;
            break;
        }
        if (input.fifo_count == 0 && input.eof) break;

        // 4. Single one-time app thread scheduling hint before DMA starts (both threads already live).
        if (!app_threads_boosted) {
            boost_app_audio_threads(app_pid);
            app_threads_boosted = true;
        }

        // 5. Prime burst cushion on startup, resume-from-pause, or buffer switch (only on non-trivial stream).
        if (needs_prime && !(input.eof && input.fifo_count < period)) {
            unsigned int pad_periods = cushion_frames / period;
            if (pad_periods > 0) {
                if (!write_graceful_silence(pcm, silence_period, period, pad_periods,
                                            &last_sample, &written_frames, &padded_frames)) {
                    fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
                    rc = 6;
                    pcm_failed = true;
                    break;
                }
            }
            fade_from = 0;
            fade_left = kFadeSamples;
            needs_prime = false;
            idle_bridge_count = 0;
            // Catch any trailing doorbells of the first 1024-frame burst right away.
            input.drain_nonblocking();
        }

        // 6. Bound excess FIFO buildup (e.g., resume surge or BT clock skew) via smooth crossfade trim.
        const size_t high_water = cushion_frames + kExpectedBurstFrames + 512u;
        const size_t trim_target = cushion_frames + 512u;
        if (input.fifo_count > high_water) {
            input.drop_oldest(input.fifo_count - trim_target, true);
        }
        if (input.resync_pending && fade_left == 0) {
            fade_from = last_sample;
            fade_left = kFadeSamples;
        }

        // 7. Assemble next ALSA period and apply C1 raised-cosine fade only when active.
        size_t got_frames = input.pop_frames(out_period, period);
        bool final_partial = false;
        if (got_frames < period) {
            // Final partial period at clean EOF: ramp tail to zero smoothly.
            int16_t tail_sample = (got_frames > 0) ? out_period[got_frames - 1] : last_sample;
            apply_fade_in(out_period, static_cast<unsigned int>(got_frames), &fade_left, fade_from, &tail_sample);
            unsigned int tail_pad = period - static_cast<unsigned int>(got_frames);
            build_fade_out_period(out_period + got_frames, tail_pad, &tail_sample);
            last_sample = 0;
            padded_frames += tail_pad;
            final_partial = true;
        } else {
            apply_fade_in(out_period, period, &fade_left, fade_from, &last_sample);
        }

        // 8. Blocking write to ALSA DMA ring + 1-load silent EPIPE recovery detection.
        uint32_t xruns_delta = 0;
        if (!write_period_checked(pcm, out_period, period, &xruns_delta)) {
            fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
            rc = 6;
            pcm_failed = true;
            break;
        }
        written_frames += period;
        idle_bridge_count = 0;

        // 9. Self-healing post-EPIPE cushion restoration (breaks 25-47/s XRUN limit cycle on 1st slip!).
        if (xruns_delta > 0 && !final_partial && !input.eof && !g_stop_requested) {
            uint64_t now = monotonic_ns();
            if (last_xrun_ns != 0 && (now - last_xrun_ns) < 10000000000ull) {
                unsigned int bumped = cushion_frames + period;
                if (bumped <= round_up_period(kMaxCushionFrames, period)) {
                    cushion_frames = bumped;
                }
            }
            last_xrun_ns = now;
            input.drain_nonblocking();
            unsigned int target_pad_periods = cushion_frames / period;
            if (target_pad_periods > 0) {
                if (!write_graceful_silence(pcm, silence_period, period, target_pad_periods,
                                            &last_sample, &written_frames, &padded_frames)) {
                    fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
                    rc = 6;
                    pcm_failed = true;
                    break;
                }
                ++bridge_pads;
            }
            fade_from = 0;
            fade_left = kFadeSamples;
        } else if (cushion_frames > base_cushion && last_xrun_ns != 0) {
            // Gently relax temporary backoff after 60 s of continuous zero-XRUN playback.
            if (written_frames >= next_report) {
                uint64_t now = monotonic_ns();
                if (now > last_xrun_ns && (now - last_xrun_ns) > 60000000000ull) {
                    cushion_frames -= period;
                    last_xrun_ns = now;
                }
            }
        }

        // 10. Emit telemetry ONLY AFTER pcm_write() returns (never stalls recovery write!).
        if (input.resync_pending) {
            input.resync_pending = false;
            printf("PCM_RESYNC dropped_frames=%llu events=%llu overwritten_doorbells=%llu max_packet_age_ms=%llu\n",
                   (unsigned long long)input.dropped_frames,
                   (unsigned long long)input.resyncs,
                   (unsigned long long)input.overwritten_doorbells,
                   (unsigned long long)(StreamInput::kIngressMaxAgeNs / 1000000ull));
            fflush(stdout);
        }
        if (written_frames >= next_report) {
            printf("PCM_PROGRESS frames=%llu padded_frames=%llu recovered_xruns=%llu discarded_frames=%llu resyncs=%llu overwritten_doorbells=%llu cushion_frames=%u bridge_pads=%llu\n",
                   (unsigned long long)written_frames,
                   (unsigned long long)padded_frames,
                   (unsigned long long)(counter_offset + pcm_get_xruns(pcm)),
                   (unsigned long long)input.dropped_frames,
                   (unsigned long long)input.resyncs,
                   (unsigned long long)input.overwritten_doorbells,
                   cushion_frames,
                   (unsigned long long)bridge_pads);
            fflush(stdout);
            next_report = written_frames + rate;
        }
        if (final_partial) break;
    }

    // Graceful anti-pop ramp-to-zero + 1 silent tail period before closing ALSA handle on SIGTERM/EOF.
    if (pcm && !pcm_failed && !needs_prime) {
        unsigned int tail_periods = (last_sample != 0) ? 2u : 1u;
        write_graceful_silence(pcm, silence_period, period, tail_periods,
                               &last_sample, &written_frames, &padded_frames);
    }

    input.detach_shm();
    const uint64_t recovered_xruns = counter_offset + (pcm ? pcm_get_xruns(pcm) : 0);
    if (pcm) pcm_close(pcm);

    if (stdout_flags >= 0) fcntl(STDOUT_FILENO, F_SETFL, stdout_flags);
    clearerr(stdout);
    printf("PCM_PROGRESS frames=%llu padded_frames=%llu recovered_xruns=%llu discarded_frames=%llu resyncs=%llu overwritten_doorbells=%llu cushion_frames=%u bridge_pads=%llu\n",
           (unsigned long long)written_frames,
           (unsigned long long)padded_frames,
           (unsigned long long)recovered_xruns,
           (unsigned long long)input.dropped_frames,
           (unsigned long long)input.resyncs,
           (unsigned long long)input.overwritten_doorbells,
           cushion_frames,
           (unsigned long long)bridge_pads);
    fflush(stdout);
    return rc;
}
