#include "cevlon_config.hpp"
#include "cevlon_hub_client.hpp"
#include "cevlon_mqtt_proto.hpp"
#include "cevlon_theme_tokens.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#include <cassert>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace fs = std::filesystem;

static void touch(const fs::path& p, const std::string& content = "bin") {
    fs::create_directories(p.parent_path());
    std::ofstream ofs(p, std::ios::binary | std::ios::trunc);
    ofs << content;
}

static void test_config_roundtrip(const fs::path& tmp) {
    cevlon::config::CevlonConfig cfg;
    cfg.hub_url = "http://192.0.2.10:8198";
    cfg.device_token = "tok_test_123";
    cfg.device_id = "My Switch OLED";
    cfg.device_name = "Living Room Switch";
    cfg.mqtt_host = "192.0.2.20";
    cfg.mqtt_port = 1884;
    cfg.mqtt_topic_prefix = "/cevlon/device/";
    cfg.ulaunch_enabled = true;
    cfg.bg_music_enabled = false;

    const fs::path cfg_path = tmp / "config.json";
    assert(cevlon::config::save_config_atomic(cfg_path.string(), cfg));

    cevlon::config::CevlonConfig loaded;
    assert(cevlon::config::load_config(cfg_path.string(), loaded));
    assert(loaded.hub_url == cfg.hub_url);
    assert(loaded.device_token == cfg.device_token);
    assert(loaded.device_id == "my_switch_oled");
    assert(loaded.mqtt_host == "192.0.2.20");
    assert(loaded.mqtt_port == 1884);
    assert(loaded.mqtt_topic_prefix == "cevlon/device");
    assert(loaded.ulaunch_enabled == true);
    assert(loaded.bg_music_enabled == false);
}

static void test_mqtt_proto() {
    using namespace cevlon::mqtt;
    cevlon::config::CevlonConfig cfg;
    cfg.device_id = "switch_main";
    cfg.device_name = "Switch Main";
    cfg.mqtt_topic_prefix = "cevlon/device";

    const std::string base = base_topic(cfg.mqtt_topic_prefix, cfg.device_id);
    assert(base == "cevlon/device/switch_main");
    assert(availability_topic(cfg.mqtt_topic_prefix, cfg.device_id) == "cevlon/device/switch_main/availability");
    assert(discovery_topic(cfg.mqtt_topic_prefix, cfg.device_id) == "cevlon/device/switch_main/discovery");

    const std::string disc = build_discovery_payload(cfg, "1.0.0");
    assert(disc.find("\"device_class\":\"nintendo_switch\"") != std::string::npos);
    assert(disc.find("\"ulaunch_toggle\"") != std::string::npos);

    TelemetrySnapshot snap;
    snap.battery_percent = 82;
    snap.docked = true;
    snap.temperature_c = 41.5;
    snap.game_running = true;
    snap.current_game_title = "Mario Kart 8";
    const std::string tel = build_telemetry_payload(snap);
    assert(tel.find("\"battery_percent\":82") != std::string::npos);
    assert(tel.find("\"docked\":true") != std::string::npos);
    assert(tel.find("\"current_game_title\":\"Mario Kart 8\"") != std::string::npos);

    auto conn = encode_connect("cevlon-sw", "u", "p", base + "/availability", "offline", 60, true);
    assert(conn.size() > 10 && conn[0] == 0x10);
    const std::uint8_t connack_ok[] = {0x20, 0x02, 0x00, 0x00};
    assert(decode_connack_ok(connack_ok, 4));

    auto pub = encode_publish(base + "/notify/command", "{\"title\":\"Hi\",\"message\":\"Yo\"}", 1, false, 42);
    auto decoded = decode_publish_packet(pub.data(), pub.size());
    assert(decoded.ok && decoded.qos == 1 && decoded.packet_id == 42);
    assert(decoded.topic == base + "/notify/command");

    auto cmd_n = parse_command_topic(base, decoded.topic, decoded.payload);
    assert(cmd_n.kind == CommandKind::Notify && cmd_n.title == "Hi" && cmd_n.message == "Yo");

    auto cmd_p = parse_command_topic(base, base + "/power/command", "{\"action\":\"toggle_ulaunch\"}");
    assert(cmd_p.kind == CommandKind::PowerAction && cmd_p.action == "toggle_ulaunch");

    auto cmd_s = parse_command_topic(base, base + "/screen/command", "OFF");
    assert(cmd_s.kind == CommandKind::ScreenToggle && !cmd_s.bool_value);

    auto cmd_b = parse_command_topic(base, base + "/brightness/set", "65");
    assert(cmd_b.kind == CommandKind::BrightnessSet && cmd_b.int_value == 65);

    auto cmd_m = parse_command_topic(base, base + "/media_player/command", "{\"action\":\"play\",\"url\":\"http://192.0.2.10:8198/s\"}");
    assert(cmd_m.kind == CommandKind::MediaCommand && cmd_m.action == "play");

    auto sub = encode_subscribe(7, {base + "/notify/command"}, 1);
    assert(sub[0] == 0x82);
}

