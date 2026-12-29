#include "ui_shell.hpp"
#include "mpv_player.hpp"

namespace cevlon::app {

void refresh_media_tab(AppState& state, const std::string& query) {
    if (state.config.hub_url.empty() || state.config.device_token.empty()) {
        state.media_items.clear();
        state.status_banner = "Pair with Cevlon Hub in Settings first";
        return;
    }
    if (state.media_source == 0) {
        state.media_items = query.empty()
            ? cevlon::hub::fetch_jellyfin_continue_watching(state.config)
            : cevlon::hub::search_jellyfin(state.config, query);
        state.status_banner = "Loaded Jellyfin items: " + std::to_string(state.media_items.size());
    } else {
        const std::string q = query.empty() ? "trending" : query;
        state.media_items = cevlon::hub::search_youtube(state.config, q);
        state.status_banner = "YouTube results: " + std::to_string(state.media_items.size());
    }
}

void draw_tab_media(UiShell& ui, const AppState& state) {
    const int sx = cevlon::theme::kSafeMarginX;
    ui.draw_text("Media", sx, 84, cevlon::theme::kForeground, 22);

    ui.fill_rect(sx + 100, 82, 130, 32, state.media_source == 0 ? cevlon::theme::kAccent : cevlon::theme::kSurfaceRaised);
    ui.draw_text("Jellyfin", sx + 126, 87, state.media_source == 0 ? cevlon::theme::kFocusForeground : cevlon::theme::kSecondary, 16);

    ui.fill_rect(sx + 244, 82, 130, 32, state.media_source == 1 ? cevlon::theme::kAccent : cevlon::theme::kSurfaceRaised);
    ui.draw_text("YouTube", sx + 270, 87, state.media_source == 1 ? cevlon::theme::kFocusForeground : cevlon::theme::kSecondary, 16);

    ui.draw_text("[X] Switch Source   [Y] Search   [A] Play via libmpv", sx + 410, 88, cevlon::theme::kSecondary, 16);

    int col = 0;
    int row = 0;
    for (std::size_t i = 0; i < state.media_items.size() && row < 3; ++i) {
        const auto& item = state.media_items[i];
        ui.draw_card(sx + col * 298, 136 + row * 124, 280, 106, item.title, item.subtitle.empty() ? item.source : item.subtitle, state.focus_index == static_cast<int>(i));
        if (++col >= 4) { col = 0; ++row; }
    }
    if (state.media_items.empty()) {
        ui.draw_card(sx, 136, 460, 106, "No media loaded", "Press [Y] to load libraries or search YouTube", true);
    }
}

void handle_tab_media_action(AppState& state, int action_id) {
    if (action_id == 2) {
        state.media_source = state.media_source == 0 ? 1 : 0;
        state.focus_index = 0;
        refresh_media_tab(state);
        return;
    }
    if (action_id == 1) {
        const char* prompt = state.media_source == 1 ? "Search YouTube" : "Search Jellyfin (empty = Continue)";
        std::string query = prompt_keyboard(prompt, "");
        refresh_media_tab(state, query);
        return;
    }
    if (action_id == 0 && state.focus_index >= 0 && state.focus_index < static_cast<int>(state.media_items.size())) {
        const auto& item = state.media_items[static_cast<std::size_t>(state.focus_index)];
        std::string url = state.media_source == 0
            ? cevlon::hub::fetch_jellyfin_playback_url(state.config, item.id)
            : cevlon::hub::resolve_youtube_playback_url(state.config, item.id);
        if (url.empty()) {
            state.status_banner = "Failed resolving stream URL from Hub";
            return;
        }
        state.status_banner = "Playing " + item.title;
        MpvPlayer player;
        player.play_url(url, item.title, false);
    }
}

}  // namespace cevlon::app
