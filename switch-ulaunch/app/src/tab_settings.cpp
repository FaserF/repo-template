#include "ui_shell.hpp"
#include "cevlon_ulaunch_ctl.hpp"

#ifdef __SWITCH__
#include <switch.h>
#endif

namespace cevlon::app {

namespace {

constexpr int kSettingsCount = 6;

void persist_config(AppState& state) {
    cevlon::config::save_config_atomic(state.config_path, state.config);
    state.mqtt_configured = !state.config.mqtt_host.empty();
}

}  // namespace

void poll_pairing_if_active(AppState& state) {
    if (!state.pairing_active || state.pairing_token.empty()) return;
    auto res = cevlon::hub::poll_tv_pairing(state.config.hub_url, state.pairing_token);
    if (res.status == "approved" && !res.access_token.empty()) {
        state.config.device_token = res.access_token;
        if (!res.hub_url.empty()) state.config.hub_url = res.hub_url;
        cevlon::hub::fetch_switch_bootstrap(state.config);
        persist_config(state);
        cevlon::hub::register_switch_device(state.config, "1.0.0", state.ulaunch_active);
        state.pairing_active = false;
        state.pairing_token.clear();
        state.pairing_qr_b64.clear();
        state.status_banner = "Paired with Cevlon Hub & MQTT configured!";
    } else if (res.status == "expired") {
        state.pairing_active = false;
        state.status_banner = "Pairing expired — start again";
    }
}

void draw_tab_settings(UiShell& ui, const AppState& state) {
    const int sx = cevlon::theme::kSafeMarginX;
    ui.draw_text("Settings", sx, 84, cevlon::theme::kForeground, 22);

    const std::string items[kSettingsCount][2] = {
        {"Zero-Touch QR Pairing", state.pairing_active ? ("Code: " + state.pairing_code) : "Pair via phone/web"},
        {"Hub URL", state.config.hub_url.empty() ? "Not set (tap A)" : state.config.hub_url},
        {"MQTT Broker", state.config.mqtt_host.empty() ? "Not configured" : (state.config.mqtt_host + ":" + std::to_string(state.config.mqtt_port))},
        {"Install / Update Sysmodules", "MQTT + Audio + Overlay (disables switch-assistant)"},
        {"Use uLaunch as Home Menu", state.ulaunch_active ? "ENABLED (Default Launcher)" : "DISABLED (Standalone NSP/NRO)"},
        {"Reboot Console", "Apply sysmodule / uLaunch changes"},
    };

    for (int i = 0; i < kSettingsCount; ++i) {
        ui.draw_card(sx, 126 + i * 82, 680, 68, items[i][0], items[i][1], state.focus_index == i);
    }

    if (state.pairing_active && (!state.pairing_qr_b64.empty() || !state.pairing_url.empty())) {
        ui.fill_rect(790, 126, 420, 400, cevlon::theme::kSurface);
        ui.stroke_rect(790, 126, 420, 400, cevlon::theme::kAccent, 2);
        ui.draw_pairing_qr(state.pairing_qr_b64, 895, 166, 210);
        ui.draw_text("Code: " + state.pairing_code, 890, 400, cevlon::theme::kForeground, 26);
        ui.draw_text("Scan or approve in Cevlon Web/Phone", 828, 448, cevlon::theme::kSecondary, 16);
    } else {
        ui.fill_rect(790, 126, 420, 260, cevlon::theme::kSurface);
        ui.draw_text("Device ID", 820, 152, cevlon::theme::kSecondary, 16);
        ui.draw_text(state.config.device_id, 820, 178, cevlon::theme::kForeground, 20);
        ui.draw_text("MQTT Topic Prefix", 820, 224, cevlon::theme::kSecondary, 16);
        ui.draw_text(state.config.mqtt_topic_prefix, 820, 250, cevlon::theme::kForeground, 20);
        ui.draw_text("Credits: XorTroll/uLaunch (GPL-2.0)", 820, 326, cevlon::theme::kSecondary, 16);
    }
}

void handle_tab_settings_action(AppState& state, int action_id) {
    if (action_id != 0) return;
    switch (state.focus_index) {
        case 0: {
            if (state.config.hub_url.empty()) {
                state.config.hub_url = prompt_keyboard("Cevlon Hub URL (e.g. http://192.0.2.10:8198)", "http://");
                persist_config(state);
            }
            auto sess = cevlon::hub::start_tv_pairing(state.config.hub_url, state.config.device_name);
            if (sess.ok) {
                state.pairing_active = true;
                state.pairing_token = sess.token;
                state.pairing_code = sess.user_code;
                state.pairing_url = sess.verify_url;
                state.pairing_qr_b64 = sess.qr_png_base64;
                state.status_banner = "Pairing started — approve code " + sess.user_code;
            } else {
                state.status_banner = "Could not start pairing with Hub";
            }
            break;
        }
        case 1:
            state.config.hub_url = prompt_keyboard("Cevlon Hub URL", state.config.hub_url);
            persist_config(state);
            state.status_banner = "Saved Hub URL";
            break;
        case 2: {
            state.config.mqtt_host = prompt_keyboard("MQTT Broker Host (IP, no mDNS)", state.config.mqtt_host);
            std::string port_s = prompt_keyboard("MQTT Port", std::to_string(state.config.mqtt_port));
            int p = std::atoi(port_s.c_str());
            if (p >= 1 && p <= 65535) state.config.mqtt_port = static_cast<std::uint16_t>(p);
            state.config.mqtt_user = prompt_keyboard("MQTT Username", state.config.mqtt_user);
            state.config.mqtt_password = prompt_keyboard("MQTT Password", state.config.mqtt_password);
            persist_config(state);
            state.status_banner = "Saved MQTT config (reboot to apply)";
            break;
        }
        case 3: {
            auto res = cevlon::ctl::install_cevlon_sysmodules("sdmc:", state.stage_dir);
            state.status_banner = res.message;
            break;
        }
        case 4: {
            const bool target = !state.ulaunch_active;
            if (cevlon::ctl::set_ulaunch_enabled("sdmc:", target)) {
                state.ulaunch_active = target;
                state.config.ulaunch_enabled = target;
                persist_config(state);
                state.status_banner = target
                    ? "uLaunch enabled — reboot to use Cevlon Home Menu"
                    : "uLaunch disabled — reboot to restore stock HOME";
            } else {
                state.status_banner = "uLaunch files missing on SD card";
            }
            break;
        }
        case 5:
#ifdef __SWITCH__
            spsmShutdown(true);
#endif
            state.status_banner = "Reboot requested";
            break;
        default:
            break;
    }
}

}  // namespace cevlon::app
