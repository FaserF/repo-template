#include "mpv_player.hpp"

#ifdef CEVLON_WITH_MPV
#include <mpv/client.h>
#endif
#ifdef __SWITCH__
#include <switch.h>
#endif

namespace cevlon::app {

bool MpvPlayer::play_url(const std::string& url, const std::string& title, bool audio_only) {
    if (url.empty()) return false;
#ifdef CEVLON_WITH_MPV
    mpv_handle* ctx = mpv_create();
    if (!ctx) return false;
    mpv_set_option_string(ctx, "hwdec", "auto");
    mpv_set_option_string(ctx, "vo", audio_only ? "null" : "gpu");
    mpv_set_option_string(ctx, "force-media-title", title.c_str());
    mpv_set_option_string(ctx, "osc", "yes");
    if (mpv_initialize(ctx) < 0) {
        mpv_terminate_destroy(ctx);
        return false;
    }

    const char* cmd[] = {"loadfile", url.c_str(), nullptr};
    mpv_command(ctx, cmd);
    playing_ = true;

#ifdef __SWITCH__
    PadState pad;
    padInitializeDefault(&pad);
    while (appletMainLoop() && playing_) {
        padUpdate(&pad);
        u64 down = padGetButtonsDown(&pad);
        if (down & (HidNpadButton_B | HidNpadButton_Plus)) {
            playing_ = false;
            break;
        }
        if (down & HidNpadButton_A) {
            const char* toggle[] = {"cycle", "pause", nullptr};
            mpv_command(ctx, toggle);
        }
        if (down & HidNpadButton_R) {
            const char* seek_fwd[] = {"seek", "10", "relative", nullptr};
            mpv_command(ctx, seek_fwd);
        }
        if (down & HidNpadButton_L) {
            const char* seek_back[] = {"seek", "-10", "relative", nullptr};
            mpv_command(ctx, seek_back);
        }
        mpv_event* ev = mpv_wait_event(ctx, 0.05);
        if (ev && (ev->event_id == MPV_EVENT_END_FILE || ev->event_id == MPV_EVENT_SHUTDOWN)) {
            playing_ = false;
            break;
        }
    }
#endif
    mpv_terminate_destroy(ctx);
    playing_ = false;
    return true;
#else
    (void)title;
    (void)audio_only;
    playing_ = false;
    return false;
#endif
}

void MpvPlayer::stop() {
    playing_ = false;
}

}  // namespace cevlon::app
