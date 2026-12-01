#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <limits.h>
#include <sys/prctl.h>
#include <time.h>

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
unsigned int pcm_get_buffer_size(const struct pcm *);
unsigned int pcm_get_xruns(const struct pcm *);
void pcm_close(struct pcm *);
}

static bool valid_buffer(unsigned int period,unsigned int periods) {
    return (period==128||period==256||period==512)&&periods>=2&&periods<=4;
}
static struct pcm* open_buffer(unsigned int card,unsigned int device,unsigned int period,unsigned int periods) {
    struct pcm_config c={};c.channels=1;c.rate=48000;c.period_size=period;c.period_count=periods;c.format=PCM_FORMAT_S16_LE;
    return pcm_open(card,device,0,&c);
}
// An app-private, per-session file is atomically replaced off the audio thread.
// Never run commands or query PCM state. Reads happen at most ten times/second.
static bool read_request(const char* path,uint64_t* revision,unsigned int* period,unsigned int* periods) {
    if(!path||!*path)return false;
    FILE* f=fopen(path,"r");if(!f)return false;
    char line[96];bool ok=fgets(line,sizeof(line),f)!=nullptr&&fgetc(f)==EOF;fclose(f);
    if(!ok)return false;
    for(const char* p=line;*p;p++)if((*p<'0'||*p>'9')&&*p!=' '&&*p!='\n'&&*p!='\r')return false;
    unsigned long long r=0;char extra;
    if(sscanf(line,"%llu %u %u %c",&r,period,periods,&extra)!=3||r>LLONG_MAX)return false;
    *revision=r;return true;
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

static uint64_t monotonic_ns() {
    struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);
    return uint64_t(t.tv_sec)*1000000000ull+t.tv_nsec;
}
// Bound audio age AFTER the process/kernel pipe too. Queue length limits alone
// cannot remove a persistent backlog after a recovered EPIPE or scheduler stall.
struct PacketInput {
    uint8_t data[1920];size_t size=0,offset=0;
    uint64_t captured_at=0,dropped_frames=0,resyncs=0;
    bool recovering=false;
    int read(void* output,size_t bytes,size_t* got) {
        *got=0;
        while(*got<bytes) {
            if(offset==size) {
                uint32_t header[4];size_t n;
                int status=read_period(STDIN_FILENO,header,sizeof(header),&n);
                if(status==0)return *got?2:0;
                if(status!=1||header[0]!=0x31504453u||header[1]==0||header[1]>sizeof(data)||header[1]%2) return -1;
                size=header[1];offset=0;captured_at=uint64_t(header[2])|(uint64_t(header[3])<<32);
                if(!captured_at||captured_at>monotonic_ns())return -1;
                if(read_period(STDIN_FILENO,data,size,&n)!=1)return -1;
            }
            if(monotonic_ns()-captured_at>(recovering?5000000ull:20000000ull)) {
                dropped_frames+=(size-offset+*got)/2;offset=size;*got=0;
                if(!recovering){++resyncs;recovering=true;}
                continue;
            }
            size_t n=size-offset;if(n>bytes-*got)n=bytes-*got;
            memcpy(static_cast<uint8_t*>(output)+*got,data+offset,n);offset+=n;*got+=n;
        }
        return 1;
    }
};

