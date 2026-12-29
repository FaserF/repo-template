#include "cevlon_mqtt_proto.hpp"
#include "cevlon_mini_json.hpp"

#include <algorithm>
#include <cctype>
#include <iomanip>
#include <sstream>

namespace cevlon::mqtt {

namespace {

void append_u16(std::vector<std::uint8_t>& buf, std::uint16_t v) {
    buf.push_back(static_cast<std::uint8_t>((v >> 8) & 0xFF));
    buf.push_back(static_cast<std::uint8_t>(v & 0xFF));
}

void append_str(std::vector<std::uint8_t>& buf, const std::string& s) {
    const std::uint16_t n = static_cast<std::uint16_t>(std::min<std::size_t>(s.size(), 65535));
    append_u16(buf, n);
    buf.insert(buf.end(), s.begin(), s.begin() + n);
}

void append_remaining_length(std::vector<std::uint8_t>& buf, std::size_t len) {
    do {
        std::uint8_t encoded = static_cast<std::uint8_t>(len % 128);
        len /= 128;
        if (len > 0) encoded |= 0x80;
        buf.push_back(encoded);
    } while (len > 0);
}

bool decode_remaining_length(const std::uint8_t* data, std::size_t len, std::size_t& out_val, std::size_t& out_hdr) {
    std::size_t multiplier = 1;
    std::size_t value = 0;
    std::size_t idx = 1;
    while (idx < len && idx <= 4) {
        std::uint8_t b = data[idx++];
        value += static_cast<std::size_t>(b & 0x7F) * multiplier;
        if ((b & 0x80) == 0) {
            out_val = value;
            out_hdr = idx;
            return true;
        }
        multiplier *= 128;
    }
    return false;
}

std::string to_lower_copy(const std::string& s) {
    std::string out = s;
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return out;
}

std::string to_upper_copy(const std::string& s) {
    std::string out = s;
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::toupper(c));
    });
    return out;
}

}  // namespace

std::string base_topic(const std::string& prefix, const std::string& device_id) {
    return cevlon::config::normalize_prefix(prefix) + "/" + cevlon::config::sanitize_device_id(device_id);
}

std::string availability_topic(const std::string& prefix, const std::string& device_id) {
    return base_topic(prefix, device_id) + "/availability";
}

std::string discovery_topic(const std::string& prefix, const std::string& device_id) {
    return base_topic(prefix, device_id) + "/discovery";
}

std::string telemetry_topic(const std::string& prefix, const std::string& device_id) {
    return base_topic(prefix, device_id) + "/telemetry";
}

std::string build_discovery_payload(const cevlon::config::CevlonConfig& cfg, const std::string& app_version) {
    using cevlon::json::quote;
    std::ostringstream oss;
    oss << "{"
        << "\"device_id\":" << quote(cevlon::config::sanitize_device_id(cfg.device_id)) << ","
        << "\"device_name\":" << quote(cfg.device_name) << ","
        << "\"device_class\":\"nintendo_switch\","
        << "\"manufacturer\":\"Nintendo / FaserF\","
        << "\"model\":\"Switch CFW (Horizon OS)\","
        << "\"sw_version\":" << quote(app_version) << ","
        << "\"mqtt_topic_prefix\":" << quote(cevlon::config::normalize_prefix(cfg.mqtt_topic_prefix)) << ","
        << "\"capabilities\":[\"nintendo_switch\",\"mqtt_telemetry\",\"in_game_overlay\",\"bg_music\",\"ulaunch_toggle\"]"
        << "}";
    return oss.str();
}

