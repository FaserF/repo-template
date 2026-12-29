#pragma once

#include "cevlon_config.hpp"
#include "cevlon_hub_client.hpp"
#include "cevlon_theme_tokens.hpp"

#include <SDL2/SDL.h>
#include <SDL2/SDL_ttf.h>

#include <cstdint>
#include <string>
#include <vector>

namespace cevlon::app {

enum class TabId { Home = 0, Media = 1, Music = 2, Settings = 3 };

struct InstalledTitle {
    std::uint64_t title_id = 0;
    std::string name;
    std::string nro_path;
    bool is_homebrew = false;
};

struct AppState {
    cevlon::config::CevlonConfig config;
    std::string config_path = "sdmc:/config/cevlon/config.json";
    std::string stage_dir = "sdmc:/switch/cevlon-tv/stage";
    TabId active_tab = TabId::Home;
    int focus_index = 0;
    int media_source = 0;  // 0 = Jellyfin, 1 = YouTube
    std::string status_banner = "Ready";
    bool should_exit = false;
    bool ulaunch_active = false;
    bool mqtt_configured = false;

    // Pairing state
    bool pairing_active = false;
    std::string pairing_token;
    std::string pairing_code;
    std::string pairing_url;
    std::string pairing_qr_b64;

    std::vector<InstalledTitle> titles;
    std::vector<cevlon::hub::MediaEntry> continue_watching;
    std::vector<cevlon::hub::MediaEntry> media_items;
    std::vector<cevlon::hub::MediaEntry> music_items;
};

class UiShell {
public:
    bool init(const char* title = "Cevlon TV");
    void shutdown();

    void begin_frame();
    void end_frame();

    void fill_rect(int x, int y, int w, int h, cevlon::theme::Rgba color);
    void stroke_rect(int x, int y, int w, int h, cevlon::theme::Rgba color, int border = 2);
    void draw_text(const std::string& text, int x, int y, cevlon::theme::Rgba color, int size = 20);
    void draw_header(const AppState& state);
    void draw_card(int x, int y, int w, int h, const std::string& title, const std::string& subtitle, bool focused);
    void draw_status_footer(const std::string& text);
    void draw_pairing_qr(const std::string& qr_png_base64, int x, int y, int size_px);

    SDL_Renderer* renderer() const { return renderer_; }

private:
    TTF_Font* font_for(int size);

    SDL_Window* window_ = nullptr;
    SDL_Renderer* renderer_ = nullptr;
    TTF_Font* font_sm_ = nullptr;
    TTF_Font* font_md_ = nullptr;
    TTF_Font* font_lg_ = nullptr;
};

void draw_tab_home(UiShell& ui, const AppState& state);
void handle_tab_home_action(UiShell& ui, AppState& state, int action_id);
void load_installed_titles(AppState& state);

void draw_tab_media(UiShell& ui, const AppState& state);
void handle_tab_media_action(AppState& state, int action_id);
void refresh_media_tab(AppState& state, const std::string& query = "");

void draw_tab_music(UiShell& ui, const AppState& state);
void handle_tab_music_action(AppState& state, int action_id);
void refresh_music_tab(AppState& state);
bool dispatch_bg_audio_command(
    const std::string& action,
    const std::string& stream_url,
    const std::string& title,
    const std::string& bearer_token = ""
);

void draw_tab_settings(UiShell& ui, const AppState& state);
void handle_tab_settings_action(AppState& state, int action_id);
void poll_pairing_if_active(AppState& state);

std::string prompt_keyboard(const std::string& guide_text, const std::string& initial);

}  // namespace cevlon::app
