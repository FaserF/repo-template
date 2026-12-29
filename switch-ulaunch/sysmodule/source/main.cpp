#include "cevlon_config.hpp"
#include "cevlon_mini_json.hpp"
#include "cevlon_mqtt_proto.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#include <arpa/inet.h>
#include <netdb.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <new>
#include <string>
#include <vector>

#ifdef __SWITCH__
#include <switch.h>

extern "C" {
    u32 __nx_applet_type = AppletType_None;
    u32 __nx_fs_num_sessions = 1;
    #define INNER_HEAP_SIZE 0x180000
    void __libnx_initheap(void) {
        static char inner_heap[INNER_HEAP_SIZE];
        extern char* fake_heap_start;
        extern char* fake_heap_end;
        fake_heap_start = inner_heap;
        fake_heap_end = inner_heap + INNER_HEAP_SIZE;
    }
    void __appInit(void) {
        smInitialize();
        fsInitialize();
        fsdevMountSdmc();
        static const SocketInitConfig sock_cfg = {
            .tcp_tx_buf_size = 0x4000,
            .tcp_rx_buf_size = 0x4000,
            .tcp_tx_buf_max_size = 0x8000,
            .tcp_rx_buf_max_size = 0x8000,
            .udp_tx_buf_size = 0x1000,
            .udp_rx_buf_size = 0x1000,
            .sb_efficiency = 1,
            .num_bsd_sessions = 2,
            .bsd_service_type = BsdServiceType_User,
        };
        socketInitialize(&sock_cfg);
        psmInitialize();
        apmInitialize();
        tsInitialize();
        pmdmntInitialize();
        nsInitialize();
        hidInitialize();
        lblInitialize();
        spsmInitialize();
    }
    void __appExit(void) {
        spsmExit();
        lblExit();
        hidExit();
        nsExit();
        pmdmntExit();
        tsExit();
        apmExit();
        psmExit();
        socketExit();
        fsdevUnmountAll();
        fsExit();
        smExit();
    }
}
#endif

