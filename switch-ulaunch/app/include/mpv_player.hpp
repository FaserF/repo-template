#pragma once

#include <string>

namespace cevlon::app {

class MpvPlayer {
public:
    bool play_url(const std::string& url, const std::string& title, bool audio_only = false);
    void stop();
    bool is_playing() const { return playing_; }

private:
    bool playing_ = false;
};

}  // namespace cevlon::app
