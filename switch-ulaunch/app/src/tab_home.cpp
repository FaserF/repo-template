#include "ui_shell.hpp"
#include "mpv_player.hpp"

#include <cstdio>
#include <filesystem>

#ifdef __SWITCH__
#include <switch.h>
#endif

namespace cevlon::app {

void load_installed_titles(AppState& state) {
    state.titles.clear();
#ifdef __SWITCH__
    NsApplicationRecord records[128];
    s32 count = 0;
    if (R_SUCCEEDED(nsListApplicationRecord(records, 128, 0, &count))) {
        auto* ctrl = new NsApplicationControlData();
        for (s32 i = 0; i < count; ++i) {
            u64 actual = 0;
            std::string name = "Switch Title";
            if (R_SUCCEEDED(nsGetApplicationControlData(NsApplicationControlSource_Storage, records[i].application_id, ctrl, sizeof(*ctrl), &actual))) {
                NacpLanguageEntry* entry = nullptr;
                if (R_SUCCEEDED(nacpGetLanguageEntry(&ctrl->nacp, &entry)) && entry && entry->name[0]) {
                    name = entry->name;
                }
            }
            state.titles.push_back({records[i].application_id, name, "", false});
        }
        delete ctrl;
    }
#endif
    std::error_code ec;
    const std::filesystem::path hb_root = "sdmc:/switch";
    if (std::filesystem::is_directory(hb_root, ec)) {
        for (const auto& entry : std::filesystem::recursive_directory_iterator(hb_root, ec)) {
            if (!entry.is_regular_file(ec)) continue;
            if (entry.path().extension() == ".nro") {
                state.titles.push_back({0, entry.path().stem().string(), entry.path().string(), true});
            }
            if (state.titles.size() >= 64) break;
        }
    }
    if (!state.config.hub_url.empty() && !state.config.device_token.empty()) {
        state.continue_watching = cevlon::hub::fetch_jellyfin_continue_watching(state.config);
    }
}

void draw_tab_home(UiShell& ui, const AppState& state) {
    const int sx = cevlon::theme::kSafeMarginX;
    ui.draw_text("Switch Games & Homebrew", sx, 84, cevlon::theme::kForeground, 22);
    int idx = 0;
    int col = 0;
    int row = 0;
    for (const auto& t : state.titles) {
        if (row >= 2) break;
        char sub[64];
        if (t.is_homebrew) {
            std::snprintf(sub, sizeof(sub), "Homebrew NRO");
        } else {
            std::snprintf(sub, sizeof(sub), "Title %016lX", static_cast<unsigned long>(t.title_id));
        }
        ui.draw_card(sx + col * 298, 122 + row * 124, 280, 106, t.name, sub, state.focus_index == idx);
        ++idx;
        if (++col >= 4) { col = 0; ++row; }
    }
    if (state.titles.empty()) {
        ui.draw_card(sx, 122, 420, 106, "No Switch Titles Detected", "Install games or copy .nro into sdmc:/switch/", true);
    }

    ui.draw_text("Continue Watching (Jellyfin)", sx, 392, cevlon::theme::kForeground, 22);
    int cw_x = sx;
    int cw_count = 0;
    for (const auto& item : state.continue_watching) {
        if (cw_count >= 4) break;
        ui.draw_card(cw_x, 430, 280, 106, item.title, item.subtitle, state.focus_index == idx);
        cw_x += 298;
        ++idx;
        ++cw_count;
    }
    if (state.continue_watching.empty()) {
        ui.draw_card(sx, 430, 420, 106, "Pair with Cevlon Hub", "Open Settings -> Zero-Touch QR Pairing", false);
    }
}

void handle_tab_home_action(UiShell&, AppState& state, int action_id) {
    if (action_id == 0) {
        const std::size_t n_titles = state.titles.size() < 8 ? state.titles.size() : 8;
        if (state.focus_index < static_cast<int>(n_titles)) {
            const auto& t = state.titles[static_cast<std::size_t>(state.focus_index)];
#ifdef __SWITCH__
            if (t.is_homebrew) {
                envSetNextLoad(t.nro_path.c_str(), t.nro_path.c_str());
                state.should_exit = true;
            } else if (t.title_id != 0) {
                appletRequestLaunchApplication(t.title_id, nullptr);
            }
#endif
            state.status_banner = "Launching " + t.name;
            return;
        }
        const int cw_idx = state.focus_index - static_cast<int>(n_titles);
        if (cw_idx >= 0 && cw_idx < static_cast<int>(state.continue_watching.size())) {
            const auto& item = state.continue_watching[static_cast<std::size_t>(cw_idx)];
            std::string url = cevlon::hub::fetch_jellyfin_playback_url(state.config, item.id);
            MpvPlayer player;
            player.play_url(url, item.title, false);
        }
    } else if (action_id == 1) {
        load_installed_titles(state);
        state.status_banner = "Refreshed Home library";
    }
}

}  // namespace cevlon::app
