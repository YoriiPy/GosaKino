#include "util.hpp"

#include <openssl/evp.h>
#include <openssl/rand.h>
#include <openssl/sha.h>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <ctime>
#include <regex>

namespace serii {

std::string trim(const std::string& s) {
  size_t a = 0, b = s.size();
  while (a < b && std::isspace((unsigned char)s[a])) a++;
  while (b > a && std::isspace((unsigned char)s[b - 1])) b--;
  return s.substr(a, b - a);
}
std::string toLower(std::string s) {
  for (char& c : s) c = (char)std::tolower((unsigned char)c);
  return s;
}
bool startsWith(const std::string& s, const std::string& p) {
  return s.size() >= p.size() && s.compare(0, p.size(), p) == 0;
}
std::vector<std::string> split(const std::string& s, char delim) {
  std::vector<std::string> out;
  std::string cur;
  for (char c : s) {
    if (c == delim) { out.push_back(cur); cur.clear(); }
    else cur += c;
  }
  out.push_back(cur);
  return out;
}
static int hexVal(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}
std::string urlDecode(const std::string& s) {
  std::string out;
  for (size_t i = 0; i < s.size(); i++) {
    if (s[i] == '%' && i + 2 < s.size() && hexVal(s[i + 1]) >= 0 && hexVal(s[i + 2]) >= 0) {
      out += (char)(hexVal(s[i + 1]) * 16 + hexVal(s[i + 2]));
      i += 2;
    } else if (s[i] == '+') out += ' ';
    else out += s[i];
  }
  return out;
}
std::string urlEncode(const std::string& s) {
  static const char* hex = "0123456789ABCDEF";
  std::string out;
  for (unsigned char c : s) {
    if (std::isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') out += (char)c;
    else { out += '%'; out += hex[c >> 4]; out += hex[c & 15]; }
  }
  return out;
}
std::map<std::string, std::string> parseQuery(const std::string& q) {
  std::map<std::string, std::string> out;
  if (q.empty()) return out;
  for (auto& part : split(q, '&')) {
    auto eq = part.find('=');
    if (eq == std::string::npos) out[urlDecode(part)] = "";
    else out[urlDecode(part.substr(0, eq))] = urlDecode(part.substr(eq + 1));
  }
  return out;
}
int64_t nowSec() { return (int64_t)std::time(nullptr); }

static std::tm gmtimeOf(int64_t epoch) {
  std::time_t t = (std::time_t)epoch;
  std::tm tm{};
  gmtime_r(&t, &tm);
  return tm;
}
std::string isoUtc(int64_t epoch) {
  if (epoch <= 0) return "";
  auto tm = gmtimeOf(epoch);
  char buf[32];
  std::snprintf(buf, sizeof(buf), "%04d-%02d-%02dT%02d:%02d:%02dZ", tm.tm_year + 1900,
                tm.tm_mon + 1, tm.tm_mday, tm.tm_hour, tm.tm_min, tm.tm_sec);
  return buf;
}
int localHour(int64_t epoch, int tzOffsetMin) {
  return gmtimeOf(epoch + (int64_t)tzOffsetMin * 60).tm_hour;
}
std::string localDayKey(int64_t epoch, int tzOffsetMin) {
  auto tm = gmtimeOf(epoch + (int64_t)tzOffsetMin * 60);
  char buf[16];
  std::snprintf(buf, sizeof(buf), "%04d-%02d-%02d", tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday);
  return buf;
}
bool isQuietHour(int hour) { return hour >= 23 || hour < 9; }
int64_t nextNonQuiet(int64_t epoch, int tzOffsetMin) {
  int64_t local = epoch + (int64_t)tzOffsetMin * 60;
  auto tm = gmtimeOf(local);
  if (!isQuietHour(tm.tm_hour)) return epoch;
  int64_t dayStartLocal = local - (tm.tm_hour * 3600 + tm.tm_min * 60 + tm.tm_sec);
  int64_t targetLocal = dayStartLocal + 9 * 3600;          // today 09:00 local
  if (tm.tm_hour >= 23) targetLocal += 24 * 3600;          // tomorrow 09:00 local
  return targetLocal - (int64_t)tzOffsetMin * 60;
}

// ---------- crypto ----------
static std::string toHex(const unsigned char* data, size_t len) {
  static const char* hex = "0123456789abcdef";
  std::string out;
  out.reserve(len * 2);
  for (size_t i = 0; i < len; i++) { out += hex[data[i] >> 4]; out += hex[data[i] & 15]; }
  return out;
}
static std::vector<unsigned char> fromHex(const std::string& s) {
  std::vector<unsigned char> out;
  for (size_t i = 0; i + 1 < s.size(); i += 2) {
    int a = hexVal(s[i]), b = hexVal(s[i + 1]);
    if (a < 0 || b < 0) break;
    out.push_back((unsigned char)(a * 16 + b));
  }
  return out;
}
std::string randomHex(size_t bytes) {
  std::vector<unsigned char> buf(bytes);
  if (RAND_bytes(buf.data(), (int)bytes) != 1) return "";
  return toHex(buf.data(), bytes);
}
std::string sha256Hex(const std::string& data) {
  unsigned char out[SHA256_DIGEST_LENGTH];
  SHA256((const unsigned char*)data.data(), data.size(), out);
  return toHex(out, sizeof(out));
}
std::string pbkdf2Hex(const std::string& password, const std::string& saltHex, int iterations) {
  auto salt = fromHex(saltHex);
  unsigned char out[32];
  PKCS5_PBKDF2_HMAC(password.data(), (int)password.size(), salt.data(), (int)salt.size(),
                    iterations, EVP_sha256(), (int)sizeof(out), out);
  return toHex(out, sizeof(out));
}
bool constTimeEq(const std::string& a, const std::string& b) {
  if (a.size() != b.size()) return false;
  unsigned char diff = 0;
  for (size_t i = 0; i < a.size(); i++) diff |= (unsigned char)(a[i] ^ b[i]);
  return diff == 0;
}

// ---------- JSON ----------
Json Json::array(std::vector<Json> v) { Json j; j.type = Type::Arr; j.arr = std::move(v); return j; }
Json Json::object(std::map<std::string, Json> v) { Json j; j.type = Type::Obj; j.obj = std::move(v); return j; }
const Json* Json::find(const std::string& key) const {
  if (type != Type::Obj) return nullptr;
  auto it = obj.find(key);
  return it == obj.end() ? nullptr : &it->second;
}
std::string Json::getStr(const std::string& key, const std::string& def) const {
  auto* p = find(key);
  return (p && p->type == Type::Str) ? p->s : def;
}
int64_t Json::getInt(const std::string& key, int64_t def) const {
  auto* p = find(key);
  if (!p) return def;
  if (p->type == Type::Num) return (int64_t)p->n;
  if (p->type == Type::Str) { try { return std::stoll(p->s); } catch (...) { return def; } }
  return def;
}
double Json::getNum(const std::string& key, double def) const {
  auto* p = find(key);
  if (!p) return def;
  if (p->type == Type::Num) return p->n;
  if (p->type == Type::Str) { try { return std::stod(p->s); } catch (...) { return def; } }
  return def;
}
bool Json::getBool(const std::string& key, bool def) const {
  auto* p = find(key);
  return (p && p->type == Type::Bool) ? p->b : def;
}

static void dumpInto(const Json& j, std::string& out) {
  switch (j.type) {
    case Json::Type::Null: out += "null"; break;
    case Json::Type::Bool: out += j.b ? "true" : "false"; break;
    case Json::Type::Num: {
      if (std::isfinite(j.n) && j.n == std::floor(j.n) && std::fabs(j.n) < 9e15) {
        char buf[32]; std::snprintf(buf, sizeof(buf), "%lld", (long long)j.n); out += buf;
      } else {
        char buf[40]; std::snprintf(buf, sizeof(buf), "%.10g", j.n); out += buf;
      }
      break;
    }
    case Json::Type::Str: {
      out += '"';
      for (unsigned char c : j.s) {
        switch (c) {
          case '"': out += "\\\""; break;
          case '\\': out += "\\\\"; break;
          case '\n': out += "\\n"; break;
          case '\r': out += "\\r"; break;
          case '\t': out += "\\t"; break;
          case '\b': out += "\\b"; break;
          case '\f': out += "\\f"; break;
          default:
            if (c < 0x20) { char buf[8]; std::snprintf(buf, sizeof(buf), "\\u%04x", c); out += buf; }
            else out += (char)c;
        }
      }
      out += '"';
      break;
    }
    case Json::Type::Arr: {
      out += '[';
      for (size_t i = 0; i < j.arr.size(); i++) { if (i) out += ','; dumpInto(j.arr[i], out); }
      out += ']';
      break;
    }
    case Json::Type::Obj: {
      out += '{';
      bool first = true;
      for (auto& [k, v] : j.obj) {
        if (!first) out += ',';
        first = false;
        dumpInto(Json(k), out);
        out += ':';
        dumpInto(v, out);
      }
      out += '}';
      break;
    }
  }
}
std::string Json::dump() const { std::string out; dumpInto(*this, out); return out; }

namespace {
struct Parser {
  const std::string& s;
  size_t i = 0;
  int depth = 0;
  void ws() { while (i < s.size() && std::isspace((unsigned char)s[i])) i++; }
  bool eat(char c) { ws(); if (i < s.size() && s[i] == c) { i++; return true; } return false; }
  std::optional<std::string> str() {
    ws();
    if (i >= s.size() || s[i] != '"') return std::nullopt;
    i++;
    std::string out;
    while (i < s.size()) {
      char c = s[i++];
      if (c == '"') return out;
      if (c == '\\') {
        if (i >= s.size()) return std::nullopt;
        char e = s[i++];
        switch (e) {
          case '"': out += '"'; break;
          case '\\': out += '\\'; break;
          case '/': out += '/'; break;
          case 'n': out += '\n'; break;
          case 'r': out += '\r'; break;
          case 't': out += '\t'; break;
          case 'b': out += '\b'; break;
          case 'f': out += '\f'; break;
          case 'u': {
            if (i + 4 > s.size()) return std::nullopt;
            unsigned cp = 0;
            for (int k = 0; k < 4; k++) { int v = hexVal(s[i++]); if (v < 0) return std::nullopt; cp = cp * 16 + (unsigned)v; }
            if (cp >= 0xD800 && cp <= 0xDBFF && i + 6 <= s.size() && s[i] == '\\' && s[i + 1] == 'u') {
              i += 2; unsigned lo = 0;
              for (int k = 0; k < 4; k++) { int v = hexVal(s[i++]); if (v < 0) return std::nullopt; lo = lo * 16 + (unsigned)v; }
              if (lo >= 0xDC00 && lo <= 0xDFFF) cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
            }
            if (cp < 0x80) out += (char)cp;
            else if (cp < 0x800) { out += (char)(0xC0 | (cp >> 6)); out += (char)(0x80 | (cp & 0x3F)); }
            else if (cp < 0x10000) { out += (char)(0xE0 | (cp >> 12)); out += (char)(0x80 | ((cp >> 6) & 0x3F)); out += (char)(0x80 | (cp & 0x3F)); }
            else { out += (char)(0xF0 | (cp >> 18)); out += (char)(0x80 | ((cp >> 12) & 0x3F)); out += (char)(0x80 | ((cp >> 6) & 0x3F)); out += (char)(0x80 | (cp & 0x3F)); }
            break;
          }
          default: return std::nullopt;
        }
      } else out += c;
    }
    return std::nullopt;
  }
  std::optional<Json> value() {
    if (++depth > 100) return std::nullopt;
    ws();
    std::optional<Json> r;
    if (i >= s.size()) r = std::nullopt;
    else if (s[i] == '{') {
      i++; Json j = Json::object();
      if (eat('}')) r = j;
      else {
        while (true) {
          auto k = str(); if (!k) { r = std::nullopt; break; }
          if (!eat(':')) { r = std::nullopt; break; }
          auto v = value(); if (!v) { r = std::nullopt; break; }
          j.obj[*k] = std::move(*v);
          if (eat('}')) { r = j; break; }
          if (!eat(',')) { r = std::nullopt; break; }
        }
      }
    } else if (s[i] == '[') {
      i++; Json j = Json::array();
      if (eat(']')) r = j;
      else {
        while (true) {
          auto v = value(); if (!v) { r = std::nullopt; break; }
          j.arr.push_back(std::move(*v));
          if (eat(']')) { r = j; break; }
          if (!eat(',')) { r = std::nullopt; break; }
        }
      }
    } else if (s[i] == '"') {
      auto v = str(); r = v ? std::optional<Json>(Json(*v)) : std::nullopt;
    } else if (s.compare(i, 4, "true") == 0) { i += 4; r = Json(true); }
    else if (s.compare(i, 5, "false") == 0) { i += 5; r = Json(false); }
    else if (s.compare(i, 4, "null") == 0) { i += 4; r = Json(); }
    else {
      size_t start = i;
      if (i < s.size() && (s[i] == '-' || s[i] == '+')) i++;
      bool any = false;
      while (i < s.size() && (std::isdigit((unsigned char)s[i]) || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '-' || s[i] == '+')) { i++; any = true; }
      if (!any) r = std::nullopt;
      else { try { r = Json(std::stod(s.substr(start, i - start))); } catch (...) { r = std::nullopt; } }
    }
    depth--;
    return r;
  }
};
}  // namespace

std::optional<Json> Json::parse(const std::string& text) {
  Parser p{text};
  auto v = p.value();
  if (!v) return std::nullopt;
  p.ws();
  if (p.i != text.size()) return std::nullopt;
  return v;
}

// ---------- SxxExx parsing ----------
ParsedName parseEpisodeName(const std::string& name) {
  ParsedName out;
  std::string low = toLower(name);
  // quality / voice hints anywhere in the name
  if (low.find("2160p") != std::string::npos || low.find("4k") != std::string::npos ||
      low.find("uhd") != std::string::npos) out.quality = "2160p";
  else if (low.find("1080p") != std::string::npos || low.find("1080i") != std::string::npos) out.quality = "1080p";
  else if (low.find("720p") != std::string::npos) out.quality = "720p";
  else if (low.find("480p") != std::string::npos) out.quality = "480p";
  else if (low.find("360p") != std::string::npos) out.quality = "360p";
  if (low.find("sub") != std::string::npos || name.find("субтитр") != std::string::npos) out.voiceHint = "sub";
  else if (low.find("dub") != std::string::npos || name.find("дубляж") != std::string::npos ||
           name.find("озвучк") != std::string::npos) out.voiceHint = "dub";

  std::smatch m;
  size_t tokenPos = std::string::npos;
  // S02E05, S02.E05, S02 E05, s2e5, optional -E06 / E06 tail
  static const std::regex reS(R"([Ss](\d{1,2})[\s._-]?[Ee](\d{1,3})(?:\s*[-–]\s*[Ee]?(\d{1,3})|[Ee](\d{1,3}))?)");
  // Season 2 Episode 5 / Сезон 2 Серия 5 (Cyrillic matched on original)
  static const std::regex reWords(R"((?:[Ss]eason|Сезон|сезон)\s*(\d{1,2})\D{0,12}?(?:[Ee]pisode|Серия|серия|Эпизод|эпизод)\s*(\d{1,3}))");
  // 2x05
  static const std::regex reX(R"((?:^|[\s._\-(\[])(\d{1,2})[xX](\d{1,3})(?:$|[\s._\-)\]]))");

  if (std::regex_search(name, m, reS)) {
    out.season = std::stoi(m[1].str());
    out.episode = std::stoi(m[2].str());
    if (m[3].matched) out.episodeEnd = std::stoi(m[3].str());
    else if (m[4].matched) out.episodeEnd = std::stoi(m[4].str());
    tokenPos = (size_t)m.position(0);
  } else if (std::regex_search(name, m, reWords)) {
    out.season = std::stoi(m[1].str());
    out.episode = std::stoi(m[2].str());
    tokenPos = (size_t)m.position(0);
  } else if (std::regex_search(name, m, reX)) {
    out.season = std::stoi(m[1].str());
    out.episode = std::stoi(m[2].str());
    tokenPos = (size_t)m.position(1);
  } else {
    return out;
  }
  if (out.season <= 0 || out.episode <= 0) return ParsedName{};
  if (out.episodeEnd != 0 && out.episodeEnd <= out.episode) out.episodeEnd = 0;
  out.ok = true;
  // title = text before token, separators -> spaces, strip trailing year/brackets junk
  std::string t = (tokenPos == std::string::npos) ? "" : name.substr(0, tokenPos);
  for (char& c : t) if (c == '.' || c == '_' || c == '-') c = ' ';
  t = trim(t);
  while (!t.empty() && (t.back() == '(' || t.back() == '[' || t.back() == ' ')) t.pop_back();
  out.title = trim(t);
  return out;
}

std::string sanitizeFilename(const std::string& s) {
  std::string out;
  for (unsigned char c : s) {
    if (c < 0x20 || c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' ||
        c == '<' || c == '>' || c == '|') out += '_';
    else out += (char)c;
  }
  out = trim(out);
  return out.empty() ? "episode" : out;
}

std::string extractFirstUrl(const std::string& text) {
  size_t pos = std::string::npos;
  for (const char* scheme : {"https://", "http://"}) {
    size_t at = text.find(scheme);
    if (at != std::string::npos && (pos == std::string::npos || at < pos)) pos = at;
  }
  if (pos == std::string::npos) return "";
  size_t end = pos;
  while (end < text.size() && !std::isspace((unsigned char)text[end]) &&
         text[end] != '"' && text[end] != '<' && text[end] != '>')
    end++;
  std::string url = text.substr(pos, end - pos);
  while (!url.empty() && std::string(").,;!?]").find(url.back()) != std::string::npos)
    url.pop_back();
  // Need a host after the scheme, not just "https://".
  size_t host = url.find("://");
  return (host != std::string::npos && url.size() > host + 3) ? url : "";
}

}  // namespace serii
