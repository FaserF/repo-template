#include "cevlon_config.hpp"
#include "cevlon_mini_json.hpp"

#include <cctype>
#include <cstdio>
#include <fstream>
#include <sstream>

namespace cevlon::config {

namespace {

bool read_all_text(const std::string& path, std::string& out) {
    std::ifstream ifs(path, std::ios::binary);
    if (!ifs.is_open()) return false;
    std::ostringstream oss;
    oss << ifs.rdbuf();
    out = oss.str();
    return true;
}

bool write_all_text(const std::string& path, const std::string& content) {
    std::ofstream ofs(path, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return false;
    ofs.write(content.data(), static_cast<std::streamsize>(content.size()));
    ofs.flush();
    return ofs.good();
}

}  // namespace

std::string normalize_prefix(const std::string& raw) {
    std::size_t start = 0;
    std::size_t end = raw.size();
    while (start < end && (raw[start] == '/' || std::isspace(static_cast<unsigned char>(raw[start])))) {
        ++start;
    }
    while (end > start && (raw[end - 1] == '/' || std::isspace(static_cast<unsigned char>(raw[end - 1])))) {
        --end;
    }
    std::string trimmed = raw.substr(start, end - start);
    return trimmed.empty() ? "cevlon/device" : trimmed;
}

std::string sanitize_device_id(const std::string& raw) {
    std::string out;
    out.reserve(raw.size());
    for (unsigned char c : raw) {
        if (std::isalnum(c) || c == '_' || c == '-') {
            out.push_back(static_cast<char>(std::tolower(c)));
        } else if (c == ' ' || c == '.') {
            out.push_back('_');
        }
    }
    return out.empty() ? "nintendo_switch" : out;
}

std::string serialize_config_json(const CevlonConfig& cfg) {
    using cevlon::json::quote;
    std::ostringstream oss;
    oss << "{\n"
        << "  \"hub_url\": " << quote(cfg.hub_url) << ",\n"
        << "  \"device_token\": " << quote(cfg.device_token) << ",\n"
        << "  \"device_id\": " << quote(sanitize_device_id(cfg.device_id)) << ",\n"
        << "  \"device_name\": " << quote(cfg.device_name) << ",\n"
        << "  \"mqtt_host\": " << quote(cfg.mqtt_host) << ",\n"
        << "  \"mqtt_port\": " << cfg.mqtt_port << ",\n"
        << "  \"mqtt_user\": " << quote(cfg.mqtt_user) << ",\n"
        << "  \"mqtt_password\": " << quote(cfg.mqtt_password) << ",\n"
        << "  \"mqtt_topic_prefix\": " << quote(normalize_prefix(cfg.mqtt_topic_prefix)) << ",\n"
        << "  \"ulaunch_enabled\": " << (cfg.ulaunch_enabled ? "true" : "false") << ",\n"
        << "  \"bg_music_enabled\": " << (cfg.bg_music_enabled ? "true" : "false") << ",\n"
        << "  \"language\": " << quote(cfg.language) << "\n"
        << "}\n";
    return oss.str();
}

bool parse_config_json(const std::string& json_text, CevlonConfig& out) {
    std::map<std::string, std::string> strings;
    std::map<std::string, std::string> raws;
    cevlon::json::MiniParser parser(json_text);
    if (!parser.parse_flat_object(strings, raws)) return false;

    if (auto it = strings.find("hub_url"); it != strings.end()) out.hub_url = it->second;
    if (auto it = strings.find("device_token"); it != strings.end()) out.device_token = it->second;
    if (auto it = strings.find("device_id"); it != strings.end()) {
        out.device_id = sanitize_device_id(it->second);
    }
    if (auto it = strings.find("device_name"); it != strings.end()) out.device_name = it->second;
    if (auto it = strings.find("mqtt_host"); it != strings.end()) out.mqtt_host = it->second;
    if (auto it = raws.find("mqtt_port"); it != raws.end()) {
        long long port = cevlon::json::MiniParser::parse_int(it->second, out.mqtt_port);
        if (port >= 1 && port <= 65535) out.mqtt_port = static_cast<std::uint16_t>(port);
    }
    if (auto it = strings.find("mqtt_user"); it != strings.end()) out.mqtt_user = it->second;
    if (auto it = strings.find("mqtt_password"); it != strings.end()) out.mqtt_password = it->second;
    if (auto it = strings.find("mqtt_topic_prefix"); it != strings.end()) {
        out.mqtt_topic_prefix = normalize_prefix(it->second);
    }
    if (auto it = raws.find("ulaunch_enabled"); it != raws.end()) {
        out.ulaunch_enabled = cevlon::json::MiniParser::parse_bool(it->second, out.ulaunch_enabled);
    }
    if (auto it = raws.find("bg_music_enabled"); it != raws.end()) {
        out.bg_music_enabled = cevlon::json::MiniParser::parse_bool(it->second, out.bg_music_enabled);
    }
    if (auto it = strings.find("language"); it != strings.end() && !it->second.empty()) {
        out.language = it->second;
    }
    return true;
}

bool load_config(const std::string& path, CevlonConfig& out) {
    std::string text;
    if (!read_all_text(path, text)) return false;
    return parse_config_json(text, out);
}

bool save_config_atomic(const std::string& path, const CevlonConfig& cfg) {
    const std::string tmp_path = path + ".tmp";
    const std::string content = serialize_config_json(cfg);
    if (!write_all_text(tmp_path, content)) return false;
    std::remove(path.c_str());
    if (std::rename(tmp_path.c_str(), path.c_str()) != 0) {
        std::remove(tmp_path.c_str());
        return false;
    }
    return true;
}

}  // namespace cevlon::config
