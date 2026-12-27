#include "cevlon_config.hpp"
#include <curl/curl.h>
#include <string>
#include <iostream>

namespace cevlon::config {

// Global config instance
static std::string g_hub_url = kHubUrl;
static std::string g_ha_token = kHaToken;
static std::string g_jellyfin_token = kJellyfinToken;
static std::string g_language = kLanguage;

// Setters
void set_ha_token(const std::string& token) { g_ha_token = token; }
void set_jellyfin_token(const std::string& token) { g_jellyfin_token = token; }
void set_hub_url(const std::string& url) { g_hub_url = url; }
void set_language(const std::string& lang) { g_language = lang; }

// Getters
std::string get_hub_url() const { return g_hub_url; }
std::string get_ha_token() const { return g_ha_token; }
std::string get_jellyfin_token() const { return g_jellyfin_token; }
std::string get_language() const { return g_language; }

// Send notification to Cevlon Hub via libcurl
bool send_notification(const std::string& message) {
    CURL* curl = curl_easy_init();
    if (!curl) return false;

    struct curl_slist* headers = nullptr;
    headers = curl_slist_append(headers, "Content-Type: application/json");

    std::string payload = "{\"message\": \"" + message + "\"}";

    curl_easy_setopt(curl, CURLOPT_URL, g_hub_url.c_str());
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, payload.c_str());
    curl_easy_setopt(curl, CURLOPT_POST, 1L);

    CURLcode res = curl_easy_perform(curl);
    curl_slist_free_all(headers);
    curl_easy_cleanup(curl);

    return res == CURLE_OK;
}

}  // namespace cevlon::config