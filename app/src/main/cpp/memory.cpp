#include "memory.h"

#include <android/log.h>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <signal.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cctype>

#define LOG_TAG "NyxFFMemory"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

namespace nyx {
namespace {

std::atomic<int> g_pid{0};

bool read_via_vm(int pid, uintptr_t address, void* out, size_t size) {
    struct iovec local{out, size};
    struct iovec remote{reinterpret_cast<void*>(address), size};
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    return n == static_cast<ssize_t>(size);
}

bool write_via_vm(int pid, uintptr_t address, const void* in, size_t size) {
    struct iovec local{const_cast<void*>(in), size};
    struct iovec remote{reinterpret_cast<void*>(address), size};
    ssize_t n = process_vm_writev(pid, &local, 1, &remote, 1, 0);
    return n == static_cast<ssize_t>(size);
}

bool read_via_memfd(int pid, uintptr_t address, void* out, size_t size) {
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/mem", pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    bool ok = false;
    off64_t offset = static_cast<off64_t>(address);
    size_t done = 0;
    while (done < size) {
        ssize_t n = pread64(fd, static_cast<uint8_t*>(out) + done, size - done, offset + done);
        if (n <= 0) break;
        done += static_cast<size_t>(n);
    }
    ok = (done == size);
    close(fd);
    return ok;
}

bool write_via_memfd(int pid, uintptr_t address, const void* in, size_t size) {
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/mem", pid);
    int fd = open(path, O_WRONLY | O_CLOEXEC);
    if (fd < 0) return false;
    bool ok = false;
    off64_t offset = static_cast<off64_t>(address);
    size_t done = 0;
    while (done < size) {
        ssize_t n = pwrite64(fd, static_cast<const uint8_t*>(in) + done, size - done, offset + done);
        if (n <= 0) break;
        done += static_cast<size_t>(n);
    }
    ok = (done == size);
    close(fd);
    return ok;
}

// ptrace is only used as a fallback when process_vm_* is denied.
class ScopedPtrace {
public:
    explicit ScopedPtrace(int pid) : pid_(pid) {
        if (ptrace(PTRACE_ATTACH, pid_, nullptr, nullptr) == 0) {
            int status = 0;
            waitpid(pid_, &status, 0);
            attached_ = true;
        }
    }
    ~ScopedPtrace() {
        if (attached_) {
            ptrace(PTRACE_DETACH, pid_, nullptr, nullptr);
        }
    }
    bool attached() const { return attached_; }

private:
    int pid_;
    bool attached_ = false;
};

int hex_nibble(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

} // namespace

void set_target_pid(int pid) { g_pid = pid; }
int target_pid() { return g_pid.load(); }

bool pid_alive(int pid) {
    if (pid <= 0) return false;
    return kill(pid, 0) == 0 || errno == EPERM;
}

bool read_bytes(int pid, uintptr_t address, void* out, size_t size) {
    if (!out || size == 0) return false;
    if (read_via_vm(pid, address, out, size)) return true;
    if (read_via_memfd(pid, address, out, size)) return true;
    ScopedPtrace attach(pid);
    if (attach.attached() && read_via_memfd(pid, address, out, size)) return true;
    LOGD("read failed pid=%d addr=%llx size=%zu errno=%d", pid,
         static_cast<unsigned long long>(address), size, errno);
    return false;
}

bool write_bytes(int pid, uintptr_t address, const void* in, size_t size) {
    if (!in || size == 0) return false;
    if (write_via_vm(pid, address, in, size)) return true;
    if (write_via_memfd(pid, address, in, size)) return true;
    ScopedPtrace attach(pid);
    if (attach.attached() && write_via_memfd(pid, address, in, size)) return true;
    LOGD("write failed pid=%d addr=%llx size=%zu errno=%d", pid,
         static_cast<unsigned long long>(address), size, errno);
    return false;
}

std::vector<MemoryRegion> read_maps(int pid) {
    std::vector<MemoryRegion> regions;
    char path[64];
    std::snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE* fp = fopen(path, "re");
    if (!fp) return regions;

    char line[2048];
    while (fgets(line, sizeof(line), fp)) {
        unsigned long long start = 0, end = 0;
        char perms[16] = {};
        unsigned long long offset = 0, inode = 0;
        char dev[32] = {};
        char name[1024] = {};
        int fields = std::sscanf(line, "%llx-%llx %15s %llx %31s %llu %1023s",
                                 &start, &end, perms, &offset, dev, &inode, name);
        if (fields < 3) continue;
        regions.push_back({static_cast<uintptr_t>(start),
                           static_cast<uintptr_t>(end),
                           perms,
                           fields >= 7 ? std::string(name) : std::string()});
    }
    fclose(fp);
    return regions;
}

uintptr_t module_base(int pid, const std::string& module_name) {
    for (const auto& region : read_maps(pid)) {
        if (region.path.size() >= module_name.size() &&
            region.path.compare(region.path.size() - module_name.size(),
                                module_name.size(), module_name) == 0) {
            return region.start;
        }
    }
    return 0;
}

uintptr_t module_end(int pid, const std::string& module_name) {
    uintptr_t end = 0;
    for (const auto& region : read_maps(pid)) {
        if (region.path.size() >= module_name.size() &&
            region.path.compare(region.path.size() - module_name.size(),
                                module_name.size(), module_name) == 0) {
            end = std::max(end, region.end);
        }
    }
    return end;
}

bool parse_hex(const std::string& text, std::vector<uint8_t>& out) {
    out.clear();
    size_t i = 0;
    while (i < text.size()) {
        if (text[i] == ' ' || text[i] == '\t' || text[i] == '\n' || text[i] == '\r') {
            ++i;
            continue;
        }
        int hi = hex_nibble(text[i]);
        if (hi < 0 || i + 1 >= text.size()) return false;
        int lo = hex_nibble(text[i + 1]);
        if (lo < 0) return false;
        out.push_back(static_cast<uint8_t>((hi << 4) | lo));
        i += 2;
    }
    return !out.empty();
}

namespace {

struct Pattern {
    std::vector<uint8_t> bytes;
    std::vector<bool> wildcard;
};

bool parse_pattern(const std::string& text, Pattern& out) {
    out.bytes.clear();
    out.wildcard.clear();
    size_t i = 0;
    while (i < text.size()) {
        if (std::isspace(static_cast<unsigned char>(text[i]))) {
            ++i;
            continue;
        }
        if (text[i] == '?') {
            out.bytes.push_back(0);
            out.wildcard.push_back(true);
            if (i + 1 < text.size() && text[i + 1] == '?') i += 2;
            else ++i;
            continue;
        }
        int hi = hex_nibble(text[i]);
        if (hi < 0 || i + 2 >= text.size()) return false;
        int lo = hex_nibble(text[i + 1]);
        if (lo < 0) return false;
        out.bytes.push_back(static_cast<uint8_t>((hi << 4) | lo));
        out.wildcard.push_back(false);
        i += 2;
        if (i < text.size() && !std::isspace(static_cast<unsigned char>(text[i])) &&
            text[i] != '?') return false;
    }
    return !out.bytes.empty();
}

bool matches_at(const std::vector<uint8_t>& chunk, size_t offset, const Pattern& pat) {
    if (offset + pat.bytes.size() > chunk.size()) return false;
    for (size_t k = 0; k < pat.bytes.size(); ++k) {
        if (!pat.wildcard[k] && chunk[offset + k] != pat.bytes[k]) return false;
    }
    return true;
}

} // namespace

std::vector<uintptr_t> scan_aob(int pid, uintptr_t start, uintptr_t end,
                                const std::string& pattern_text, size_t limit) {
    std::vector<uintptr_t> hits;
    Pattern pat;
    if (!parse_pattern(pattern_text, pat) || start >= end) return hits;

    constexpr size_t kChunk = 1 << 20;
    const size_t overlap = std::max<size_t>(64, pat.bytes.size());
    std::vector<uint8_t> chunk;

    for (uintptr_t cursor = start; cursor < end && hits.size() < limit; ) {
        size_t want = static_cast<size_t>(std::min<uintptr_t>(kChunk, end - cursor));
        chunk.resize(want);
        size_t step = want > overlap ? want - overlap : want;
        bool last_chunk = (cursor + want >= end);
        size_t report_until = last_chunk ? want : step;
        if (!read_bytes(pid, cursor, chunk.data(), want)) {
            cursor += want;
            continue;
        }
        for (size_t i = 0; i < report_until &&
                          i + pat.bytes.size() <= chunk.size() &&
                          hits.size() < limit; ++i) {
            if (matches_at(chunk, i, pat)) {
                hits.push_back(cursor + i);
            }
        }
        cursor += step;
    }
    return hits;
}

} // namespace nyx
