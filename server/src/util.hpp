#pragma once
#include <cstdint>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <vector>

namespace serii {

// ---------- strings / time ----------
std::string trim(const std::string& s);
std::string toLower(std::string s);
bool startsWith(const std::string& s, const std::string& p);
std::vector<std::string> split(const std::string& s, char delim);
std::string urlDecode(const std::string& s);
std::string urlEncode(const std::string& s);
std::map<std::string, std::string> parseQuery(const std::string& q);
int64_t nowSec();
std::string isoUtc(int64_t epoch);
int localHour(int64_t epoch, int tzOffsetMin);          // hour in configured tz
std::string localDayKey(int64_t epoch, int tzOffsetMin); // YYYY-MM-DD in tz
bool isQuietHour(int hour);                              // 23:00-08:59
int64_t nextNonQuiet(int64_t epoch, int tzOffsetMin);    // epoch itself, or next 09:00 local

// ---------- crypto (OpenSSL; no secrets in code, tokens come from env) ----------
std::string randomHex(size_t bytes);
std::string sha256Hex(const std::string& data);
std::string pbkdf2Hex(const std::string& password, const std::string& saltHex, int iterations);
bool constTimeEq(const std::string& a, const std::string& b);

// ---------- minimal JSON ----------
struct Json {
  enum class Type { Null, Bool, Num, Str, Arr, Obj };
  Type type = Type::Null;
  bool b = false;
  double n = 0;
  std::string s;
  std::vector<Json> arr;
  std::map<std::string, Json> obj;

  Json() = default;
  Json(std::nullptr_t) {}
  Json(bool v) : type(Type::Bool), b(v) {}
  Json(int v) : type(Type::Num), n(v) {}
  Json(int64_t v) : type(Type::Num), n((double)v) {}
  Json(double v) : type(Type::Num), n(v) {}
  Json(const char* v) : type(Type::Str), s(v) {}
  Json(const std::string& v) : type(Type::Str), s(v) {}

  static Json array(std::vector<Json> v = {});
  static Json object(std::map<std::string, Json> v = {});
  static std::optional<Json> parse(const std::string& text);
  std::string dump() const;

  const Json* find(const std::string& key) const;
  std::string getStr(const std::string& key, const std::string& def = "") const;
  int64_t getInt(const std::string& key, int64_t def = 0) const;
  double getNum(const std::string& key, double def = 0) const;
  bool getBool(const std::string& key, bool def = false) const;
  bool isObj() const { return type == Type::Obj; }
  bool isArr() const { return type == Type::Arr; }
};

// ---------- episode filename / caption parsing ----------
// Rules (documented in README):
//   S02E05, s2e5, S02.E05, S02 E05, 2x05, Season 2 Episode 5, Сезон 2 Серия 5
//   S02E05-E06 / S02E05E06 -> episode=5, episodeEnd=6 (range, stored as first)
//   quality: 2160p/4K/UHD, 1080p, 720p, 480p, 360p
//   voice hints: dub/дубляж, sub/субтитры, озвучка names kept verbatim if given by caller
//   title = text before the SxxExx token, separators . _ - turned into spaces.
struct ParsedName {
  bool ok = false;
  std::string title;
  int season = 0;
  int episode = 0;
  int episodeEnd = 0;  // 0 = single episode
  std::string quality; // "1080p" etc, empty if unknown
  std::string voiceHint; // "dub" | "sub" | ""
};
ParsedName parseEpisodeName(const std::string& name);

std::string sanitizeFilename(const std::string& s);

// First http(s) URL in free text (Telegram message with a link to an episode).
// Trailing punctuation/brackets are stripped; empty string when there is none.
std::string extractFirstUrl(const std::string& text);

}  // namespace serii
