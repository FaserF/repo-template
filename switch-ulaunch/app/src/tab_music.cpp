#include "ui_shell.hpp"
#include "cevlon_mini_json.hpp"
#include "mpv_player.hpp"

#include <cstdio>
#include <filesystem>
#include <fstream>

namespace cevlon::app {

bool dispatch_bg_audio_command(
    const std::string& action,
    const std::string& stream_url,
    const std::string& title,
    const std::string& bearer_token
) {
    std::error_code ec;
    const std::filesystem::path cmd_path = "sdmc:/config/cevlon/audio_cmd.json";
    std::filesystem::create_directories(cmd_path.parent_path(), ec);
    const std::filesystem::path tmp_path = "sdmc:/config/cevlon/audio_cmd.json.tmp";
    std::ofstream ofs(tmp_path, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return false;
    ofs << "{"
        << "\"action\":" << cevlon::json::quote(action) << ","
        << "\"url\":" << cevlon::json::quote(stream_url) << ","
        << "\"title\":" << cevlon::json::quote(title);
    if (!bearer_token.empty()) {
        ofs << ",\"token\":" << cevlon::json::quote(bearer_token);
    }
    ofs << "}\n";
    ofs.flush();
    ofs.close();
    std::remove(cmd_path.string().c_str());
    return std::rename(tmp_path.string().c_str(), cmd_path.string().c_str()) == 0;
}

void refresh_music_tab(AppState& state) {
    if (state.config.hub_url.empty() || state.config.device_token.empty()) {
        state.music_items.clear();
        state.status_banner = "Pair with Cevlon Hub in Settings first";
        return;
    }
    state.music_items = cevlon::hub::fetch_music_library(state.config);
    auto radio = cevlon::hub::fetch_music_radio(state.config);
    state.music_items.insert(state.music_items.end(), radio.begin(), radio.end());
    state.status_banner = "Loaded music items: " + std::to_string(state.music_items.size());
}

void draw_tab_music(UiShell& ui, const AppState& state) {
    const int sx = cevlon::theme::kSafeMarginX;
    ui.draw_text("Music & Background Player", sx, 84, cevlon::theme::kForeground, 22);
    ui.draw_text("[A] Play In-App   [X] Play in Background (persists in games)   [Y] Refresh", sx + 340, 88, cevlon::theme::kSecondary, 16);

    int col = 0;
    int row = 0;
    for (std::size_t i = 0; i < state.music_items.size() && row < 3; ++i) {
        const auto& item = state.music_items[i];
        ui.draw_card(sx + col * 298, 136 + row * 124, 280, 106, item.title, item.subtitle.empty() ? "Music" : item.subtitle, state.focus_index == static_cast<int>(i));
        if (++col >= 4) { col = 0; ++row; }
    }
    if (state.music_items.empty()) {
        ui.draw_card(sx, 136, 480, 106, "No playlists loaded", "Press [Y] to fetch playlists & radio from Hub", true);
    }
}

void handle_tab_music_action(AppState& state, int action_id) {
    if (action_id == 1) {
        refresh_music_tab(state);
        return;
    }
    if (state.focus_index < 0 || state.focus_index >= static_cast<int>(state.music_items.size())) return;
    const auto& item = state.music_items[static_cast<std::size_t>(state.focus_index)];

    if (action_id == 2) {
        std::string url = cevlon::hub::resolve_music_stream_url(state.config, item, true);
        if (dispatch_bg_audio_command("play", url, item.title, state.config.device_token)) {
            state.status_banner = "Background audio started: " + item.title;
        } else {
            state.status_banner = "Failed sending command to cevlon-audio sysmodule";
        }
        return;
    }
    if (action_id == 0) {
        std::string url = cevlon::hub::resolve_music_stream_url(state.config, item, false);
        MpvPlayer player;
        player.play_url(url, item.title, true);
    }
}

}  // namespace cevlon::app
