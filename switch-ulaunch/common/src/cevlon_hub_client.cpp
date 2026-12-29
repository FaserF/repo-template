#include "cevlon_hub_client.hpp"
#include "cevlon_mini_json.hpp"

#ifndef CEVLON_HUB_PARSER_ONLY
#include <curl/curl.h>
#endif

#include <cctype>
#include <cstdio>

namespace cevlon::hub {

namespace {

std::string trim_slash(const std::string& url) {
    std::string out = url;
    while (!out.empty() && out.back() == '/') out.pop_back();
    return out;
}

int b64_val(unsigned char c) {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '+') return 62;
    if (c == '/') return 63;
    return -1;
}

#ifndef CEVLON_HUB_PARSER_ONLY
std::size_t write_cb(void* contents, std::size_t size, std::size_t nmemb, void* userp) {
    auto* buf = static_cast<std::string*>(userp);
    buf->append(static_cast<const char*>(contents), size * nmemb);
    return size * nmemb;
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
#endif

}  // namespace

std::vector<std::uint8_t> decode_base64(const std::string& input) {
    std::vector<std::uint8_t> out;
    out.reserve((input.size() * 3) / 4);
    int val = 0;
    int bits = -8;
    for (unsigned char c : input) {
        if (c == '=') break;
        if (std::isspace(c)) continue;
        int d = b64_val(c);
        if (d < 0) return {};
        val = (val << 6) + d;
        bits += 6;
        if (bits >= 0) {
            out.push_back(static_cast<std::uint8_t>((val >> bits) & 0xFF));
            bits -= 8;
        }
    }
    return out;
}

std::string url_encode_simple(const std::string& raw) {
    static const char kHex[] = "0123456789ABCDEF";
    std::string out;
    out.reserve(raw.size() * 2);
    for (unsigned char c : raw) {
        if (std::isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') {
            out.push_back(static_cast<char>(c));
        } else {
            out.push_back('%');
            out.push_back(kHex[(c >> 4) & 0xF]);
            out.push_back(kHex[c & 0xF]);
        }
    }
    return out;
}

PairingSession parse_pairing_start_json(const std::string& json_body) {
    PairingSession res;
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(json_body);
    if (!p.parse_flat_object(strings, raws)) return res;
    res.token = strings["token"];
    res.user_code = strings["user_code"];
    res.verify_url = !strings["approve_url"].empty() ? strings["approve_url"] : strings["verify_url"];
    res.qr_png_base64 = strings["qr_png_base64"];
    res.ok = !res.token.empty();
    return res;
}

std::string parse_jellyfin_playback_json(const std::string& json_body) {
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(json_body);
    if (!p.parse_flat_object(strings, raws)) return "";
    for (const char* key : {"direct_stream_url", "hls_url", "stream_url", "url"}) {
        if (auto it = strings.find(key); it != strings.end() && !it->second.empty()) {
            return it->second;
        }
    }
    return "";
}

std::string parse_youtube_playback_json(const std::string& json_body) {
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(json_body);
    if (!p.parse_flat_object(strings, raws)) return "";
    for (const char* key : {"stream_url", "proxy_stream_url", "hls_url", "hls_manifest_url", "url"}) {
        if (auto it = strings.find(key); it != strings.end() && !it->second.empty()) {
            return it->second;
        }
    }
    return "";
}

std::string parse_resolve_audio_json(const std::string& json_body) {
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(json_body);
    if (!p.parse_flat_object(strings, raws)) return "";
    if (auto it = raws.find("result"); it != raws.end()) {
        std::map<std::string, std::string> rstr, rraw;
        cevlon::json::MiniParser rp(it->second);
        if (rp.parse_flat_object(rstr, rraw)) {
            if (!rstr["url"].empty()) return rstr["url"];
            if (!rstr["stream_url"].empty()) return rstr["stream_url"];
        }
    }
    if (!strings["stream_url"].empty()) return strings["stream_url"];
    return strings["url"];
}

std::vector<MediaEntry> parse_media_list_json(const std::string& json_body, const std::string& source) {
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
            entry.id = !strings["id"].empty() ? strings["id"] : strings["video_id"];
            if (entry.id.empty()) entry.id = strings["item_id"];
            if (entry.id.empty()) entry.id = strings["canonical_key"];
            entry.title = !strings["title"].empty() ? strings["title"] : strings["name"];
            entry.subtitle = !strings["subtitle"].empty() ? strings["subtitle"] : strings["artist"];
            entry.stream_url = !strings["stream_url"].empty() ? strings["stream_url"] : strings["url"];
            if (entry.stream_url.empty()) entry.stream_url = strings["best_url"];
            entry.source = source;
            if (!entry.title.empty() && (!entry.id.empty() || !entry.stream_url.empty())) {
                if (entry.id.empty()) entry.id = entry.title;
                items.push_back(std::move(entry));
                pos = end;
            } else {
                // Wrapper object (e.g. {"items":[...]} or {"tracks":[...]}); descend inside.
                ++pos;
            }
        } else {
            ++pos;
        }
        if (items.size() >= 40) break;
    }
    return items;
}

#ifndef CEVLON_HUB_PARSER_ONLY

