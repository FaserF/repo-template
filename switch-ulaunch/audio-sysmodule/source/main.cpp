#include "cevlon_config.hpp"
#include "cevlon_mini_json.hpp"

#include <arpa/inet.h>
#include <netdb.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>

#ifdef __SWITCH__
#include <switch.h>

extern "C" {
    u32 __nx_applet_type = AppletType_None;
    u32 __nx_fs_num_sessions = 1;
    #define INNER_HEAP_SIZE 0x200000
    void __libnx_initheap(void) {
        static char inner_heap[INNER_HEAP_SIZE];
        extern char* fake_heap_start;
        extern char* fake_heap_end;
        fake_heap_start = inner_heap;
        fake_heap_end = inner_heap + INNER_HEAP_SIZE;
    }
    void __appInit(void) {
        smInitialize();
        fsInitialize();
        fsdevMountSdmc();
        static const SocketInitConfig sock_cfg = {
            .tcp_tx_buf_size = 0x4000,
            .tcp_rx_buf_size = 0x8000,
            .tcp_tx_buf_max_size = 0x8000,
            .tcp_rx_buf_max_size = 0x10000,
            .udp_tx_buf_size = 0x1000,
            .udp_rx_buf_size = 0x1000,
            .sb_efficiency = 1,
            .num_bsd_sessions = 2,
            .bsd_service_type = BsdServiceType_User,
        };
        socketInitialize(&sock_cfg);
        audoutInitialize();
        audoutStartAudioOut();
    }
    void __appExit(void) {
        audoutStopAudioOut();
        audoutExit();
        socketExit();
        fsdevUnmountAll();
        fsExit();
        smExit();
    }
}
#endif

namespace {

constexpr const char* kConfigPath = "sdmc:/config/cevlon/config.json";
constexpr const char* kAudioCmdPath = "sdmc:/config/cevlon/audio_cmd.json";
constexpr const char* kAudioStatePath = "sdmc:/config/cevlon/audio_state.json";

alignas(0x1000) std::uint8_t g_pcm_buf[0x4000];

struct AudioState {
    bool playing = false;
    bool paused = false;
    int volume = 80;
    std::string url;
    std::string title;
    std::string token;
};

void write_state_atomic(const AudioState& st) {
    std::error_code ec;
    std::filesystem::create_directories(std::filesystem::path(kAudioStatePath).parent_path(), ec);
    const std::string tmp = std::string(kAudioStatePath) + ".tmp";
    std::ofstream ofs(tmp, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) return;
    ofs << "{"
        << "\"playing\":" << (st.playing ? "true" : "false") << ","
        << "\"paused\":" << (st.paused ? "true" : "false") << ","
        << "\"volume\":" << st.volume << ","
        << "\"title\":" << cevlon::json::quote(st.title)
        << "}\n";
    ofs.flush();
    ofs.close();
    std::remove(kAudioStatePath);
    std::rename(tmp.c_str(), kAudioStatePath);
}

bool read_and_consume_cmd(AudioState& st, const cevlon::config::CevlonConfig& cfg) {
    std::ifstream ifs(kAudioCmdPath, std::ios::binary);
    if (!ifs.is_open()) return false;
    std::ostringstream oss;
    oss << ifs.rdbuf();
    ifs.close();
    std::remove(kAudioCmdPath);

    std::map<std::string, std::string> strings, raws;
    cevlon::json::MiniParser parser(oss.str());
    if (!parser.parse_flat_object(strings, raws)) return false;

    const std::string action = strings["action"];
    if (action == "play") {
        if (!strings["url"].empty()) st.url = strings["url"];
        if (!strings["title"].empty()) st.title = strings["title"];
        st.token = !strings["token"].empty() ? strings["token"] : cfg.device_token;
        st.playing = !st.url.empty();
        st.paused = false;
    } else if (action == "pause") {
        st.paused = !st.paused;
    } else if (action == "stop") {
        st.playing = false;
        st.paused = false;
        st.url.clear();
        st.title.clear();
    } else if (action == "volume" || raws.count("volume")) {
        int vol = static_cast<int>(cevlon::json::MiniParser::parse_int(raws["volume"], st.volume));
        st.volume = std::clamp(vol, 0, 100);
    }
    write_state_atomic(st);
    return true;
}

bool parse_http_url(const std::string& url, std::string& host, std::string& port, std::string& path) {
    const std::string scheme = "http://";
    if (url.rfind(scheme, 0) != 0) return false;
    std::string rest = url.substr(scheme.size());
    std::size_t slash = rest.find('/');
    std::string hp = slash == std::string::npos ? rest : rest.substr(0, slash);
    path = slash == std::string::npos ? "/" : rest.substr(slash);
    std::size_t colon = hp.find(':');
    if (colon == std::string::npos) {
        host = hp;
        port = "80";
    } else {
        host = hp.substr(0, colon);
        port = hp.substr(colon + 1);
    }
    return !host.empty();
}

int open_pcm_stream(const std::string& url, const std::string& bearer_token) {
    std::string host, port, path;
    if (!parse_http_url(url, host, port, path)) return -1;
    struct addrinfo hints{};
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    struct addrinfo* res = nullptr;
    if (getaddrinfo(host.c_str(), port.c_str(), &hints, &res) != 0 || !res) return -1;
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd < 0) { freeaddrinfo(res); return -1; }
    struct timeval tv{5, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    if (connect(fd, res->ai_addr, res->ai_addrlen) != 0) {
        close(fd);
        freeaddrinfo(res);
        return -1;
    }
    freeaddrinfo(res);

