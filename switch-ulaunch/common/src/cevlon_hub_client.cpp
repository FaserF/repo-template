#include "cevlon_hub_client.hpp"
#include "cevlon_mini_json.hpp"

#include <curl/curl.h>

#include <sstream>

namespace cevlon::hub {

namespace {

std::size_t write_cb(void* contents, std::size_t size, std::size_t nmemb, void* userp) {
    auto* buf = static_cast<std::string*>(userp);
    buf->append(static_cast<const char*>(contents), size * nmemb);
    return size * nmemb;
}

std::string trim_slash(const std::string& url) {
    std::string out = url;
    while (!out.empty() && out.back() == '/') out.pop_back();
    return out;
}

std::string url_encode(CURL* curl, const std::string& raw) {
    if (!curl) return raw;
    char* enc = curl_easy_escape(curl, raw.c_str(), static_cast<int>(raw.size()));
    if (!enc) return raw;
    std::string out(enc);
    curl_free(enc);
    return out;
}

bool http_request(
    const std::string& url,
    const std::string& token,
    const std::string* post_json,
    std::string& out_body,
    long* out_code = nullptr
) {
    CURL* curl = curl_easy_init();
    if (!curl) return false;
    struct curl_slist* headers = nullptr;
    headers = curl_slist_append(headers, "Accept: application/json");
    if (!token.empty()) {
        std::string auth = "Authorization: Bearer " + token;
        headers = curl_slist_append(headers, auth.c_str());
    }
    if (post_json) {
        headers = curl_slist_append(headers, "Content-Type: application/json");
        curl_easy_setopt(curl, CURLOPT_POST, 1L);
        curl_easy_setopt(curl, CURLOPT_POSTFIELDS, post_json->c_str());
    }
    out_body.clear();
    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, write_cb);
    curl_easy_setopt(curl, CURLOPT_WRITEDATA, &out_body);
    curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT, 5L);
    curl_easy_setopt(curl, CURLOPT_TIMEOUT, 12L);
    CURLcode rc = curl_easy_perform(curl);
    long code = 0;
    curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &code);
    if (out_code) *out_code = code;
    curl_slist_free_all(headers);
    curl_easy_cleanup(curl);
    return rc == CURLE_OK && code >= 200 && code < 300;
}

std::vector<MediaEntry> parse_simple_media_list(const std::string& json_body, const std::string& source) {
    std::vector<MediaEntry> items;
    std::size_t pos = 0;
    while ((pos = json_body.find('{', pos)) != std::string::npos) {
        int depth = 0;
        std::size_t end = pos;
        bool in_str = false;
        bool esc = false;
        for (; end < json_body.size(); ++end) {
            char ch = json_body[end];
            if (in_str) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') in_str = false;
            } else {
                if (ch == '"') in_str = true;
                else if (ch == '{') ++depth;
                else if (ch == '}') {
                    --depth;
                    if (depth == 0) { ++end; break; }
                }
            }
        }
        if (depth != 0) break;
        std::string slice = json_body.substr(pos, end - pos);
        std::map<std::string, std::string> strings, raws;
        cevlon::json::MiniParser parser(slice);
        if (parser.parse_flat_object(strings, raws)) {
            MediaEntry entry;
            entry.id = strings.count("id") ? strings["id"] : strings["video_id"];
            if (entry.id.empty()) entry.id = strings["item_id"];
            entry.title = strings.count("title") ? strings["title"] : strings["name"];
            entry.subtitle = strings.count("subtitle") ? strings["subtitle"] : strings["artist"];
            entry.stream_url = strings.count("stream_url") ? strings["stream_url"] : strings["url"];
            entry.source = source;
            if (!entry.id.empty() && !entry.title.empty()) {
                items.push_back(std::move(entry));
            }
        }
        pos = end;
        if (items.size() >= 40) break;
    }
    return items;
}

}  // namespace

