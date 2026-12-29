#include "ui_shell.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#include <chrono>

#ifdef __SWITCH__
#include <switch.h>
#endif

int main(int argc, char** argv) {
    (void)argc;
    (void)argv;

#ifdef __SWITCH__
    socketInitializeDefault();
    plInitialize(PlServiceType_User);
    nsInitialize();
    psmInitialize();
    spsmInitialize();
    padConfigureInput(1, HidNpadStyleSet_NpadStandard);
    PadState pad;
    padInitializeDefault(&pad);
#endif

    cevlon::app::AppState state;
    cevlon::config::load_config(state.config_path, state.config);
    state.mqtt_configured = !state.config.mqtt_host.empty();
    state.ulaunch_active = cevlon::ctl::is_ulaunch_active("sdmc:");
    if (!state.config.hub_url.empty() && !state.config.device_token.empty()) {
        cevlon::hub::register_switch_device(state.config, "1.0.0", state.ulaunch_active);
    }
    cevlon::app::load_installed_titles(state);

    cevlon::app::UiShell ui;
    if (!ui.init("Cevlon TV")) {
#ifdef __SWITCH__
        spsmExit();
        psmExit();
        nsExit();
        plExit();
        socketExit();
#endif
        return 1;
    }

    auto last_pair_poll = std::chrono::steady_clock::now();

    while (!state.should_exit) {
#ifdef __SWITCH__
        if (!appletMainLoop()) break;
        padUpdate(&pad);
        const u64 down = padGetButtonsDown(&pad);
        if (down & HidNpadButton_Plus) break;
        if (down & HidNpadButton_R) {
            state.active_tab = static_cast<cevlon::app::TabId>((static_cast<int>(state.active_tab) + 1) % 4);
            state.focus_index = 0;
        }
        if (down & HidNpadButton_L) {
            state.active_tab = static_cast<cevlon::app::TabId>((static_cast<int>(state.active_tab) + 3) % 4);
            state.focus_index = 0;
        }
        if (down & (HidNpadButton_Down | HidNpadButton_Right)) ++state.focus_index;
        if ((down & (HidNpadButton_Up | HidNpadButton_Left)) && state.focus_index > 0) --state.focus_index;

        int action_id = -1;
        if (down & HidNpadButton_A) action_id = 0;
        else if (down & HidNpadButton_Y) action_id = 1;
        else if (down & HidNpadButton_X) action_id = 2;
        if (action_id >= 0) {
            switch (state.active_tab) {
                case cevlon::app::TabId::Home: cevlon::app::handle_tab_home_action(ui, state, action_id); break;
                case cevlon::app::TabId::Media: cevlon::app::handle_tab_media_action(state, action_id); break;
                case cevlon::app::TabId::Music: cevlon::app::handle_tab_music_action(state, action_id); break;
                case cevlon::app::TabId::Settings: cevlon::app::handle_tab_settings_action(state, action_id); break;
            }
        }
#else
        SDL_Event ev;
        while (SDL_PollEvent(&ev)) {
            if (ev.type == SDL_QUIT) state.should_exit = true;
        }
#endif

        auto now = std::chrono::steady_clock::now();
        if (state.pairing_active && std::chrono::duration_cast<std::chrono::seconds>(now - last_pair_poll).count() >= 3) {
            last_pair_poll = now;
            cevlon::app::poll_pairing_if_active(state);
        }

        ui.begin_frame();
        ui.draw_header(state);
        switch (state.active_tab) {
            case cevlon::app::TabId::Home: cevlon::app::draw_tab_home(ui, state); break;
            case cevlon::app::TabId::Media: cevlon::app::draw_tab_media(ui, state); break;
            case cevlon::app::TabId::Music: cevlon::app::draw_tab_music(ui, state); break;
            case cevlon::app::TabId::Settings: cevlon::app::draw_tab_settings(ui, state); break;
        }
        ui.draw_status_footer(state.status_banner);
        ui.end_frame();
    }

    ui.shutdown();
#ifdef __SWITCH__
    spsmExit();
    psmExit();
    nsExit();
    plExit();
    socketExit();
#endif
    return 0;
}
