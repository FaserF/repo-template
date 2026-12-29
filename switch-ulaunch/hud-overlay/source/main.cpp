#include "cevlon_mini_json.hpp"
#include "cevlon_theme_tokens.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#include <algorithm>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <map>
#include <sstream>
#include <string>

#ifdef __SWITCH__
#ifndef PACKED
#define PACKED __attribute__((packed))
#endif
#define TESLA_INIT_IMPL
#include <tesla.hpp>
#endif

namespace {

constexpr const char* kNotifyPath = "sdmc:/config/cevlon/hud_notify.json";
constexpr const char* kAudioCmdPath = "sdmc:/config/cevlon/audio_cmd.json";
constexpr const char* kAudioStatePath = "sdmc:/config/cevlon/audio_state.json";

std::string read_file(const char* path) {
    std::ifstream ifs(path, std::ios::binary);
    if (!ifs.is_open()) return "";
    std::ostringstream oss;
    oss << ifs.rdbuf();
    return oss.str();
}

void write_audio_cmd(const std::string& action, int volume = -1) {
    std::error_code ec;
    std::filesystem::create_directories(std::filesystem::path(kAudioCmdPath).parent_path(), ec);
    const std::string tmp = std::string(kAudioCmdPath) + ".tmp";
    std::ofstream ofs(tmp, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return;
    ofs << "{\"action\":" << cevlon::json::quote(action);
    if (volume >= 0) ofs << ",\"volume\":" << std::clamp(volume, 0, 100);
    ofs << "}\n";
    ofs.flush();
    ofs.close();
    std::remove(kAudioCmdPath);
    std::rename(tmp.c_str(), kAudioCmdPath);
}

int read_current_volume() {
    std::string raw = read_file(kAudioStatePath);
    if (raw.empty()) return 80;
    std::map<std::string, std::string> s, r;
    if (!cevlon::json::MiniParser(raw).parse_flat_object(s, r)) return 80;
    return std::clamp(static_cast<int>(cevlon::json::MiniParser::parse_int(r["volume"], 80)), 0, 100);
}

}  // namespace

#ifdef __SWITCH__

class CevlonHudGui : public tsl::Gui {
public:
    tsl::elm::Element* createUI() override {
        auto* frame = new tsl::elm::OverlayFrame("Cevlon HUD", "Switch Companion");
        auto* list = new tsl::elm::List();

        std::string notif = read_file(kNotifyPath);
        if (!notif.empty()) {
            std::map<std::string, std::string> s, r;
            if (cevlon::json::MiniParser(notif).parse_flat_object(s, r)) {
                std::string label = s["title"].empty() ? "Home Assistant" : s["title"];
                if (!s["message"].empty()) label += ": " + s["message"];
                list->addItem(new tsl::elm::ListItem(label));
            }
        }

        std::string ast = read_file(kAudioStatePath);
        std::string track_label = "Background Music: Idle";
        if (!ast.empty()) {
            std::map<std::string, std::string> s, r;
            if (cevlon::json::MiniParser(ast).parse_flat_object(s, r) && !s["title"].empty()) {
                track_label = "Music: " + s["title"] + " (" + r["volume"] + "%)";
            }
        }
        list->addItem(new tsl::elm::ListItem(track_label));

        auto* toggle_music = new tsl::elm::ListItem("Play / Pause Background Music");
        toggle_music->setClickListener([](u64 keys) {
            if (keys & HidNpadButton_A) { write_audio_cmd("pause"); return true; }
            return false;
        });
        list->addItem(toggle_music);

        auto* vol_up = new tsl::elm::ListItem("Volume +10%");
        vol_up->setClickListener([](u64 keys) {
            if (keys & HidNpadButton_A) {
                write_audio_cmd("volume", std::clamp(read_current_volume() + 10, 0, 100));
                return true;
            }
            return false;
        });
        list->addItem(vol_up);

        auto* vol_down = new tsl::elm::ListItem("Volume -10%");
        vol_down->setClickListener([](u64 keys) {
            if (keys & HidNpadButton_A) {
                write_audio_cmd("volume", std::clamp(read_current_volume() - 10, 0, 100));
                return true;
            }
            return false;
        });
        list->addItem(vol_down);

        auto* stop_music = new tsl::elm::ListItem("Stop Background Music");
        stop_music->setClickListener([](u64 keys) {
            if (keys & HidNpadButton_A) { write_audio_cmd("stop"); return true; }
            return false;
        });
        list->addItem(stop_music);

        list->addItem(new tsl::elm::ListItem("System Controls"));

        const bool ulaunch_on = cevlon::ctl::is_ulaunch_active("sdmc:");
        auto* ulaunch_item = new tsl::elm::ListItem(
            ulaunch_on ? "uLaunch Home Menu: ON" : "uLaunch Home Menu: OFF"
        );
        ulaunch_item->setClickListener([ulaunch_item](u64 keys) {
            if (keys & HidNpadButton_A) {
                const bool next = !cevlon::ctl::is_ulaunch_active("sdmc:");
                if (cevlon::ctl::set_ulaunch_enabled("sdmc:", next)) {
                    ulaunch_item->setText(next ? "uLaunch Home Menu: ON (reboot)" : "uLaunch Home Menu: OFF (reboot)");
                }
                return true;
            }
            return false;
        });
        list->addItem(ulaunch_item);

        auto* sleep_item = new tsl::elm::ListItem("Sleep Console");
        sleep_item->setClickListener([](u64 keys) {
            if (keys & HidNpadButton_A) { serviceDispatch(spsmGetServiceSession(), 0); return true; }
            return false;
        });
        list->addItem(sleep_item);

        frame->setContent(list);
        return frame;
    }
};

class CevlonHudOverlay : public tsl::Overlay {
public:
    void initServices() override { spsmInitialize(); }
    void exitServices() override { spsmExit(); }
    std::unique_ptr<tsl::Gui> loadInitialGui() override {
        return initially<CevlonHudGui>();
    }
};

int main(int argc, char** argv) {
    return tsl::loop<CevlonHudOverlay>(argc, argv);
}

#else

int main() {
    (void)cevlon::theme::kAccentU32;
    (void)read_current_volume();
    write_audio_cmd("stop");
    return 0;
}

#endif
