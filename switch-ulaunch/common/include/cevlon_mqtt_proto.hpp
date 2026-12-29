#pragma once

#include "cevlon_config.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace cevlon::mqtt {

struct TelemetrySnapshot {
    int battery_percent = 0;
    bool battery_charging = false;
    bool docked = false;
    double temperature_c = 0.0;
    bool screen_on = true;
    int screen_brightness = 100;
    int volume = 50;
    int player_count = 0;
    bool game_running = false;
    std::string current_game_id;
    std::string current_game_title;
    bool ulaunch_active = false;
    bool bg_music_active = false;
    std::string bg_music_title;
};

enum class CommandKind {
    Unknown,
    Notify,
    PowerAction,
    ScreenToggle,
    BrightnessSet,
    MediaCommand,
    RemoteKey,
    ButtonPress,
};

struct MqttCommand {
    CommandKind kind = CommandKind::Unknown;
    std::string raw_topic;
    std::string raw_payload;
    std::string action;
    std::string title;
    std::string message;
    std::string media_url;
    int int_value = 0;
    bool bool_value = false;
};

struct ParsedPublish {
    bool ok = false;
    std::uint8_t qos = 0;
    bool retain = false;
    std::uint16_t packet_id = 0;
    std::string topic;
    std::string payload;
    std::size_t bytes_consumed = 0;
};

std::string base_topic(const std::string& prefix, const std::string& device_id);
std::string availability_topic(const std::string& prefix, const std::string& device_id);
std::string discovery_topic(const std::string& prefix, const std::string& device_id);
std::string telemetry_topic(const std::string& prefix, const std::string& device_id);

std::string build_discovery_payload(const cevlon::config::CevlonConfig& cfg, const std::string& app_version);
std::string build_telemetry_payload(const TelemetrySnapshot& snap);

MqttCommand parse_command_topic(
    const std::string& base,
    const std::string& topic,
    const std::string& payload
);

// Self-contained MQTT 3.1.1 packet builders & decoder (zero external deps).
std::vector<std::uint8_t> encode_connect(
    const std::string& client_id,
    const std::string& username,
    const std::string& password,
    const std::string& will_topic,
    const std::string& will_message,
    std::uint16_t keepalive_sec = 60,
    bool will_retain = true
);
std::vector<std::uint8_t> encode_publish(
    const std::string& topic,
    const std::string& payload,
    std::uint8_t qos = 0,
    bool retain = false,
    std::uint16_t packet_id = 0
);
std::vector<std::uint8_t> encode_puback(std::uint16_t packet_id);
std::vector<std::uint8_t> encode_subscribe(
    std::uint16_t packet_id,
    const std::vector<std::string>& topics,
    std::uint8_t qos = 1
);
std::vector<std::uint8_t> encode_pingreq();
std::vector<std::uint8_t> encode_disconnect();

ParsedPublish decode_publish_packet(const std::uint8_t* data, std::size_t len);
bool decode_connack_ok(const std::uint8_t* data, std::size_t len);

}  // namespace cevlon::mqtt
