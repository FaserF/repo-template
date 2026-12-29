#pragma once

#include <string>

namespace cevlon::ctl {

inline constexpr const char* kUlaunchTitleId = "0100000000001000";
inline constexpr const char* kMqttSysmoduleId = "00FF000043455601";
inline constexpr const char* kAudioSysmoduleId = "00FF000043455602";
inline constexpr const char* kLegacySwitchAssistantMqttId = "00FF000053484101";
inline constexpr const char* kLegacySwitchAssistantAuxId = "00FF000053484102";

struct InstallResult {
    bool ok = false;
    bool legacy_disabled = false;
    std::string message;
};

bool is_ulaunch_active(const std::string& sd_root = "sdmc:");
bool set_ulaunch_enabled(const std::string& sd_root, bool enabled);
InstallResult install_cevlon_sysmodules(const std::string& sd_root, const std::string& stage_dir);
bool disable_legacy_switch_assistant(const std::string& sd_root = "sdmc:");

}  // namespace cevlon::ctl
