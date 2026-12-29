#pragma once

#include "cevlon_config.hpp"

#include <string>
#include <vector>

namespace cevlon::hub {

struct PairingSession {
    bool ok = false;
    std::string token;
    std::string user_code;
    std::string verify_url;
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

PairingSession start_tv_pairing(const std::string& hub_url, const std::string& device_name);
PairingPollResult poll_tv_pairing(const std::string& hub_url, const std::string& token);
bool fetch_switch_bootstrap(cevlon::config::CevlonConfig& cfg);

std::vector<MediaEntry> fetch_jellyfin_continue_watching(const cevlon::config::CevlonConfig& cfg);
std::vector<MediaEntry> fetch_jellyfin_libraries(const cevlon::config::CevlonConfig& cfg);
std::string fetch_jellyfin_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& item_id);

std::vector<MediaEntry> search_youtube(const cevlon::config::CevlonConfig& cfg, const std::string& query);
std::string resolve_youtube_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& video_id);

std::vector<MediaEntry> fetch_music_playlists(const cevlon::config::CevlonConfig& cfg);
std::vector<MediaEntry> fetch_music_radio(const cevlon::config::CevlonConfig& cfg);
std::string resolve_music_stream_url(
    const cevlon::config::CevlonConfig& cfg,
    const std::string& track_id,
    bool low_overhead_proxy
);

}  // namespace cevlon::hub