PairingSession start_tv_pairing(const std::string& hub_url, const std::string& device_name) {
    if (hub_url.empty()) return {};
    std::string body = "{\"had_local_remote\":false,\"device_name\":" + cevlon::json::quote(device_name) + "}";
    std::string resp;
    if (!http_request(trim_slash(hub_url) + "/api/v1/auth/tv/pair/start", "", &body, resp)) return {};
    return parse_pairing_start_json(resp);
}

PairingPollResult poll_tv_pairing(const std::string& hub_url, const std::string& token) {
    PairingPollResult res;
    if (hub_url.empty() || token.empty()) return res;
    std::string resp;
    if (!http_request(trim_slash(hub_url) + "/api/v1/auth/tv/pair/poll?token=" + url_encode_simple(token), "", nullptr, resp)) {
        return res;
    }
    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser p(resp);
    if (!p.parse_flat_object(strings, raws)) return res;
    res.status = strings["status"];
    res.access_token = !strings["access_token"].empty() ? strings["access_token"] : strings["device_token"];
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

bool register_switch_device(
    const cevlon::config::CevlonConfig& cfg,
    const std::string& app_version,
    bool ulaunch_active
) {
    if (cfg.hub_url.empty() || cfg.device_token.empty()) return false;
    std::string body = "{"
        "\"device_id\":" + cevlon::json::quote(cevlon::config::sanitize_device_id(cfg.device_id)) + ","
        "\"device_name\":" + cevlon::json::quote(cfg.device_name) + ","
        "\"app_version\":" + cevlon::json::quote(app_version) + ","
        "\"ulaunch_active\":" + (ulaunch_active ? "true" : "false") + ","
        "\"capabilities\":[\"ha_mqtt\",\"bg_music\",\"jellyfin\",\"youtube\",\"libtesla_hud\"]"
        "}";
    std::string resp;
    return http_request(trim_slash(cfg.hub_url) + "/api/v1/switch/register", cfg.device_token, &body, resp);
}

std::vector<MediaEntry> fetch_jellyfin_continue_watching(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/cinema/continue-watching", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_media_list_json(resp, "jellyfin");
}

std::vector<MediaEntry> search_jellyfin(const cevlon::config::CevlonConfig& cfg, const std::string& query) {
    if (query.empty()) return fetch_jellyfin_continue_watching(cfg);
    std::string resp;
    if (!http_request(
            trim_slash(cfg.hub_url) + "/api/v1/cinema/search?q=" + url_encode_simple(query) + "&limit=24",
            cfg.device_token,
            nullptr,
            resp)) {
        return {};
    }
    return parse_media_list_json(resp, "jellyfin");
}

std::string fetch_jellyfin_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& item_id) {
    std::string resp;
    if (!http_request(
            trim_slash(cfg.hub_url) + "/api/v1/cinema/playback/" + url_encode_simple(item_id),
            cfg.device_token,
            nullptr,
            resp)) {
        return "";
    }
    return parse_jellyfin_playback_json(resp);
}

std::vector<MediaEntry> search_youtube(const cevlon::config::CevlonConfig& cfg, const std::string& query) {
    std::string resp;
    if (!http_request(
            trim_slash(cfg.hub_url) + "/api/v1/video/search?q=" + url_encode_simple(query) + "&limit=24",
            cfg.device_token,
            nullptr,
            resp)) {
        return {};
    }
    return parse_media_list_json(resp, "youtube");
}

std::string resolve_youtube_playback_url(const cevlon::config::CevlonConfig& cfg, const std::string& video_id) {
    std::string resp;
    if (!http_request(
            trim_slash(cfg.hub_url) + "/api/v1/video/playback/" + url_encode_simple(video_id) + "?max_height=1080",
            cfg.device_token,
            nullptr,
            resp)) {
        return "";
    }
    return parse_youtube_playback_json(resp);
}

std::vector<MediaEntry> fetch_music_library(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/library", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_media_list_json(resp, "music");
}

std::vector<MediaEntry> fetch_music_radio(const cevlon::config::CevlonConfig& cfg) {
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/music/radio-tuner?limit=20", cfg.device_token, nullptr, resp)) {
        return {};
    }
    return parse_media_list_json(resp, "music");
}

std::string resolve_music_stream_url(
    const cevlon::config::CevlonConfig& cfg,
    const MediaEntry& entry,
    bool low_overhead_proxy
) {
    if (low_overhead_proxy) {
        if (!entry.stream_url.empty()) {
            return trim_slash(cfg.hub_url) + "/api/v1/switch/audio-stream?url="
                + url_encode_simple(entry.stream_url) + "&fmt=pcm";
        }
        return trim_slash(cfg.hub_url) + "/api/v1/switch/audio-stream?track_id="
            + url_encode_simple(entry.id) + "&fmt=pcm";
    }
    std::string body = "{"
        "\"id\":" + cevlon::json::quote(entry.id) + ","
        "\"track_id\":" + cevlon::json::quote(entry.id) + ","
        "\"title\":" + cevlon::json::quote(entry.title) + ","
        "\"artist\":" + cevlon::json::quote(entry.subtitle) +
        "}";
    std::string resp;
    if (!http_request(trim_slash(cfg.hub_url) + "/api/v1/resolve/audio", cfg.device_token, &body, resp)) {
        return entry.stream_url;
    }
    std::string resolved = parse_resolve_audio_json(resp);
    return !resolved.empty() ? resolved : entry.stream_url;
}

#endif

}  // namespace cevlon::hub
