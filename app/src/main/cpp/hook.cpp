#include "hook.h"
#include "memory.h"

#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <mutex>
#include <sstream>
#include <thread>
#include <unordered_map>

#define LOG_TAG "NyxFFHook"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

namespace nyx {
namespace {

struct Patch {
    uintptr_t address = 0;
    std::vector<uint8_t> original;
    std::vector<uint8_t> replacement;
    std::vector<bool> wildcard;
    bool active = false;
};

std::mutex g_mutex;
Config g_config;
std::unordered_map<std::string, Patch> g_patches;
std::unordered_map<std::string, bool> g_features;
std::atomic<int> g_fov{90};
std::atomic<uintptr_t> g_matrix_address{0};
std::atomic<int> g_guard_pid{0};
std::atomic<bool> g_guard_running{false};
std::thread g_guard_thread;

uintptr_t rva_to_absolute(uintptr_t rva) {
    int pid = target_pid();
    if (pid <= 0) return 0;
    uintptr_t base = module_base(pid, g_config.module);
    return base ? base + rva : 0;
}

bool parse_hex_bytes(const std::string& text, std::vector<uint8_t>& bytes,
                     std::vector<bool>& wildcard) {
    bytes.clear();
    wildcard.clear();
    std::istringstream iss(text);
    std::string token;
    while (iss >> token) {
        if (token == "?" || token == "??") {
            bytes.push_back(0);
            wildcard.push_back(true);
            continue;
        }
        if (token.size() != 2) return false;
        auto nibble = [](char c) -> int {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return c - 'a' + 10;
            if (c >= 'A' && c <= 'F') return c - 'A' + 10;
            return -1;
        };
        int hi = nibble(token[0]);
        int lo = nibble(token[1]);
        if (hi < 0 || lo < 0) return false;
        bytes.push_back(static_cast<uint8_t>((hi << 4) | lo));
        wildcard.push_back(false);
    }
    return !bytes.empty();
}

uint64_t parse_address(const std::string& value) {
    return std::strtoull(value.c_str(), nullptr, 0);
}

bool read_vec3(int pid, uintptr_t address, float out[3]) {
    return read_bytes(pid, address, out, sizeof(float) * 3);
}

bool project_world(int pid, const float world[3], const float m[16],
                    int width, int height, float& sx, float& sy, float& depth) {
    // Column-major 4x4 view-projection matrix (Unity IL2CPP convention).
    float cx = m[0] * world[0] + m[4] * world[1] + m[8] * world[2] + m[12];
    float cy = m[1] * world[0] + m[5] * world[1] + m[9] * world[2] + m[13];
    float cz = m[2] * world[0] + m[6] * world[1] + m[10] * world[2] + m[14];
    float cw = m[3] * world[0] + m[7] * world[1] + m[11] * world[2] + m[15];
    if (cw <= 0.001f || cz < -1.0f || cz > 1.0f) return false;
    float ndc_x = cx / cw;
    float ndc_y = cy / cw;
    sx = (ndc_x * 0.5f + 0.5f) * static_cast<float>(width);
    sy = (0.5f - ndc_y * 0.5f) * static_cast<float>(height);
    depth = cw;
    return sx >= 0.0f && sx <= static_cast<float>(width) &&
           sy >= 0.0f && sy <= static_cast<float>(height);
}

std::vector<EspTarget> collect_locked(int screen_width, int screen_height) {
    std::vector<EspTarget> result;
    int pid = target_pid();
    std::lock_guard<std::mutex> lock(g_mutex);
    if (pid <= 0 || !g_config.entity_count || !g_config.entity_list ||
        !g_config.entity_pos || !g_config.entity_stride || !g_config.view_matrix) {
        return result;
    }

    int32_t count = 0;
    if (!read_value(pid, rva_to_absolute(g_config.entity_count), count) ||
        count <= 0 || count > 128) {
        return result;
    }

    uintptr_t list_addr = rva_to_absolute(g_config.entity_list);
    uintptr_t matrix_addr = g_matrix_address.load() ? g_matrix_address.load()
                                                    : rva_to_absolute(g_config.view_matrix);
    if (!list_addr || !matrix_addr) return result;

    float m[16];
    if (!read_bytes(pid, matrix_addr, m, sizeof(m))) return result;

    uintptr_t list_start = 0;
    if (!read_value(pid, list_addr, list_start)) return result;

    std::vector<uint8_t> entity_buffer(g_config.entity_stride);
    for (int32_t i = 0; i < count; ++i) {
        uintptr_t entity = 0;
        if (g_config.entity_pointer_array) {
            if (!read_value(pid, list_start + static_cast<size_t>(i) * sizeof(uintptr_t),
                            entity) || !entity) continue;
        } else {
            entity = list_start + static_cast<size_t>(i) * g_config.entity_stride;
        }

        uintptr_t pos_addr = entity + g_config.entity_pos;
        float world[3];
        if (!read_vec3(pid, pos_addr, world)) continue;
        if (world[0] == 0.0f && world[1] == 0.0f && world[2] == 0.0f) continue;

        if (g_config.entity_team) {
            uint32_t team = 0;
            if (read_value(pid, entity + g_config.entity_team, team) &&
                team == g_config.local_team) continue;
        }
        if (g_config.entity_alive) {
            uint8_t alive = 0;
            if (read_value(pid, entity + g_config.entity_alive, alive) && !alive) continue;
        }

        float sx = 0, sy = 0, depth = 0;
        if (!project_world(pid, world, m, screen_width, screen_height, sx, sy, depth)) continue;

        EspTarget target;
        target.screen_x = sx;
        target.screen_y = sy;
        target.distance = depth;
        float box_h = std::clamp(1100.0f / std::max(depth, 1.0f), 12.0f, 140.0f);
        target.height = box_h;
        target.width = box_h * 0.45f;
        if (g_config.entity_health) {
            read_value(pid, entity + g_config.entity_health, target.health);
        }
        result.push_back(target);
    }
    return result;
}

void guard_loop(int pid) {
    while (g_guard_running.load() && pid_alive(pid)) {
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            for (auto& [name, patch] : g_patches) {
                if (!patch.active || !pid_alive(pid)) continue;
                std::vector<uint8_t> current(patch.replacement.size());
                if (!read_bytes(pid, patch.address, current.data(), current.size())) continue;
                bool drifted = false;
                for (size_t i = 0; i < current.size(); ++i) {
                    if (!patch.wildcard[i] && current[i] != patch.replacement[i]) {
                        drifted = true;
                        break;
                    }
                }
                if (drifted) {
                    write_bytes(pid, patch.address, patch.replacement.data(),
                                patch.replacement.size());
                }
            }
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(150));
    }
    g_guard_running = false;
}

} // namespace

