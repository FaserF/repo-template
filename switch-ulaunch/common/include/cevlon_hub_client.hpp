#pragma once

#include "cevlon_config.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace cevlon::hub {

struct PairingSession {
    bool ok = false;
    std::string token;
    std::string user_code;
    std::string verify_url;
    std::string qr_png_base64;
};

struct PairingPollResult {
    std::string status = "error";
    std::string access_token;
    std::string hub_url;
};

struct MediaEntry {
    std::string id;
    std::string title;
    std::string subtitle;
    std::string source;  // "jellyfin", "youtube", "music"
    std::string stream_url;
};

// Pure helpers (unit-tested on host without libcurl)
std::vector<std::uint8_t> decode_base64(const std::string& input);
std::string url_encode_simple(const std::string& raw);
PairingSession parse_pairing_start_json(const std::string& json_body);
std::string parse_jellyfin_playback_json(const std::string& json_body);
std::string parse_youtube_playback_json(const std::string& json_body);
std::string parse_resolve_audio_json(const std::string& json_body);
std::vector<MediaEntry> parse_media_list_json(const std::string& json_body, const std::string& source);

// Network calls against Cevlon Hub
PairingSession start_tv_pairing(const std::string& hub_url, const std::string& device_name);
PairingPollResult poll_tv_pairing(const std::string& hub_url, const std::string& token);
bool fetch_switch_bootstrap(cevlon::config::CevlonConfig& cfg);
bool register_switch_device(
    const cevlon::config::CevlonConfig& cfg,
    const std::string& app_version,
    bool ulaunch_active
);

std::vector<MediaEntry> fetch_jellyfin_continue_watching(const cevlon::config::CevlonConfig& cfg);
std::vector<MediaEntry> search_jellyfin(const cevlon::config::CevlonConfig& cfg, const std::string& query);
std::string fetch_jellyfin_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& item_id);

std::vector<MediaEntry> search_youtube(const cevlon::config::CevlonConfig& cfg, const std::string& query);
std::string resolve_youtube_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& video_id);

std::vector<MediaEntry> fetch_music_library(const cevlon::config::CevlonConfig& cfg);
std::vector<MediaEntry> fetch_music_radio(const cevlon::config::CevlonConfig& cfg);
std::string resolve_music_stream_url(
    const cevlon::config::CevlonConfig& cfg,
    const MediaEntry& entry,
    bool low_overhead_proxy
);

}  // namespace cevlon::hub