    std::string req = "GET " + path + " HTTP/1.0\r\nHost: " + host + "\r\n";
    if (!bearer_token.empty()) {
        req += "Authorization: Bearer " + bearer_token + "\r\n";
    }
    req += "Connection: close\r\n\r\n";
    if (send(fd, req.data(), req.size(), 0) <= 0) {
        close(fd);
        return -1;
    }

    char hdr[1024];
    std::string acc;
    while (acc.find("\r\n\r\n") == std::string::npos && acc.size() < 4096) {
        ssize_t n = recv(fd, hdr, sizeof(hdr), 0);
        if (n <= 0) { close(fd); return -1; }
        acc.append(hdr, static_cast<std::size_t>(n));
    }
    std::size_t line_end = acc.find("\r\n");
    std::string status_line = line_end == std::string::npos ? acc : acc.substr(0, line_end);
    if (status_line.find(" 200") == std::string::npos) {
        close(fd);
        return -1;
    }
    return fd;
}

}  // namespace

int main(int argc, char** argv) {
    (void)argc;
    (void)argv;
    cevlon::config::CevlonConfig cfg;
    cevlon::config::load_config(kConfigPath, cfg);
    AudioState st;
    st.token = cfg.device_token;
    int stream_fd = -1;

    while (true) {
        const std::string prev_url = st.url;
        const std::string prev_token = !st.token.empty() ? st.token : cfg.device_token;
        const bool prev_playing = st.playing;
        if (read_and_consume_cmd(st, cfg)) {
            cevlon::config::load_config(kConfigPath, cfg);
            const std::string tok = !st.token.empty() ? st.token : cfg.device_token;
            if (!st.playing) {
                if (stream_fd >= 0) { close(stream_fd); stream_fd = -1; }
            } else if (st.url != prev_url || tok != prev_token || !prev_playing || stream_fd < 0) {
                if (stream_fd >= 0) { close(stream_fd); stream_fd = -1; }
                if (!st.paused && !st.url.empty()) {
                    stream_fd = open_pcm_stream(st.url, tok);
                    if (stream_fd < 0) {
                        st.playing = false;
                        write_state_atomic(st);
                    }
                }
            }
        }
        if (st.playing && !st.paused && stream_fd >= 0) {
            ssize_t n = recv(stream_fd, g_pcm_buf, sizeof(g_pcm_buf), 0);
            if (n <= 0) {
                close(stream_fd);
                stream_fd = -1;
                st.playing = false;
                write_state_atomic(st);
            } else {
                auto* samples = reinterpret_cast<std::int16_t*>(g_pcm_buf);
                const std::size_t count = static_cast<std::size_t>(n) / 2;
                const int gain = st.volume;
                for (std::size_t i = 0; i < count; ++i) {
                    samples[i] = static_cast<std::int16_t>((samples[i] * gain) / 100);
                }
#ifdef __SWITCH__
                AudioOutBuffer buf{};
                buf.buffer = g_pcm_buf;
                buf.buffer_size = sizeof(g_pcm_buf);
                buf.data_size = static_cast<u64>(count * 2);
                AudioOutBuffer* released = nullptr;
                audoutPlayBuffer(&buf, &released);
#endif
            }
        } else {
            usleep(250000);
        }
    }
    return 0;
}