PairingSession start_tv_pairing(const std::string& hub_url, const std::string& device_name) {
    PairingSession res;
    if (hub_url.empty()) return res;
    std::string body = "{\"had_local_remote\":false,\"device_name\":" + cevlon::json::quote(device_name) + "}";
    std::string resp;
    if (!http_request(trim_slash(hub_url) + "/api/v1/auth/tv/pair/start", "", &body, resp)) return res;
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return res;
    res.token = strings["token"];
    res.user_code = strings["user_code"];
    res.verify_url = strings["verify_url"];
    res.ok = !res.token.empty();
    return res;
}

PairingPollResult poll_tv_pairing(const std::string& hub_url, const std::string& token) {
    PairingPollResult res;
    if (hub_url.empty() || token.empty()) return res;
    CURL* curl = curl_easy_init();
    std::string enc = url_encode(curl, token);
    if (curl) curl_easy_cleanup(curl);
    std::string resp;
    if (!http_request(trim_slash(hub_url) + "/api/v1/auth/tv/pair/poll?token=" + enc, "", nullptr, resp)) return res;
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return res;
    res.status = strings["status"];
    res.access_token = strings["access_token"];
    res.hub_url = strings["hub_url"];
    return res;
}

bool fetch_switch_bootstrap(cevlon::config::CevlonConfig& cfg) {
    if (cfg.hub_url.empty() || cfg.device_token.empty()) return false;
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/switch/bootstrap", cfg.device_token, nullptr, resp)) {
        return false;
    }
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return false;
    if (auto it = raws.find("mqtt"); it != raws.end()) {
        std::map<std::string, std::string> mstr, mraw;
        cevlon::json::MiniParser mp(it->second);
        if (mp.parse_flat_object(mstr, mraw)) {
            if (!mstr["host"].empty()) cfg.mqtt_host = mstr["host"];
            if (auto pit = mraw.find("port"); pit != mraw.end()) {
                long long port = cevlon::json::MiniParser::parse_int(pit->second, cfg.mqtt_port);
                if (port >= 1 && port <= 65535) cfg.mqtt_port = static_cast<std::uint16_t>(port);
            }
            if (!mstr["topic_prefix"].empty()) {
                cfg.mqtt_topic_prefix = cevlon::config::normalize_prefix(mstr["topic_prefix"]);
            }
        }
    }
    return true;
}

std::vector<MediaEntry> fetch_jellyfin_continue_watching(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/cinema/continue-watching", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_simple_media_list(resp, "jellyfin");
}

std::vector<MediaEntry> fetch_jellyfin_libraries(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/cinema/libraries", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_simple_media_list(resp, "jellyfin");
}

std::string fetch_jellyfin_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& item_id) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/cinema/playback/" + item_id, cfg.device_token, nullptr, resp)) {
        return "";
    }
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return "";
    return strings.count("stream_url") ? strings["stream_url"] : strings["url"];
}

std::vector<MediaEntry> search_youtube(const cevlon::config::CevlonConfig& cfg, const std::string& query) {
    CURL* curl = curl_easy_init();
    std::string enc = url_encode(curl, query);
    if (curl) curl_easy_cleanup(curl);
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/video/resolve?q=" + enc, cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_simple_media_list(resp, "youtube");
}

std::string resolve_youtube_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& video_id) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/video/playback/" + video_id, cfg.device_token, nullptr, resp)) {
        return "";
    }
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return "";
    return strings.count("stream_url") ? strings["stream_url"] : strings["url"];
}

std::vector<MediaEntry> fetch_music_playlists(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/music/smart-playlists", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_simple_media_list(resp, "music");
}

std::vector<MediaEntry> fetch_music_radio(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/music/radio-tuner", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_simple_media_list(resp, "music");
}

std::string resolve_music_stream_url(
    const cevlon::config::CevlonConfig& cfg,
    const std::string& track_id,
    bool low_overhead_proxy
) {
    if (low_overhead_proxy) {
        return trim_slash(cfg.hub_url) + "/api/v1/switch/audio-stream?track_id=" + track_id;
    }
    std::string body = "{\"track_id\":" + cevlon::json::quote(track_id) + "}";
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/resolve/audio", cfg.device_token, &body, resp)) {
        return "";
    }
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return "";
    return strings.count("stream_url") ? strings["stream_url"] : strings["url"];
}

}  // namespace cevlon::hub
