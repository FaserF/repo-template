#include "cevlon_mini_json.hpp"
#include "cevlon_theme_tokens.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#include <cstdio>
#include <fstream>
#include <sstream>
#include <string>

#ifdef __SWITCH__
#include <switch.h>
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
    std::ofstream ofs(kAudioCmdPath, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return;
    ofs << "{\"action\":" << cevlon::json::quote(action);
    if (volume >= 0) ofs << ",\"volume\":" << volume;
    ofs << "}\n";
}

}  // namespace

int main(int argc, char** argv) {
    (void)argc;
    (void)argv;
#ifdef __SWITCH__
    consoleInit(nullptr);
    spsmInitialize();
    padConfigureInput(1, HidNpadStyleSet_NpadStandard);
    PadState pad;
    padInitializeDefault(&pad);

    int cursor = 0;
    const char* actions[] = {
        "Play / Pause Background Music",
        "Volume +10%",
        "Volume -10%",
        "Stop Background Music",
        "Toggle uLaunch Default Home Menu",
        "Sleep Console",
        "Close Overlay",
    };
    constexpr int kCount = 7;
    std::string status = "Cevlon HUD Ready";

    while (appletMainLoop()) {
        padUpdate(&pad);
        u64 down = padGetButtonsDown(&pad);
        if (down & (HidNpadButton_B | HidNpadButton_Plus)) break;
        if (down & HidNpadButton_Down) cursor = (cursor + 1) % kCount;
        if (down & HidNpadButton_Up) cursor = (cursor + kCount - 1) % kCount;
        if (down & HidNpadButton_A) {
            if (cursor == 0) { write_audio_cmd("pause"); status = "Toggled music pause"; }
            else if (cursor == 1) { write_audio_cmd("volume", 90); status = "Volume -> 90%"; }
            else if (cursor == 2) { write_audio_cmd("volume", 50); status = "Volume -> 50%"; }
            else if (cursor == 3) { write_audio_cmd("stop"); status = "Stopped music"; }
            else if (cursor == 4) {
                bool next = !cevlon::ctl::is_ulaunch_active("sdmc:");
                cevlon::ctl::set_ulaunch_enabled("sdmc:", next);
                status = next ? "uLaunch ENABLED (reboot)" : "uLaunch DISABLED (reboot)";
            } else if (cursor == 5) {
                spsmPutToSleep();
            } else if (cursor == 6) {
                break;
            }
        }

        consoleClear();
        printf("=== Cevlon In-Game HUD Overlay ===\n");
        std::string notif = read_file(kNotifyPath);
        if (!notif.empty()) {
            std::map<std::string, std::string> s, r;
            cevlon::json::MiniParser(notif).parse_flat_object(s, r);
            printf("[HA] %s: %s\n\n", s["title"].c_str(), s["message"].c_str());
        }
        std::string ast = read_file(kAudioStatePath);
        if (!ast.empty()) {
            std::map<std::string, std::string> s, r;
            cevlon::json::MiniParser(ast).parse_flat_object(s, r);
            printf("Music: %s (vol %s%%)\n\n", s["title"].c_str(), r["volume"].c_str());
        }
        for (int i = 0; i < kCount; ++i) {
            printf("%s %s\n", (i == cursor ? ">" : " "), actions[i]);
        }
        printf("\nStatus: %s\n", status.c_str());
        consoleUpdate(nullptr);
    }

    spsmExit();
    consoleExit(nullptr);
#else
    (void)cevlon::theme::kAccentU32;
    write_audio_cmd("stop");
#endif
    return 0;
}