int main(int argc, char **argv) {
    // Close the fork/register window: no orphan can outlive the route wrapper.
    pid_t parent = getppid();
    if (parent == 1 || prctl(PR_SET_PDEATHSIG, SIGTERM) != 0 || getppid() != parent) {
        fputs("PCM_ERROR=parent_identity_lost\n", stdout);
        return 7;
    }
    unsigned int card = 0, device = 8, channels = 1, rate = 48000;
    unsigned int period = 128, periods = 4;
    if (argc > 1) card = strtoul(argv[1], nullptr, 10);
    if (argc > 2) device = strtoul(argv[2], nullptr, 10);
    if (argc > 3) channels = strtoul(argv[3], nullptr, 10);
    if (argc > 4) rate = strtoul(argv[4], nullptr, 10);
    if (argc > 5) period = strtoul(argv[5], nullptr, 10);
    if (argc > 6) periods = strtoul(argv[6], nullptr, 10);
    const char* control_path=argc>7?argv[7]:nullptr;
    const bool framed=argc>8&&strcmp(argv[8],"framed-v1")==0;
    if (channels != 1 || rate != 48000 || !valid_buffer(period,periods)) {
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

    printf("PCM_READY card=%u device=%u channels=%u rate=%u period=%u periods=%u buffer_frames=%u\n",
           card, device, channels, rate, period, periods, pcm_get_buffer_size(pcm));
    fflush(stdout);
    printf("PCM_BUFFER_APPLIED revision=0 period=%u periods=%u buffer_frames=%u\n",period,periods,pcm_get_buffer_size(pcm));fflush(stdout);

    void *buffer = malloc(512*sizeof(int16_t));
    if (!buffer) {
        printf("PCM_ERROR=buffer_alloc_failed\n");
        fflush(stdout);
        fputs("buffer_alloc_failed\n", stderr);
        pcm_close(pcm);
        return 4;
    }

    int rc = 0;
    uint64_t written_frames=0,padded_frames=0,next_report=rate;
    uint64_t counter_offset=0,seen_revision=0,next_config_check=0;
    PacketInput packets;int16_t last_sample=0;unsigned int fade_left=0;
    // On the verified ROM this getter is one memory load. pcm_state instead
    // sends SYNC_PTR with flags=0 and can overwrite the RW stream's appl_ptr.
    printf("PCM_PROGRESS frames=0 padded_frames=0 recovered_xruns=%u discarded_frames=0 resyncs=0\n",pcm_get_xruns(pcm));fflush(stdout);
    for (;;) {
        if(written_frames>=next_config_check){
            next_config_check=written_frames+rate/10;
            uint64_t revision=0;unsigned int requested_period=0,requested_periods=0;
            if(read_request(control_path,&revision,&requested_period,&requested_periods)&&revision>seen_revision){
                seen_revision=revision;
                if(!valid_buffer(requested_period,requested_periods)){
                    printf("PCM_BUFFER_REJECTED revision=%llu reason=unsupported_config\n",(unsigned long long)revision);fflush(stdout);
                }else{
                    if(period!=requested_period||periods!=requested_periods){
                        // This closes/reopens only our owned PCM fd. Capture, root
                        // route, token and DSP remain alive. Preserve lifetime XRUNs.
                        counter_offset+=pcm_get_xruns(pcm);pcm_close(pcm);
                        pcm=open_buffer(card,device,requested_period,requested_periods);
                        if(pcm&&pcm_is_ready(pcm)){period=requested_period;periods=requested_periods;}
                        else{
                            if(pcm)pcm_close(pcm);
                            pcm=open_buffer(card,device,period,periods);
                            if(!pcm||!pcm_is_ready(pcm)){
                                fputs("PCM_ERROR=buffer_switch_and_restore_failed\n",stdout);fflush(stdout);rc=6;break;
                            }
                            printf("PCM_BUFFER_REJECTED revision=%llu reason=open_failed kept_period=%u kept_periods=%u\n",(unsigned long long)revision,period,periods);fflush(stdout);
                            continue;
                        }
                    }
                    printf("PCM_BUFFER_APPLIED revision=%llu period=%u periods=%u buffer_frames=%u\n",(unsigned long long)revision,period,periods,pcm_get_buffer_size(pcm));fflush(stdout);
                }
            }
        }
        const size_t bytes=static_cast<size_t>(period)*sizeof(int16_t);
        size_t got = 0;
        int status = framed ? packets.read(buffer,bytes,&got) : read_period(STDIN_FILENO, buffer, bytes, &got);
        if (status == 0) break;
        if (status < 0) {
            fprintf(stderr, "stdin_read_failed: errno=%d\n", errno);
            rc = 5;
            break;
        }
        if (status == 2) memset(static_cast<uint8_t *>(buffer) + got, 0, bytes - got);
        if(framed&&packets.recovering) {
            fade_left=32;packets.recovering=false;
            printf("PCM_RESYNC dropped_frames=%llu events=%llu max_packet_age_ms=20\n",(unsigned long long)packets.dropped_frames,(unsigned long long)packets.resyncs);fflush(stdout);
        }
        int16_t* samples=static_cast<int16_t*>(buffer);
        for(unsigned int i=0;i<period;++i) {
            if(fade_left){samples[i]=int16_t((int32_t(last_sample)*fade_left+int32_t(samples[i])*(32-fade_left))/32);--fade_left;}
            last_sample=samples[i];
        }
        // pcm_open prepares the stream; pcm_write performs auto-start on the first write.
        if (pcm_write(pcm, buffer, static_cast<unsigned int>(bytes)) < 0) {
            fprintf(stderr, "pcm_write_failed: %s\n", pcm_get_error(pcm));
            rc = 6;
            break;
        }
        written_frames+=period;
        if(status==2)padded_frames+=(bytes-got)/sizeof(int16_t);
        if(written_frames>=next_report){
            printf("PCM_PROGRESS frames=%llu padded_frames=%llu recovered_xruns=%llu discarded_frames=%llu resyncs=%llu\n",(unsigned long long)written_frames,(unsigned long long)padded_frames,(unsigned long long)(counter_offset+pcm_get_xruns(pcm)),(unsigned long long)packets.dropped_frames,(unsigned long long)packets.resyncs);
            fflush(stdout);next_report=written_frames+rate;
        }
        if (status == 2) break;
    }

    free(buffer);
    const uint64_t recovered_xruns=counter_offset+(pcm?pcm_get_xruns(pcm):0);
    if(pcm)pcm_close(pcm);
    printf("PCM_PROGRESS frames=%llu padded_frames=%llu recovered_xruns=%llu discarded_frames=%llu resyncs=%llu\n",(unsigned long long)written_frames,(unsigned long long)padded_frames,(unsigned long long)recovered_xruns,(unsigned long long)packets.dropped_frames,(unsigned long long)packets.resyncs);fflush(stdout);
    return rc;
}
