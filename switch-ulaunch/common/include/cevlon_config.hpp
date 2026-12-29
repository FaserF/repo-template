#pragma once

#include <cstdint>
#include <string>

namespace cevlon::config {

struct CevlonConfig {
    std::string hub_url;
    std::string device_token;
    std::string device_id = "nintendo_switch";
    std::string device_name = "Nintendo Switch";
    std::string mqtt_host;
    std::uint16_t mqtt_port = 1883;
    std::string mqtt_user;
    std::string mqtt_password;
    std::string mqtt_topic_prefix = "cevlon/device";
    bool ulaunch_enabled = false;
    bool bg_music_enabled = true;
    std::string language = "en_US";
};

std::string normalize_prefix(const std::string& raw);
std::string sanitize_device_id(const std::string& raw);
std::string serialize_config_json(const CevlonConfig& cfg);
bool parse_config_json(const std::string& json_text, CevlonConfig& out);

bool load_config(const std::string& path, CevlonConfig& out);
bool save_config_atomic(const std::string& path, const CevlonConfig& cfg);

}  // namespace cevlon::config
