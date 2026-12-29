#pragma once

#include <cctype>
#include <cstdint>
#include <map>
#include <sstream>
#include <string>
#include <vector>

namespace cevlon::json {

inline std::string escape(const std::string& input) {
    std::string out;
    out.reserve(input.size() + 8);
    for (unsigned char c : input) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    static const char kHex[] = "0123456789abcdef";
                    out += "\\u00";
                    out.push_back(kHex[(c >> 4) & 0xF]);
                    out.push_back(kHex[c & 0xF]);
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    return out;
}

inline std::string quote(const std::string& input) {
    return "\"" + escape(input) + "\"";
}

class MiniParser {
public:
    explicit MiniParser(const std::string& src) : s_(src) {}

    bool parse_flat_object(
        std::map<std::string, std::string>& strings,
        std::map<std::string, std::string>& raws
    ) {
        skip_ws();
        if (!consume('{')) return false;
        skip_ws();
        if (consume('}')) return true;
        while (pos_ < s_.size()) {
            skip_ws();
            std::string key;
            if (!parse_string(key)) return false;
            skip_ws();
            if (!consume(':')) return false;
            skip_ws();
            if (pos_ >= s_.size()) return false;
            if (s_[pos_] == '"') {
                std::string val;
                if (!parse_string(val)) return false;
                strings[key] = val;
                raws[key] = quote(val);
            } else {
                std::size_t start = pos_;
                int depth = 0;
                bool in_str = false;
                bool esc = false;
                while (pos_ < s_.size()) {
                    char ch = s_[pos_];
                    if (in_str) {
                        if (esc) {
                            esc = false;
                        } else if (ch == '\\') {
                            esc = true;
                        } else if (ch == '"') {
                            in_str = false;
                        }
                    } else {
                        if (ch == '"') {
                            in_str = true;
                        } else if (ch == '{' || ch == '[') {
                            ++depth;
                        } else if (ch == '}' || ch == ']') {
                            if (depth == 0) break;
                            --depth;
                        } else if (ch == ',' && depth == 0) {
                            break;
                        }
                    }
                    ++pos_;
                }
                std::string token = s_.substr(start, pos_ - start);
                while (!token.empty() && std::isspace(static_cast<unsigned char>(token.back()))) {
                    token.pop_back();
                }
                if (token.empty()) return false;
                raws[key] = token;
            }
            skip_ws();
            if (consume('}')) return true;
            if (!consume(',')) return false;
        }
        return false;
    }

    static bool parse_bool(const std::string& raw, bool fallback) {
        if (raw == "true") return true;
        if (raw == "false") return false;
        return fallback;
    }

    static long long parse_int(const std::string& raw, long long fallback) {
        if (raw.empty()) return fallback;
        char* end = nullptr;
        long long v = std::strtoll(raw.c_str(), &end, 10);
        return (end && *end == '\0') ? v : fallback;
    }

    static double parse_double(const std::string& raw, double fallback) {
        if (raw.empty()) return fallback;
        char* end = nullptr;
        double v = std::strtod(raw.c_str(), &end);
        return (end && *end == '\0') ? v : fallback;
    }

private:
    void skip_ws() {
        while (pos_ < s_.size() && std::isspace(static_cast<unsigned char>(s_[pos_]))) {
            ++pos_;
        }
    }

    bool consume(char expected) {
        if (pos_ < s_.size() && s_[pos_] == expected) {
            ++pos_;
            return true;
        }
        return false;
    }

    bool parse_string(std::string& out) {
        if (!consume('"')) return false;
        out.clear();
        while (pos_ < s_.size()) {
            char ch = s_[pos_++];
            if (ch == '"') return true;
            if (ch == '\\') {
                if (pos_ >= s_.size()) return false;
                char esc = s_[pos_++];
                switch (esc) {
                    case '"': out.push_back('"'); break;
                    case '\\': out.push_back('\\'); break;
                    case '/': out.push_back('/'); break;
                    case 'b': out.push_back('\b'); break;
                    case 'f': out.push_back('\f'); break;
                    case 'n': out.push_back('\n'); break;
                    case 'r': out.push_back('\r'); break;
                    case 't': out.push_back('\t'); break;
                    case 'u':
                        if (pos_ + 4 > s_.size()) return false;
                        out.push_back('?');
                        pos_ += 4;
                        break;
                    default:
                        return false;
                }
            } else {
                out.push_back(ch);
            }
        }
        return false;
    }

    const std::string& s_;
    std::size_t pos_ = 0;
};

}  // namespace cevlon::json