std::string build_telemetry_payload(const TelemetrySnapshot& snap) {
    using cevlon::json::quote;
    std::ostringstream oss;
    oss << std::fixed << std::setprecision(1)
        << "{"
        << "\"battery_percent\":" << std::clamp(snap.battery_percent, 0, 100) << ","
        << "\"battery_charging\":" << (snap.battery_charging ? "true" : "false") << ","
        << "\"docked\":" << (snap.docked ? "true" : "false") << ","
        << "\"temperature_c\":" << snap.temperature_c << ","
        << "\"screen_on\":" << (snap.screen_on ? "true" : "false") << ","
        << "\"screen_brightness\":" << std::clamp(snap.screen_brightness, 0, 100) << ","
        << "\"volume\":" << std::clamp(snap.volume, 0, 100) << ","
        << "\"player_count\":" << std::max(0, snap.player_count) << ","
        << "\"game_running\":" << (snap.game_running ? "true" : "false") << ","
        << "\"current_game_id\":" << quote(snap.current_game_id) << ","
        << "\"current_game_title\":" << quote(snap.current_game_title) << ","
        << "\"ulaunch_active\":" << (snap.ulaunch_active ? "true" : "false") << ","
        << "\"bg_music_active\":" << (snap.bg_music_active ? "true" : "false") << ","
        << "\"bg_music_title\":" << quote(snap.bg_music_title)
        << "}";
    return oss.str();
}

MqttCommand parse_command_topic(
    const std::string& base,
    const std::string& topic,
    const std::string& payload
) {
    MqttCommand cmd;
    cmd.raw_topic = topic;
    cmd.raw_payload = payload;
    const std::string prefix = base + "/";
    if (topic.rfind(prefix, 0) != 0) return cmd;
    const std::string sub = topic.substr(prefix.size());

    std::map<std::string, std::string> strings;
    std::map<std::string, std::string> raws;
    cevlon::json::MiniParser parser(payload);
    const bool is_json = parser.parse_flat_object(strings, raws);

    if (sub == "notify/command") {
        cmd.kind = CommandKind::Notify;
        if (is_json) {
            cmd.title = strings["title"];
            cmd.message = strings["message"];
        } else {
            cmd.title = "Home Assistant";
            cmd.message = payload;
        }
    } else if (sub == "power/command") {
        cmd.kind = CommandKind::PowerAction;
        cmd.action = to_lower_copy(is_json ? strings["action"] : payload);
    } else if (sub == "screen/command") {
        cmd.kind = CommandKind::ScreenToggle;
        const std::string state = to_upper_copy(is_json ? strings["state"] : payload);
        cmd.bool_value = (state == "ON" || state == "TRUE" || state == "1");
    } else if (sub == "brightness/set") {
        cmd.kind = CommandKind::BrightnessSet;
        const std::string raw_val = is_json ? raws["value"] : payload;
        cmd.int_value = static_cast<int>(std::clamp<long long>(
            cevlon::json::MiniParser::parse_int(raw_val, 100), 0, 100
        ));
    } else if (sub == "media_player/command") {
        cmd.kind = CommandKind::MediaCommand;
        if (is_json) {
            cmd.action = to_lower_copy(strings["action"]);
            cmd.media_url = strings["media_id"];
            if (cmd.media_url.empty()) cmd.media_url = strings["url"];
            if (auto it = raws.find("volume"); it != raws.end()) {
                cmd.int_value = static_cast<int>(cevlon::json::MiniParser::parse_int(it->second, 50));
            }
        } else {
            cmd.action = to_lower_copy(payload);
        }
    } else if (sub == "remote/command") {
        cmd.kind = CommandKind::RemoteKey;
        cmd.action = to_upper_copy(is_json ? strings["command"] : payload);
    } else if (sub.rfind("button/", 0) == 0 && sub.size() > 13 && sub.substr(sub.size() - 6) == "/press") {
        cmd.kind = CommandKind::ButtonPress;
        cmd.action = to_lower_copy(sub.substr(7, sub.size() - 13));
    }
    return cmd;
}