bool load_config(const std::string& text) {
    restore_all_patches();
    std::lock_guard<std::mutex> lock(g_mutex);
    Config next;
    std::istringstream iss(text);
    std::string line;
    while (std::getline(iss, line)) {
        if (line.empty() || line[0] == '#' || line[0] == ';') continue;
        size_t eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string key = line.substr(0, eq);
        std::string value = line.substr(eq + 1);
        while (!key.empty() && (key.back() == ' ' || key.back() == '\r')) key.pop_back();
        while (!value.empty() && (value.front() == ' ' || value.front() == '\r')) value.erase(value.begin());
        while (!value.empty() && (value.back() == ' ' || value.back() == '\r')) value.pop_back();

        if (key == "module") next.module = value;
        else if (key == "entity.list") next.entity_list = static_cast<uintptr_t>(parse_address(value));
        else if (key == "entity.count") next.entity_count = static_cast<uintptr_t>(parse_address(value));
        else if (key == "entity.pointer_array") next.entity_pointer_array = (value == "1" || value == "true");
        else if (key == "entity.stride") next.entity_stride = static_cast<size_t>(parse_address(value));
        else if (key == "entity.pos") next.entity_pos = static_cast<uintptr_t>(parse_address(value));
        else if (key == "entity.health") next.entity_health = static_cast<uintptr_t>(parse_address(value));
        else if (key == "entity.team") next.entity_team = static_cast<uintptr_t>(parse_address(value));
        else if (key == "entity.alive") next.entity_alive = static_cast<uintptr_t>(parse_address(value));
        else if (key == "view.matrix") next.view_matrix = static_cast<uintptr_t>(parse_address(value));
        else if (key == "local.team") next.local_team = static_cast<uint32_t>(parse_address(value));
        else if (key.rfind("patch.", 0) == 0) {
            size_t colon = value.find(':');
            if (colon == std::string::npos) continue;
            Config::PatchSpec spec;
            spec.rva = static_cast<uintptr_t>(parse_address(value.substr(0, colon)));
            if (!parse_hex_bytes(value.substr(colon + 1), spec.bytes, spec.wildcard)) continue;
            // patch.<feature>[.<id>]=<rva>:<hex>
            size_t dot = key.find('.', 6);
            spec.feature = dot == std::string::npos ? key.substr(6) : key.substr(6, dot - 6);
            next.patches.push_back(std::move(spec));
        }
    }
    g_patches.clear();
    g_features.clear();
    g_matrix_address = 0;
    g_config = std::move(next);
    LOGD("config loaded: module=%s patches=%zu", g_config.module.c_str(), g_config.patches.size());
    return !g_config.module.empty();
}

const Config& config() { return g_config; }

