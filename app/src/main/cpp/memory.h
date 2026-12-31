#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace nyx {

struct MemoryRegion {
    uintptr_t start = 0;
    uintptr_t end = 0;
    std::string perms;
    std::string path;
};

void set_target_pid(int pid);
int target_pid();

bool pid_alive(int pid);
bool read_bytes(int pid, uintptr_t address, void* out, size_t size);
bool write_bytes(int pid, uintptr_t address, const void* in, size_t size);

template <typename T>
bool read_value(int pid, uintptr_t address, T& out) {
    return read_bytes(pid, address, &out, sizeof(T));
}

template <typename T>
bool write_value(int pid, uintptr_t address, const T& value) {
    return write_bytes(pid, address, &value, sizeof(T));
}

std::vector<MemoryRegion> read_maps(int pid);
uintptr_t module_base(int pid, const std::string& module_name);
uintptr_t module_end(int pid, const std::string& module_name);

// '?' is a wildcard; pattern is space-separated hex bytes, e.g. "F3 0F 11 ?? 90".
std::vector<uintptr_t> scan_aob(int pid, uintptr_t start, uintptr_t end,
                                const std::string& pattern, size_t limit = 64);

bool parse_hex(const std::string& text, std::vector<uint8_t>& out);

} // namespace nyx