std::vector<std::uint8_t> encode_connect(
    const std::string& client_id,
    const std::string& username,
    const std::string& password,
    const std::string& will_topic,
    const std::string& will_message,
    std::uint16_t keepalive_sec,
    bool will_retain
) {
    std::vector<std::uint8_t> body;
    append_str(body, "MQTT");
    body.push_back(4);  // MQTT 3.1.1

    std::uint8_t flags = 0x02;  // Clean session
    if (!will_topic.empty()) {
        flags |= 0x04;  // Will flag
        flags |= 0x08;  // Will QoS 1
        if (will_retain) flags |= 0x20;
    }
    if (!username.empty()) flags |= 0x80;
    if (!password.empty()) flags |= 0x40;
    body.push_back(flags);
    append_u16(body, keepalive_sec);

    append_str(body, client_id);
    if (!will_topic.empty()) {
        append_str(body, will_topic);
        append_str(body, will_message);
    }
    if (!username.empty()) append_str(body, username);
    if (!password.empty()) append_str(body, password);

    std::vector<std::uint8_t> pkt;
    pkt.push_back(0x10);
    append_remaining_length(pkt, body.size());
    pkt.insert(pkt.end(), body.begin(), body.end());
    return pkt;
}

std::vector<std::uint8_t> encode_publish(
    const std::string& topic,
    const std::string& payload,
    std::uint8_t qos,
    bool retain,
    std::uint16_t packet_id
) {
    std::vector<std::uint8_t> body;
    append_str(body, topic);
    if (qos > 0) append_u16(body, packet_id);
    body.insert(body.end(), payload.begin(), payload.end());

    std::uint8_t header = 0x30;
    if (qos == 1) header |= 0x02;
    else if (qos == 2) header |= 0x04;
    if (retain) header |= 0x01;

    std::vector<std::uint8_t> pkt;
    pkt.push_back(header);
    append_remaining_length(pkt, body.size());
    pkt.insert(pkt.end(), body.begin(), body.end());
    return pkt;
}

std::vector<std::uint8_t> encode_puback(std::uint16_t packet_id) {
    return {0x40, 0x02, static_cast<std::uint8_t>(packet_id >> 8), static_cast<std::uint8_t>(packet_id & 0xFF)};
}

std::vector<std::uint8_t> encode_subscribe(
    std::uint16_t packet_id,
    const std::vector<std::string>& topics,
    std::uint8_t qos
) {
    std::vector<std::uint8_t> body;
    append_u16(body, packet_id);
    for (const auto& t : topics) {
        append_str(body, t);
        body.push_back(qos);
    }
    std::vector<std::uint8_t> pkt;
    pkt.push_back(0x82);
    append_remaining_length(pkt, body.size());
    pkt.insert(pkt.end(), body.begin(), body.end());
    return pkt;
}

std::vector<std::uint8_t> encode_pingreq() { return {0xC0, 0x00}; }
std::vector<std::uint8_t> encode_disconnect() { return {0xE0, 0x00}; }

ParsedPublish decode_publish_packet(const std::uint8_t* data, std::size_t len) {
    ParsedPublish res;
    if (!data || len < 4) return res;
    if ((data[0] & 0xF0) != 0x30) return res;
    std::size_t rem_len = 0;
    std::size_t hdr_len = 0;
    if (!decode_remaining_length(data, len, rem_len, hdr_len)) return res;
    if (hdr_len + rem_len > len) return res;

    res.qos = static_cast<std::uint8_t>((data[0] >> 1) & 0x03);
    res.retain = (data[0] & 0x01) != 0;
    std::size_t pos = hdr_len;
    if (pos + 2 > hdr_len + rem_len) return res;
    const std::uint16_t topic_len = static_cast<std::uint16_t>((data[pos] << 8) | data[pos + 1]);
    pos += 2;
    if (pos + topic_len > hdr_len + rem_len) return res;
    res.topic.assign(reinterpret_cast<const char*>(data + pos), topic_len);
    pos += topic_len;

    if (res.qos > 0) {
        if (pos + 2 > hdr_len + rem_len) return res;
        res.packet_id = static_cast<std::uint16_t>((data[pos] << 8) | data[pos + 1]);
        pos += 2;
    }
    res.payload.assign(reinterpret_cast<const char*>(data + pos), (hdr_len + rem_len) - pos);
    res.bytes_consumed = hdr_len + rem_len;
    res.ok = true;
    return res;
}

bool decode_connack_ok(const std::uint8_t* data, std::size_t len) {
    return data && len >= 4 && data[0] == 0x20 && data[1] == 0x02 && data[3] == 0x00;
}

}  // namespace cevlon::mqtt