namespace {

constexpr const char* kConfigPath = "sdmc:/config/cevlon/config.json";
constexpr const char* kNotifyPath = "sdmc:/config/cevlon/hud_notify.json";
constexpr const char* kAudioCmdPath = "sdmc:/config/cevlon/audio_cmd.json";
constexpr const char* kAudioStatePath = "sdmc:/config/cevlon/audio_state.json";
constexpr const char* kAppVersion = "1.0.0";

void read_audio_telemetry(cevlon::mqtt::TelemetrySnapshot& snap) {
    std::ifstream ifs(kAudioStatePath, std::ios::binary);
    if (!ifs.is_open()) return;
    std::string body((std::istreambuf_iterator<char>(ifs)), std::istreambuf_iterator<char>());
    std::map<std::string, std::string> strings, raws;
    if (!cevlon::json::MiniParser(body).parse_flat_object(strings, raws)) return;
    snap.bg_music_active = cevlon::json::MiniParser::parse_bool(raws["playing"], false)
        && !cevlon::json::MiniParser::parse_bool(raws["paused"], false);
    if (!strings["title"].empty()) snap.bg_music_title = strings["title"];
    if (raws.count("volume")) {
        snap.volume = static_cast<int>(cevlon::json::MiniParser::parse_int(raws["volume"], snap.volume));
    }
}

void write_atomic_json(const char* target, const std::string& json) {
    std::error_code ec;
    std::filesystem::create_directories(std::filesystem::path(target).parent_path(), ec);
    const std::string tmp = std::string(target) + ".tmp";
    std::ofstream ofs(tmp, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return;
    ofs.write(json.data(), static_cast<std::streamsize>(json.size()));
    ofs.flush();
    ofs.close();
    std::remove(target);
    std::rename(tmp.c_str(), target);
}

int connect_tcp(const std::string& host, std::uint16_t port) {
    if (host.empty()) return -1;
    struct addrinfo hints{};
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    struct addrinfo* res = nullptr;
    const std::string port_s = std::to_string(port);
    if (getaddrinfo(host.c_str(), port_s.c_str(), &hints, &res) != 0 || !res) return -1;
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd < 0) { freeaddrinfo(res); return -1; }
    struct timeval tv{2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    if (connect(fd, res->ai_addr, res->ai_addrlen) != 0) {
        close(fd);
        fd = -1;
    }
    freeaddrinfo(res);
    return fd;
}

bool send_all(int fd, const std::vector<std::uint8_t>& data) {
    std::size_t off = 0;
    while (off < data.size()) {
        ssize_t n = send(fd, data.data() + off, data.size() - off, 0);
        if (n <= 0) return false;
        off += static_cast<std::size_t>(n);
    }
    return true;
}

cevlon::mqtt::TelemetrySnapshot sample_telemetry(const cevlon::config::CevlonConfig& cfg) {
    cevlon::mqtt::TelemetrySnapshot snap;
    snap.ulaunch_active = cevlon::ctl::is_ulaunch_active("sdmc:");
#ifdef __SWITCH__
    u32 charge = 0;
    if (R_SUCCEEDED(psmGetBatteryChargePercentage(&charge))) snap.battery_percent = static_cast<int>(charge);
    PsmChargerType charger = PsmChargerType_Unconnected;
    if (R_SUCCEEDED(psmGetChargerType(&charger))) snap.battery_charging = (charger != PsmChargerType_Unconnected);
    ApmPerformanceMode pmode = ApmPerformanceMode_Invalid;
    if (R_SUCCEEDED(apmGetPerformanceMode(&pmode))) snap.docked = (pmode == ApmPerformanceMode_Boost);
    s32 temp_c = 0;
    if (R_SUCCEEDED(tsGetTemperature(TsLocation_Internal, &temp_c))) snap.temperature_c = static_cast<double>(temp_c);
    float br = 1.0f;
    if (R_SUCCEEDED(lblGetCurrentBrightnessSetting(&br))) snap.screen_brightness = static_cast<int>(br * 100.0f);
    LblBacklightSwitchStatus bl_status = LblBacklightSwitchStatus_Enabled;
    if (R_SUCCEEDED(lblGetBacklightSwitchStatus(&bl_status))) {
        snap.screen_on = (bl_status == LblBacklightSwitchStatus_Enabled || bl_status == LblBacklightSwitchStatus_Enabling);
    }

    u64 pid = 0;
    u64 tid = 0;
    if (R_SUCCEEDED(pmdmntGetApplicationProcessId(&pid)) && pid != 0) {
        if (R_SUCCEEDED(pmdmntGetProgramId(&tid, pid)) && tid != 0) {
            snap.game_running = true;
            char hex[20];
            std::snprintf(hex, sizeof(hex), "%016lX", static_cast<unsigned long>(tid));
            snap.current_game_id = hex;
            static u64 s_last_tid = 0;
            static std::string s_last_title;
            if (tid != s_last_tid) {
                s_last_tid = tid;
                s_last_title = hex;
                auto* ctrl = new (std::nothrow) NsApplicationControlData();
                if (ctrl) {
                    u64 actual = 0;
                    if (R_SUCCEEDED(nsGetApplicationControlData(NsApplicationControlSource_Storage, tid, ctrl, sizeof(*ctrl), &actual))) {
                        NacpLanguageEntry* entry = nullptr;
                        if (R_SUCCEEDED(nacpGetLanguageEntry(&ctrl->nacp, &entry)) && entry && entry->name[0]) {
                            s_last_title = entry->name;
                        }
                    }
                    delete ctrl;
                }
            }
            snap.current_game_title = s_last_title;
        }
    }
    int players = 0;
    for (int i = 0; i < 8; ++i) {
        if (hidGetNpadStyleSet(static_cast<HidNpadIdType>(HidNpadIdType_No1 + i)) != 0) ++players;
    }
    snap.player_count = players;
#endif
    read_audio_telemetry(snap);
    (void)cfg;
    return snap;
}

void execute_command(const cevlon::mqtt::MqttCommand& cmd, const cevlon::config::CevlonConfig& cfg) {
    using cevlon::mqtt::CommandKind;
    if (cmd.kind == CommandKind::Notify) {
        std::string body = "{\"title\":" + cevlon::json::quote(cmd.title)
            + ",\"message\":" + cevlon::json::quote(cmd.message) + "}\n";
        write_atomic_json(kNotifyPath, body);
    } else if (cmd.kind == CommandKind::MediaCommand) {
        std::string body = "{\"action\":" + cevlon::json::quote(cmd.action)
            + ",\"url\":" + cevlon::json::quote(cmd.media_url)
            + ",\"title\":" + cevlon::json::quote(cmd.title)
            + ",\"volume\":" + std::to_string(cmd.int_value) + "}\n";
        write_atomic_json(kAudioCmdPath, body);
    } else if (cmd.kind == CommandKind::ScreenToggle) {
#ifdef __SWITCH__
        if (cmd.bool_value) lblSwitchBacklightOn(0);
        else lblSwitchBacklightOff(0);
#endif
    } else if (cmd.kind == CommandKind::BrightnessSet) {
#ifdef __SWITCH__
        lblSetCurrentBrightnessSetting(static_cast<float>(cmd.int_value) / 100.0f);
#endif
    } else if (cmd.kind == CommandKind::PowerAction || cmd.kind == CommandKind::ButtonPress) {
        const std::string& act = cmd.action;
        if (act == "toggle_ulaunch") {
            const bool next = !cevlon::ctl::is_ulaunch_active("sdmc:");
            cevlon::ctl::set_ulaunch_enabled("sdmc:", next);
        }
#ifdef __SWITCH__
        else if (act == "sleep") serviceDispatch(spsmGetServiceSession(), 0);
        else if (act == "reboot") spsmShutdown(true);
        else if (act == "shutdown") spsmShutdown(false);
        else if (act == "close_game") {
            u64 pid = 0;
            if (R_SUCCEEDED(pmdmntGetApplicationProcessId(&pid)) && pid != 0) {
                pmshellTerminateProcess(pid);
            }
        }
#endif
    }
    (void)cfg;
}

}  // namespace

int main(int argc, char** argv) {
    (void)argc;
    (void)argv;
    cevlon::config::CevlonConfig cfg;
    while (true) {
        cevlon::config::load_config(kConfigPath, cfg);
        if (cfg.mqtt_host.empty()) {
            sleep(10);
            continue;
        }
        int fd = connect_tcp(cfg.mqtt_host, cfg.mqtt_port);
        if (fd < 0) {
            sleep(8);
            continue;
        }
        const std::string base = cevlon::mqtt::base_topic(cfg.mqtt_topic_prefix, cfg.device_id);
        const std::string avail = cevlon::mqtt::availability_topic(cfg.mqtt_topic_prefix, cfg.device_id);
        const std::string client_id = "cevlon-switch-" + cevlon::config::sanitize_device_id(cfg.device_id);

        auto conn = cevlon::mqtt::encode_connect(client_id, cfg.mqtt_user, cfg.mqtt_password, avail, "offline", 60, true);
        std::uint8_t rx[2048]{};
        if (!send_all(fd, conn) || recv(fd, rx, 4, 0) < 4 || !cevlon::mqtt::decode_connack_ok(rx, 4)) {
            close(fd);
            sleep(8);
            continue;
        }

        send_all(fd, cevlon::mqtt::encode_publish(avail, "online", 1, true, 1));
        send_all(fd, cevlon::mqtt::encode_publish(
            cevlon::mqtt::discovery_topic(cfg.mqtt_topic_prefix, cfg.device_id),
            cevlon::mqtt::build_discovery_payload(cfg, kAppVersion),
            1, true, 2
        ));
        send_all(fd, cevlon::mqtt::encode_subscribe(3, {
            base + "/notify/command",
            base + "/power/command",
            base + "/screen/command",
            base + "/brightness/set",
            base + "/media_player/command",
            base + "/remote/command",
            base + "/button/+/press",
        }, 1));

        std::string last_telemetry;
        int tick = 0;
        while (true) {
            ssize_t n = recv(fd, rx, sizeof(rx), 0);
            if (n > 0) {
                auto pub = cevlon::mqtt::decode_publish_packet(rx, static_cast<std::size_t>(n));
                if (pub.ok) {
                    if (pub.qos == 1) send_all(fd, cevlon::mqtt::encode_puback(pub.packet_id));
                    execute_command(cevlon::mqtt::parse_command_topic(base, pub.topic, pub.payload), cfg);
                }
            }
            if (++tick % 5 == 0) {
                const std::string tel = cevlon::mqtt::build_telemetry_payload(sample_telemetry(cfg));
                if (tel != last_telemetry) {
                    if (!send_all(fd, cevlon::mqtt::encode_publish(
                            cevlon::mqtt::telemetry_topic(cfg.mqtt_topic_prefix, cfg.device_id), tel, 0, true))) {
                        break;
                    }
                    last_telemetry = tel;
                }
            }
            if (tick % 15 == 0) {
                if (!send_all(fd, cevlon::mqtt::encode_pingreq())) break;
            }
            usleep(1000000);
        }
        close(fd);
        sleep(5);
    }
    return 0;
}