bool apply_patch(const std::string& key, uintptr_t address,
                 const std::vector<uint8_t>& replacement,
                 const std::vector<bool>& wildcard) {
    int pid = target_pid();
    if (pid <= 0 || address == 0 || replacement.empty()) return false;
    std::vector<bool> mask = wildcard.size() == replacement.size()
                                 ? wildcard
                                 : std::vector<bool>(replacement.size(), false);
    std::vector<uint8_t> current(replacement.size());
    if (!read_bytes(pid, address, current.data(), current.size())) return false;
    std::vector<uint8_t> final_bytes = replacement;
    for (size_t i = 0; i < final_bytes.size(); ++i) {
        if (mask[i]) final_bytes[i] = current[i];
    }
    if (!write_bytes(pid, address, final_bytes.data(), final_bytes.size())) return false;

    std::lock_guard<std::mutex> lock(g_mutex);
    auto& patch = g_patches[key];
    if (!patch.active) patch.original = current;
    patch.address = address;
    patch.replacement = final_bytes;
    patch.wildcard.assign(final_bytes.size(), false);
    patch.active = true;
    return true;
}

bool restore_patch(const std::string& key) {
    int pid = target_pid();
    std::lock_guard<std::mutex> lock(g_mutex);
    auto it = g_patches.find(key);
    if (it == g_patches.end() || !it->second.active || pid <= 0) return false;
    bool ok = write_bytes(pid, it->second.address,
                          it->second.original.data(), it->second.original.size());
    if (ok) it->second.active = false;
    return ok;
}

void restore_all_patches() {
    int pid = target_pid();
    std::lock_guard<std::mutex> lock(g_mutex);
    for (auto& [name, patch] : g_patches) {
        if (patch.active && pid > 0) {
            write_bytes(pid, patch.address, patch.original.data(), patch.original.size());
            patch.active = false;
        }
    }
}

size_t active_patch_count() {
    std::lock_guard<std::mutex> lock(g_mutex);
    size_t n = 0;
    for (const auto& [name, patch] : g_patches) {
        if (patch.active) ++n;
    }
    return n;
}

bool set_feature(const std::string& feature, bool enabled) {
    int pid = target_pid();
    if (pid <= 0) return false;
    std::string module;
    std::vector<Config::PatchSpec> specs;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        module = g_config.module;
        for (const auto& spec : g_config.patches) {
            if (spec.feature == feature) specs.push_back(spec);
        }
        g_features[feature] = enabled;
    }
    uintptr_t base = module_base(pid, module);
    if (!base) return false;

    bool ok = !specs.empty();
    for (size_t i = 0; i < specs.size(); ++i) {
        std::string key = feature + "." + std::to_string(i);
        if (enabled) {
            ok = apply_patch(key, base + specs[i].rva, specs[i].bytes, specs[i].wildcard) && ok;
        } else {
            restore_patch(key);
        }
    }
    return ok;
}

bool feature_enabled(const std::string& feature) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto it = g_features.find(feature);
    return it != g_features.end() && it->second;
}

void set_fov(int value) { g_fov = std::clamp(value, 30, 180); }
int fov() { return g_fov.load(); }
void set_matrix_address(uintptr_t absolute_address) { g_matrix_address = absolute_address; }
uintptr_t matrix_address() { return g_matrix_address.load(); }

std::vector<EspTarget> collect_esp_targets(int screen_width, int screen_height) {
    return collect_locked(screen_width, screen_height);
}

bool find_aim_target(int screen_width, int screen_height, float& out_x, float& out_y) {
    auto targets = collect_locked(screen_width, screen_height);
    if (targets.empty()) return false;
    float cx = static_cast<float>(screen_width) * 0.5f;
    float cy = static_cast<float>(screen_height) * 0.5f;
    float radius = static_cast<float>(g_fov.load()) * 0.01f *
                   static_cast<float>(std::min(screen_width, screen_height));
    float best_score = std::numeric_limits<float>::max();
    bool found = false;
    for (const auto& t : targets) {
        float dx = t.screen_x - cx;
        float dy = t.screen_y - t.height * 0.5f - cy;
        float dist = std::hypot(dx, dy);
        if (dist > radius) continue;
        float score = dist + t.distance * 0.01f;
        if (score < best_score) {
            best_score = score;
            out_x = t.screen_x;
            out_y = t.screen_y - t.height * 0.5f;
            found = true;
        }
    }
    return found;
}

void start_guard_thread(int pid) {
    stop_guard_thread();
    g_guard_pid = pid;
    g_guard_running = true;
    g_guard_thread = std::thread(guard_loop, pid);
    g_guard_thread.detach();
}

void stop_guard_thread() {
    g_guard_running = false;
}

std::string engine_status() {
    int pid = target_pid();
    uintptr_t base = pid > 0 ? module_base(pid, g_config.module) : 0;
    std::ostringstream oss;
    oss << "pid=" << pid << " base=" << std::hex << base << std::dec
        << " patches=" << active_patch_count()
        << " esp=" << (feature_enabled("esp") ? "ON" : "OFF")
        << " aimbot=" << (feature_enabled("aimbot") ? "ON" : "OFF");
    return oss.str();
}

} // namespace nyx
