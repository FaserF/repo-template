#pragma once

// Cevlon Bridge - Hub/HA/Jellyfin integration
// Uses libcurl for REST API calls

namespace cevlon::bridge {

// Send HA state toggle
bool ha_toggle_state(const std::string& entity_id, bool state);

// Fetch HA entity state
std::string ha_get_state(const std::string& entity_id);

// Send Jellyfin item notification
bool jellyfin_notify(const std::string& item_id, const std::string& message);

// Check Jellyfin item status
std::string jellyfin_get_status(const std::string& item_id);

// Send notification to Cevlon Hub
bool hub_notify(const std::string& message);

}  // namespace cevlon::bridge