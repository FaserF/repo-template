#include "cevlon_bridge.hpp"
#include <curl/curl.h>
#include <string>
#include <iostream>
#include <nlohmann/json.hpp>

namespace cevlon::bridge {

// Callback for libcurl to capture response
size_t WriteCallback(void* contents, size_t size, size_t nmemb, void* userp) {
    ((std::string*)userp)->append((char*)contents, size * nmemb);
    return size * nmemb;
}

bool ha_toggle_state(const std::string& entity_id, bool state) {
    CURL* curl = curl_easy_init();
    if (!curl) return false;

    std::string url = "http://127.0.0.1:8123/api/states/" + entity_id;
    std::string payload = nlohmann::json{
        {"state", state ? "on" : "off"}
    }.dump();

    struct curl_slist* headers = nullptr;
    headers = curl_slist_append(headers, "Content-Type: application/json");
    headers = curl_slist_append(headers, "Authorization: Bearer ");

    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, payload.c_str());
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_POST, 1L);

    CURLcode res = curl_easy_perform(curl);
    curl_slist_free_all(headers);
    curl_easy_cleanup(curl);

    return res == CURLE_OK;
}

std::string ha_get_state(const std::string& entity_id) {
    CURL* curl = curl_easy_init();
    if (!curl) return "";

    std::string url = "http://127.0.0.1:8123/api/states/" + entity_id;

    std::string response;
    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, WriteCallback);
    curl_easy_setopt(curl, CURLOPT_WRITEDATA, &response);

    CURLcode res = curl_easy_perform(curl);
    if (res != CURLE_OK) return "";

    curl_easy_cleanup(curl);
    return response;
}

bool jellyfin_notify(const std::string& item_id, const std::string& message) {
    CURL* curl = curl_easy_init();
    if (!curl) return false;

    std::string url = "http://127.0.0.1:8096/API/Items/" + item_id + "/Viewed";
    std::string payload = nlohmann::json{
        {"viewedPercentage", 0}
    }.dump();

    struct curl_slist* headers = nullptr;
    headers = curl_slist_append(headers, "Content-Type: application/json");
    headers = curl_slist_append(headers, "X-Emby-Token: ");

    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, payload.c_str());
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_POST, 1L);

    CURLcode res = curl_easy_perform(curl);
    curl_slist_free_all(headers);
    curl_easy_cleanup(curl);

    return res == CURLE_OK;
}

std::string jellyfin_get_status(const std::string& item_id) {
    CURL* curl = curl_easy_init();
    if (!curl) return "";

    std::string url = "http://127.0.0.1:8096/API/Items/" + item_id;

    std::string response;
    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, WriteCallback);
    curl_easy_setopt(curl, CURLOPT_WRITEDATA, &response);

    CURLcode res = curl_easy_perform(curl);
    if (res != CURLE_OK) return "";

    curl_easy_cleanup(curl);
    return response;
}

bool hub_notify(const std::string& message) {
    CURL* curl = curl_easy_init();
    if (!curl) return false;

    std::string payload = nlohmann::json{
        {"type", "notification"},
        {"message", message}
    }.dump();

    curl_easy_setopt(curl, CURLOPT_URL, "http://127.0.0.1:8198/api/notify");
    curl_easy_setopt(curl, CURLOPT_POSTFIELDS, payload.c_str());
    curl_easy_setopt(curl, CURLOPT_POST, 1L);

    CURLcode res = curl_easy_perform(curl);
    curl_easy_cleanup(curl);

    return res == CURLE_OK;
}

}  // namespace cevlon::bridge