#include "ui_shell.hpp"

#include <SDL2/SDL_image.h>

#include <cstdio>
#include <ctime>

#ifdef __SWITCH__
#include <switch.h>
#endif

namespace cevlon::app {

namespace {

int read_battery_percent() {
#ifdef __SWITCH__
    u32 charge = 0;
    if (R_SUCCEEDED(psmGetBatteryChargePercentage(&charge))) return static_cast<int>(charge);
#endif
    return 100;
}

std::string current_clock_hhmm() {
    std::time_t now = std::time(nullptr);
    std::tm* tm_info = std::localtime(&now);
    if (!tm_info) return "--:--";
    char buf[16];
    std::snprintf(buf, sizeof(buf), "%02d:%02d", tm_info->tm_hour, tm_info->tm_min);
    return buf;
}

}  // namespace

bool UiShell::init(const char* title) {
    if (SDL_Init(SDL_INIT_VIDEO | SDL_INIT_AUDIO | SDL_INIT_GAMECONTROLLER) != 0) return false;
    TTF_Init();
    IMG_Init(IMG_INIT_PNG);
    window_ = SDL_CreateWindow(
        title,
        SDL_WINDOWPOS_CENTERED,
        SDL_WINDOWPOS_CENTERED,
        cevlon::theme::kDesignWidth,
        cevlon::theme::kDesignHeight,
        SDL_WINDOW_SHOWN
    );
    if (!window_) return false;
    renderer_ = SDL_CreateRenderer(window_, -1, SDL_RENDERER_ACCELERATED | SDL_RENDERER_PRESENTVSYNC);
    if (!renderer_) return false;
    SDL_SetRenderDrawBlendMode(renderer_, SDL_BLENDMODE_BLEND);

    const char* font_candidates[] = {
        "sdmc:/switch/cevlon-tv/font.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        nullptr,
    };
    const char* chosen = nullptr;
    for (int i = 0; font_candidates[i]; ++i) {
        FILE* f = std::fopen(font_candidates[i], "rb");
        if (f) { std::fclose(f); chosen = font_candidates[i]; break; }
    }
    if (chosen) {
        font_sm_ = TTF_OpenFont(chosen, 16);
        font_md_ = TTF_OpenFont(chosen, 21);
        font_lg_ = TTF_OpenFont(chosen, 28);
    }
#ifdef __SWITCH__
    if (!font_md_) {
        PlFontData font_data{};
        if (R_SUCCEEDED(plGetSharedFontByType(&font_data, PlSharedFontType_Standard))) {
            font_sm_ = TTF_OpenFontRW(SDL_RWFromConstMem(font_data.address, static_cast<int>(font_data.size)), 1, 16);
            font_md_ = TTF_OpenFontRW(SDL_RWFromConstMem(font_data.address, static_cast<int>(font_data.size)), 1, 21);
            font_lg_ = TTF_OpenFontRW(SDL_RWFromConstMem(font_data.address, static_cast<int>(font_data.size)), 1, 28);
        }
    }
#endif
    return true;
}

void UiShell::shutdown() {
    if (font_sm_) TTF_CloseFont(font_sm_);
    if (font_md_) TTF_CloseFont(font_md_);
    if (font_lg_) TTF_CloseFont(font_lg_);
    font_sm_ = font_md_ = font_lg_ = nullptr;
    if (renderer_) SDL_DestroyRenderer(renderer_);
    if (window_) SDL_DestroyWindow(window_);
    renderer_ = nullptr;
    window_ = nullptr;
    IMG_Quit();
    TTF_Quit();
    SDL_Quit();
}

TTF_Font* UiShell::font_for(int size) {
    if (size >= 26 && font_lg_) return font_lg_;
    if (size <= 17 && font_sm_) return font_sm_;
    return font_md_ ? font_md_ : font_sm_;
}

void UiShell::begin_frame() {
    const auto bg = cevlon::theme::kBackground;
    SDL_SetRenderDrawColor(renderer_, bg.r, bg.g, bg.b, bg.a);
    SDL_RenderClear(renderer_);
}

void UiShell::end_frame() {
    SDL_RenderPresent(renderer_);
}

void UiShell::fill_rect(int x, int y, int w, int h, cevlon::theme::Rgba c) {
    SDL_SetRenderDrawColor(renderer_, c.r, c.g, c.b, c.a);
    SDL_Rect r{x, y, w, h};
    SDL_RenderFillRect(renderer_, &r);
}

void UiShell::stroke_rect(int x, int y, int w, int h, cevlon::theme::Rgba c, int border) {
    SDL_SetRenderDrawColor(renderer_, c.r, c.g, c.b, c.a);
    for (int i = 0; i < border; ++i) {
        SDL_Rect r{x + i, y + i, w - 2 * i, h - 2 * i};
        SDL_RenderDrawRect(renderer_, &r);
    }
}

void UiShell::draw_text(const std::string& text, int x, int y, cevlon::theme::Rgba c, int size) {
    TTF_Font* font = font_for(size);
    if (!font || text.empty()) return;
    SDL_Color col{c.r, c.g, c.b, c.a};
    SDL_Surface* surf = TTF_RenderUTF8_Blended(font, text.c_str(), col);
    if (!surf) return;
    SDL_Texture* tex = SDL_CreateTextureFromSurface(renderer_, surf);
    if (tex) {
        SDL_Rect dst{x, y, surf->w, surf->h};
        SDL_RenderCopy(renderer_, tex, nullptr, &dst);
        SDL_DestroyTexture(tex);
    }
    SDL_FreeSurface(surf);
}

void UiShell::draw_header(const AppState& state) {
    fill_rect(0, 0, cevlon::theme::kDesignWidth, cevlon::theme::kTopBarHeight, cevlon::theme::kSurface);
    draw_text("Cevlon TV", cevlon::theme::kSafeMarginX, 16, cevlon::theme::kAccent, 28);

    const char* tabs[] = {"Home", "Media", "Music", "Settings"};
    int tx = 260;
    for (int i = 0; i < 4; ++i) {
        const bool active = static_cast<int>(state.active_tab) == i;
        fill_rect(tx, 14, 130, 36, active ? cevlon::theme::kFocusBackground : cevlon::theme::kSurfaceRaised);
        draw_text(
            tabs[i],
            tx + 24,
            21,
            active ? cevlon::theme::kFocusForeground : cevlon::theme::kSecondary,
            20
        );
        tx += 146;
    }

    const std::string status =
        (state.mqtt_configured ? "MQTT OK  " : "NO MQTT  ") +
        std::to_string(read_battery_percent()) + "%  " + current_clock_hhmm();
    draw_text(status, cevlon::theme::kDesignWidth - 290, 22, cevlon::theme::kSecondary, 16);
}

void UiShell::draw_card(int x, int y, int w, int h, const std::string& title, const std::string& subtitle, bool focused) {
    fill_rect(x, y, w, h, focused ? cevlon::theme::kSurfaceRaised : cevlon::theme::kSurface);
    if (focused) {
        stroke_rect(x, y, w, h, cevlon::theme::kFocus, cevlon::theme::kFocusBorderPx);
    } else {
        stroke_rect(x, y, w, h, {255, 255, 255, 32}, 1);
    }
    const std::string clipped_t = title.size() > 26 ? title.substr(0, 23) + "..." : title;
    const std::string clipped_s = subtitle.size() > 32 ? subtitle.substr(0, 29) + "..." : subtitle;
    draw_text(clipped_t, x + 16, y + 18, cevlon::theme::kForeground, 20);
    draw_text(clipped_s, x + 16, y + h - 34, cevlon::theme::kSecondary, 16);
}

void UiShell::draw_status_footer(const std::string& text) {
    const int fy = cevlon::theme::kDesignHeight - 44;
    fill_rect(0, fy, cevlon::theme::kDesignWidth, 44, cevlon::theme::kSurface);
    draw_text(text, cevlon::theme::kSafeMarginX, fy + 12, cevlon::theme::kSecondary, 16);
    draw_text("[L/R] Tabs   [A] Open   [Y] Refresh/Search   [+] Exit", cevlon::theme::kDesignWidth - 490, fy + 12, cevlon::theme::kSecondary, 16);
}

void UiShell::draw_pairing_qr(const std::string& qr_png_base64, int x, int y, int size_px) {
    fill_rect(x - 10, y - 10, size_px + 20, size_px + 20, {255, 255, 255, 255});
    if (!qr_png_base64.empty() && renderer_) {
        std::vector<std::uint8_t> png = cevlon::hub::decode_base64(qr_png_base64);
        if (!png.empty()) {
            SDL_RWops* rw = SDL_RWFromConstMem(png.data(), static_cast<int>(png.size()));
            if (rw) {
                SDL_Texture* tex = IMG_LoadTexture_RW(renderer_, rw, 1);
                if (tex) {
                    SDL_Rect dst{x, y, size_px, size_px};
                    SDL_RenderCopy(renderer_, tex, nullptr, &dst);
                    SDL_DestroyTexture(tex);
                    return;
                }
            }
        }
    }
    draw_text("Use pairing code", x + 16, y + size_px / 2 - 12, {10, 14, 23, 255}, 18);
}

std::string prompt_keyboard(const std::string& guide_text, const std::string& initial) {
#ifdef __SWITCH__
    SwkbdConfig kbd;
    if (R_SUCCEEDED(swkbdCreate(&kbd, 0))) {
        swkbdConfigMakePresetDefault(&kbd);
        swkbdConfigSetGuideText(&kbd, guide_text.c_str());
        swkbdConfigSetInitialText(&kbd, initial.c_str());
        char out[512]{};
        Result rc = swkbdShow(&kbd, out, sizeof(out));
        swkbdClose(&kbd);
        if (R_SUCCEEDED(rc)) return std::string(out);
    }
#else
    (void)guide_text;
#endif
    return initial;
}

}  // namespace cevlon::app
