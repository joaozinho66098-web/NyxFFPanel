#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace nyx {

struct EspTarget {
    float screen_x = 0.0f;
    float screen_y = 0.0f;
    float width = 0.0f;
    float height = 0.0f;
    float health = 0.0f;
    float distance = 0.0f;
};

struct Config {
    std::string module = "libil2cpp.so";
    uintptr_t entity_list = 0;
    uintptr_t entity_count = 0;
    bool entity_pointer_array = true;
    size_t entity_stride = 0;
    uintptr_t entity_pos = 0;
    uintptr_t entity_health = 0;
    uintptr_t entity_team = 0;
    uintptr_t entity_alive = 0;
    uintptr_t view_matrix = 0;
    uint32_t local_team = 0;
    struct PatchSpec {
        std::string feature;
        uintptr_t rva = 0;
        std::vector<uint8_t> bytes;
        std::vector<bool> wildcard;
    };
    std::vector<PatchSpec> patches;
};

bool load_config(const std::string& text);
const Config& config();

bool set_feature(const std::string& feature, bool enabled);
bool feature_enabled(const std::string& feature);
void set_fov(int fov);
int fov();
void set_matrix_address(uintptr_t absolute_address);
uintptr_t matrix_address();

bool apply_patch(const std::string& key, uintptr_t address,
                 const std::vector<uint8_t>& replacement,
                 const std::vector<bool>& wildcard = {});
bool restore_patch(const std::string& key);
void restore_all_patches();
size_t active_patch_count();

// Reads the configured entity list and projects world positions through the
// view matrix into overlay screen coordinates.
std::vector<EspTarget> collect_esp_targets(int screen_width, int screen_height);
bool find_aim_target(int screen_width, int screen_height, float& out_x, float& out_y);

void start_guard_thread(int pid);
void stop_guard_thread();
std::string engine_status();

} // namespace nyx
