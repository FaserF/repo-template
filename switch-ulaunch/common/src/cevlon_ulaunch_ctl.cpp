#include "cevlon_ulaunch_ctl.hpp"

#include <filesystem>
#include <fstream>

namespace cevlon::ctl {

namespace fs = std::filesystem;

namespace {

std::string join_sd(const std::string& sd_root, const std::string& rel) {
    if (!sd_root.empty() && sd_root.back() == '/') return sd_root + rel;
    if (sd_root == "sdmc:") return "sdmc:/" + rel;
    return sd_root + "/" + rel;
}

bool write_empty_file(const fs::path& p) {
    std::error_code ec;
    fs::create_directories(p.parent_path(), ec);
    std::ofstream ofs(p, std::ios::binary | std::ios::trunc);
    return ofs.good();
}

bool copy_file_overwrite(const fs::path& src, const fs::path& dst) {
    std::error_code ec;
    if (!fs::is_regular_file(src, ec)) return false;
    fs::create_directories(dst.parent_path(), ec);
    fs::copy_file(src, dst, fs::copy_options::overwrite_existing, ec);
    return !ec;
}

}  // namespace

bool is_ulaunch_active(const std::string& sd_root) {
    std::error_code ec;
    return fs::is_regular_file(
        fs::path(join_sd(sd_root, std::string("atmosphere/contents/") + kUlaunchTitleId + "/exefs.nsp")),
        ec
    );
}

bool set_ulaunch_enabled(const std::string& sd_root, bool enabled) {
    std::error_code ec;
    const fs::path base = join_sd(sd_root, std::string("atmosphere/contents/") + kUlaunchTitleId);
    const fs::path active = base / "exefs.nsp";
    const fs::path disabled = base / "exefs.nsp.disabled";

    if (enabled) {
        if (!fs::is_regular_file(active, ec)) {
            if (!fs::is_regular_file(disabled, ec)) return false;
            fs::rename(disabled, active, ec);
            if (ec) return false;
        }
        const fs::path ulaunch_settings = join_sd(sd_root, "ulaunch/settings.json");
        fs::create_directories(ulaunch_settings.parent_path(), ec);
        std::ofstream ofs(ulaunch_settings, std::ios::binary | std::ios::trunc);
        if (!ofs.is_open()) return false;
        ofs << "{\n  \"active_theme\": \"cevlon-tv\",\n  \"launch_cevlon_tile\": true\n}\n";
        ofs.flush();
        return ofs.good();
    }

    if (fs::is_regular_file(active, ec)) {
        fs::rename(active, disabled, ec);
        if (ec) return false;
    }
    return true;
}

bool disable_legacy_switch_assistant(const std::string& sd_root) {
    std::error_code ec;
    bool disabled_any = false;
    for (const char* tid : {kLegacySwitchAssistantMqttId, kLegacySwitchAssistantAuxId}) {
        const fs::path flag = join_sd(sd_root, std::string("atmosphere/contents/") + tid + "/flags/boot2.flag");
        const fs::path flag_off = join_sd(sd_root, std::string("atmosphere/contents/") + tid + "/flags/boot2.flag.disabled");
        if (fs::is_regular_file(flag, ec)) {
            fs::rename(flag, flag_off, ec);
            if (!ec) disabled_any = true;
        }
    }
    return disabled_any;
}

InstallResult install_cevlon_sysmodules(const std::string& sd_root, const std::string& stage_dir) {
    InstallResult res;
    res.legacy_disabled = disable_legacy_switch_assistant(sd_root);

    const std::pair<const char*, const char*> modules[] = {
        {kMqttSysmoduleId, "cevlon-mqtt"},
        {kAudioSysmoduleId, "cevlon-audio"},
    };
    for (const auto& [tid, _label] : modules) {
        const fs::path src = fs::path(stage_dir) / "atmosphere" / "contents" / tid / "exefs.nsp";
        const fs::path dst = fs::path(join_sd(sd_root, std::string("atmosphere/contents/") + tid + "/exefs.nsp"));
        if (!copy_file_overwrite(src, dst)) {
            res.message = std::string("Missing staged sysmodule: ") + tid;
            return res;
        }
        const fs::path boot_flag = fs::path(join_sd(sd_root, std::string("atmosphere/contents/") + tid + "/flags/boot2.flag"));
        if (!write_empty_file(boot_flag)) {
            res.message = std::string("Failed writing boot2.flag for ") + tid;
            return res;
        }
    }

    const fs::path ovl_src = fs::path(stage_dir) / "switch" / ".overlays" / "cevlon-hud.ovl";
    const fs::path ovl_dst = fs::path(join_sd(sd_root, "switch/.overlays/cevlon-hud.ovl"));
    std::error_code ec;
    if (fs::is_regular_file(ovl_src, ec)) {
        if (!copy_file_overwrite(ovl_src, ovl_dst)) {
            res.message = "Failed installing cevlon-hud.ovl";
            return res;
        }
    }

    res.ok = true;
    res.message = res.legacy_disabled
        ? "Installed Cevlon sysmodules & disabled legacy switch-assistant"
        : "Installed Cevlon sysmodules & overlay";
    return res;
}

}  // namespace cevlon::ctl