static void test_ulaunch_and_sysmodules(const fs::path& tmp) {
    const fs::path sd = tmp / "sd";
    const fs::path stage = tmp / "stage";
    touch(sd / "atmosphere/contents/0100000000001000/exefs.nsp.disabled");
    touch(sd / "atmosphere/contents/00FF000053484101/flags/boot2.flag");
    touch(stage / "atmosphere/contents/00FF000043455601/exefs.nsp");
    touch(stage / "atmosphere/contents/00FF000043455602/exefs.nsp");
    touch(stage / "switch/.overlays/cevlon-hud.ovl");

    assert(!cevlon::ctl::is_ulaunch_active(sd.string()));
    assert(cevlon::ctl::set_ulaunch_enabled(sd.string(), true));
    assert(cevlon::ctl::is_ulaunch_active(sd.string()));
    assert(fs::is_regular_file(sd / "ulaunch/settings.json"));
    assert(cevlon::ctl::set_ulaunch_enabled(sd.string(), false));
    assert(!cevlon::ctl::is_ulaunch_active(sd.string()));

    auto res = cevlon::ctl::install_cevlon_sysmodules(sd.string(), stage.string());
    assert(res.ok && res.legacy_disabled);
    assert(fs::is_regular_file(sd / "atmosphere/contents/00FF000043455601/flags/boot2.flag"));
    assert(fs::is_regular_file(sd / "atmosphere/contents/00FF000043455602/flags/boot2.flag"));
    assert(fs::is_regular_file(sd / "switch/.overlays/cevlon-hud.ovl"));
    assert(!fs::exists(sd / "atmosphere/contents/00FF000053484101/flags/boot2.flag"));
    assert(fs::is_regular_file(sd / "atmosphere/contents/00FF000053484101/flags/boot2.flag.disabled"));
}

static void test_hub_parsers_and_base64() {
    auto b64 = cevlon::hub::decode_base64("Q2V2bG9u");
    assert(std::string(b64.begin(), b64.end()) == "Cevlon");
    assert(cevlon::hub::url_encode_simple("hello world/1") == "hello%20world%2F1");

    auto pair = cevlon::hub::parse_pairing_start_json(
        R"({"token":"t123","user_code":"ABCD-EF","approve_url":"http://192.0.2.10:8198/?tv_pair=t123","qr_png_base64":"Q2V2bG9u"})"
    );
    assert(pair.ok && pair.token == "t123" && pair.user_code == "ABCD-EF");
    assert(pair.verify_url == "http://192.0.2.10:8198/?tv_pair=t123");
    assert(pair.qr_png_base64 == "Q2V2bG9u");

    auto jf_url = cevlon::hub::parse_jellyfin_playback_json(
        R"({"configured":true,"direct_stream_url":"http://192.0.2.10:8096/Videos/abc/stream","hls_url":"http://192.0.2.10:8096/Videos/abc/master.m3u8"})"
    );
    assert(jf_url == "http://192.0.2.10:8096/Videos/abc/stream");

    auto yt_url = cevlon::hub::parse_youtube_playback_json(
        R"({"resolved":true,"stream_url":"https://example.com/v.mp4","proxy_stream_url":"/api/v1/video/proxy"})"
    );
    assert(yt_url == "https://example.com/v.mp4");

    auto audio_url = cevlon::hub::parse_resolve_audio_json(
        R"({"extension_id":"waterfall","result":{"url":"https://example.com/track.flac","codec":"flac"}})"
    );
    assert(audio_url == "https://example.com/track.flac");

    auto list = cevlon::hub::parse_media_list_json(
        R"({"items":[{"id":"42","title":"Sample Track","artist":"Artist A","stream_url":"https://example.com/a.mp3"}]})",
        "music"
    );
    assert(list.size() == 1 && list[0].id == "42" && list[0].stream_url == "https://example.com/a.mp3");
}

int main() {
    const fs::path tmp = fs::temp_directory_path() / "cevlon_switch_host_tests";
    fs::remove_all(tmp);
    fs::create_directories(tmp);

    test_config_roundtrip(tmp);
    test_mqtt_proto();
    test_ulaunch_and_sysmodules(tmp);
    test_hub_parsers_and_base64();

    assert(cevlon::theme::kBackground.r == 0x0A && cevlon::theme::kDesignWidth == 1280);

    fs::remove_all(tmp);
    std::cout << "ALL HOST C++17 TESTS PASSED" << std::endl;
    return 0;
}
