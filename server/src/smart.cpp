#include "smart.hpp"

#include <algorithm>
#include <cmath>
#include <set>

namespace serii::smart {
namespace {

// ---- tiny UTF-8 helpers (EN/RU only, invalid bytes pass through) ----
uint32_t decodeAt(const std::string& s, size_t i, size_t& len) {
  unsigned char c = (unsigned char)s[i];
  if (c < 0x80) { len = 1; return c; }
  if ((c & 0xE0) == 0xC0 && i + 1 < s.size()) {
    len = 2;
    return ((c & 0x1F) << 6) | ((unsigned char)s[i + 1] & 0x3F);
  }
  if ((c & 0xF0) == 0xE0 && i + 2 < s.size()) {
    len = 3;
    return ((c & 0x0F) << 12) | (((unsigned char)s[i + 1] & 0x3F) << 6) |
           ((unsigned char)s[i + 2] & 0x3F);
  }
  if ((c & 0xF8) == 0xF0 && i + 3 < s.size()) {
    len = 4;
    return ((c & 0x07) << 18) | (((unsigned char)s[i + 1] & 0x3F) << 12) |
           (((unsigned char)s[i + 2] & 0x3F) << 6) | ((unsigned char)s[i + 3] & 0x3F);
  }
  len = 1;
  return c;
}
void encode(std::string& out, uint32_t cp) {
  if (cp < 0x80) out += (char)cp;
  else if (cp < 0x800) {
    out += (char)(0xC0 | (cp >> 6));
    out += (char)(0x80 | (cp & 0x3F));
  } else if (cp < 0x10000) {
    out += (char)(0xE0 | (cp >> 12));
    out += (char)(0x80 | ((cp >> 6) & 0x3F));
    out += (char)(0x80 | (cp & 0x3F));
  } else {
    out += (char)(0xF0 | (cp >> 18));
    out += (char)(0x80 | ((cp >> 12) & 0x3F));
    out += (char)(0x80 | ((cp >> 6) & 0x3F));
    out += (char)(0x80 | (cp & 0x3F));
  }
}
uint32_t lowerCp(uint32_t cp) {
  if (cp >= 'A' && cp <= 'Z') return cp + 32;
  if (cp >= 0x0410 && cp <= 0x042F) return cp + 0x20;  // А-Я -> а-я
  if (cp == 0x0401 || cp == 0x0451) return 0x0435;     // Ё/ё -> е
  return cp;
}
bool isAlnumCp(uint32_t cp) {
  return (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9') ||
         (cp >= 0x0430 && cp <= 0x044F);
}
bool isDigit(char c) { return c >= '0' && c <= '9'; }
bool boundaryBefore(const std::string& s, size_t i) {
  if (i == 0) return true;
  unsigned char c = (unsigned char)s[i - 1];
  return !(c >= 'a' && c <= 'z') && !isDigit((char)c) && c < 0x80;
}
// Reads 1..maxDigits digits at i; returns value or -1, advances i.
int readNum(const std::string& s, size_t& i, int maxDigits = 3) {
  size_t start = i;
  int v = 0;
  while (i < s.size() && isDigit(s[i]) && (int)(i - start) < maxDigits) {
    v = v * 10 + (s[i] - '0');
    i++;
  }
  if (i == start) return -1;
  if (i < s.size() && isDigit(s[i])) return -1;  // longer number: not ours
  return v;
}
void skipSep(const std::string& s, size_t& i) {
  while (i < s.size() && (s[i] == ' ' || s[i] == '.' || s[i] == '_' || s[i] == '-' ||
                          s[i] == ':' || s[i] == '\t'))
    i++;
}
bool wordAt(const std::string& low, size_t i, const char* word) {
  size_t n = std::string(word).size();
  if (low.compare(i, n, word) != 0) return false;
  size_t after = i + n;
  if (after < low.size()) {
    size_t len;
    if (isAlnumCp(decodeAt(low, after, len))) return false;
  }
  return true;
}
size_t findWord(const std::string& low, const char* word, size_t from = 0) {
  for (size_t i = from; i < low.size(); i++)
    if (boundaryBefore(low, i) && wordAt(low, i, word)) return i;
  return std::string::npos;
}
std::string collapseSpaces(const std::string& s) {
  std::string out;
  bool space = true;
  for (size_t i = 0; i < s.size();) {
    size_t len;
    uint32_t cp = decodeAt(s, i, len);
    if (cp == ' ' || cp == '\t' || cp == '\n' || cp == '\r') {
      if (!space) { out += ' '; space = true; }
    } else {
      out.append(s, i, len);
      space = false;
    }
    i += len;
  }
  return trim(out);
}
bool isJunkToken(const std::string& lowTok) {
  static const char* junk[] = {
      "web", "dl", "webdl", "webrip", "hdrip", "bdrip", "bluray", "blu", "ray",
      "hdtv", "dvdrip", "cam", "ts", "x264", "x265", "h264", "h265", "hevc",
      "avc", "aac", "ac3", "dts", "mp4", "mkv", "avi", "mov", "2160p", "1440p",
      "1080p", "1080i", "720p", "540p", "480p", "360p", "4k", "uhd", "hdr",
      "hdr10", "sdr", "10bit", "proper", "repack", "extended", "remux",
      "dub", "sub", "subs", "дубляж", "субтитры", "озвучка", "многоголосый",
      "многоголосая", "авторская", "любительская", "профессиональная",
      "сезон", "серия", "серии", "season", "episode", "episodes", "часть",
      "выпуск", "финал", "final", "complete", "полный", "все", "серии",
  };
  for (auto* j : junk)
    if (lowTok == j) return true;
  return false;
}
// Cleans a title fragment: brackets out, ._- -> space, release junk out.
std::string cleanTitle(const std::string& raw, bool dropYear = true) {
  std::string noBrackets;
  int depth = 0;
  for (char c : raw) {
    if (c == '[' || c == '(' || c == '{') depth++;
    else if (c == ']' || c == ')' || c == '}') { if (depth > 0) depth--; }
    else if (depth == 0) noBrackets += (c == '.' || c == '_' || c == '-') ? ' ' : c;
  }
  std::string out;
  for (auto& tok : split(collapseSpaces(noBrackets), ' ')) {
    std::string low = lowerUtf8(tok);
    // strip surrounding quotes/punct from the token
    while (!tok.empty() && std::string(",;:!?\"'").find(tok.front()) != std::string::npos)
      tok.erase(tok.begin());
    while (!tok.empty() && std::string(",;:!?\"'").find(tok.back()) != std::string::npos)
      tok.pop_back();
    if (tok.empty() || isJunkToken(lowerUtf8(tok))) continue;
    bool allDigits = true;
    for (char c : tok) allDigits = allDigits && isDigit(c);
    if (dropYear && allDigits && tok.size() == 4) {
      int y = std::stoi(tok);
      if (y >= 1920 && y <= 2035) continue;
    }
    if (!out.empty()) out += ' ';
    out += tok;
    (void)low;
  }
  return trim(out);
}
int extractYear(const std::string& low) {
  for (size_t i = 0; i + 4 <= low.size(); i++) {
    if (!boundaryBefore(low, i) || !isDigit(low[i])) continue;
    size_t j = i;
    int v = readNum(low, j, 4);
    if (v >= 1920 && v <= 2035 && j - i == 4) return v;
  }
  return 0;
}

struct Span { size_t begin = 0, end = 0; int season = 0, episode = 0, episodeEnd = 0;
              const char* how = ""; int confidence = 0; };

// Manual SxxExx / 2x05 scan (no regex): returns span in the lowered string.
bool findSxxExx(const std::string& low, Span& sp) {
  for (size_t i = 0; i < low.size(); i++) {
    if (low[i] != 's' || !boundaryBefore(low, i)) continue;
    size_t j = i + 1;
    int season = readNum(low, j, 2);
    if (season <= 0) continue;
    size_t k = j;
    skipSep(low, k);
    if (k >= low.size() || low[k] != 'e') continue;
    k++;
    int ep = readNum(low, k, 3);
    if (ep <= 0) continue;
    sp = {i, k, season, ep, 0, "sxxexx", 95};
    // range tail: -E06 / –06 / E06
    size_t t = k;
    while (t < low.size() && low[t] == ' ') t++;
    size_t u = t;
    if (u < low.size() && (low[u] == '-' || low.compare(u, 3, "–") == 0)) {
      u += (low[u] == '-') ? 1 : 3;
      while (u < low.size() && low[u] == ' ') u++;
      if (u < low.size() && low[u] == 'e') u++;
      size_t v = u;
      int end = readNum(low, v, 3);
      if (end > ep && end - ep <= 50) { sp.episodeEnd = end; sp.end = v; }
    } else if (t < low.size() && low[t] == 'e') {
      size_t v = t + 1;
      int end = readNum(low, v, 3);
      if (end > ep && end - ep <= 50) { sp.episodeEnd = end; sp.end = v; }
    }
    return true;
  }
  // 2x05
  for (size_t i = 0; i < low.size(); i++) {
    if (!isDigit(low[i]) || !boundaryBefore(low, i)) continue;
    size_t j = i;
    int season = readNum(low, j, 2);
    if (season <= 0 || season > 30) continue;
    if (j >= low.size() || (low[j] != 'x' && low.compare(j, 2, "х") != 0)) continue;
    size_t k = j + ((low[j] == 'x') ? 1 : 2);
    int ep = readNum(low, k, 3);
    if (ep <= 0) continue;
    // reject resolutions like 1920x1080 (season would be 4 digits: readNum
    // already refuses) and 16x9 aspect-ish tails followed by more digits
    sp = {i, k, season, ep, 0, "nxnn", 88};
    return true;
  }
  return false;
}

// "сезон 2 серия 5" / "2 сезон 5 серия" / "season 2 episode 5" /
// "серии 5-6" / "серия 5" / "episode 5" / "ep05" / "5 серия" / "часть 5"
bool findWords(const std::string& low, Span& sp) {
  auto numAfter = [&](size_t pos, size_t wordLen, int& val, size_t& end) {
    size_t j = pos + wordLen;
    skipSep(low, j);
    if (j < low.size() && low[j] == '#') j++;
    val = readNum(low, j, 3);
    end = j;
    return val > 0;
  };
  const char* seasonWords[] = {"сезон", "season", "сезона"};
  const char* episodeWords[] = {"серия", "серии", "серию", "episode", "эпизод", "ep"};
  for (auto* sw : seasonWords) {
    size_t at = findWord(low, sw);
    if (at == std::string::npos) continue;
    int season; size_t end;
    if (!numAfter(at, std::string(sw).size(), season, end)) continue;
    for (auto* ew : episodeWords) {
      size_t eat = findWord(low, ew, end);
      if (eat == std::string::npos || eat - end > 24) continue;
      int ep; size_t eend;
      if (!numAfter(eat, std::string(ew).size(), ep, eend)) continue;
      if (season > 30 || ep > 300) continue;
      sp = {at, eend, season, ep, 0, "season_episode_words", 92};
      return true;
    }
  }
  // "2 сезон, 5 серия": number before the word
  for (size_t i = 0; i < low.size(); i++) {
    if (!isDigit(low[i]) || !boundaryBefore(low, i)) continue;
    size_t j = i;
    int season = readNum(low, j, 2);
    if (season <= 0) continue;
    size_t k = j;
    while (k < low.size() && low[k] == ' ') k++;
    bool seasonWord = false;
    size_t wlen = 0;
    for (auto* sw : seasonWords)
      if (wordAt(low, k, sw)) { seasonWord = true; wlen = std::string(sw).size(); }
    if (!seasonWord) continue;
    size_t after = k + wlen;
    for (auto* ew : episodeWords) {
      size_t eat = findWord(low, ew, after);
      if (eat == std::string::npos || eat - after > 24) continue;
      int ep; size_t eend;
      // "5 серия" form inside the tail
      size_t m = after;
      skipSep(low, m);
      size_t mm = m;
      int epBefore = readNum(low, mm, 3);
      size_t n = mm;
      while (n < low.size() && low[n] == ' ') n++;
      if (epBefore > 0 && wordAt(low, n, ew)) {
        sp = {i, n + std::string(ew).size(), season, epBefore, 0,
              "season_episode_words", 90};
        return true;
      }
      if (!numAfter(eat, std::string(ew).size(), ep, eend)) continue;
      sp = {i, eend, season, ep, 0, "season_episode_words", 90};
      return true;
    }
  }
  // episode only: season defaults to 1, lower confidence
  for (auto* ew : {"серии", "серия", "серию", "episode", "эпизод", "выпуск", "часть"}) {
    size_t at = findWord(low, ew);
    if (at == std::string::npos) continue;
    int ep; size_t end;
    if (!numAfter(at, std::string(ew).size(), ep, end)) continue;
    sp = {at, end, 1, ep, 0, "episode_only", 68};
    size_t t = end;
    while (t < low.size() && low[t] == ' ') t++;
    if (t < low.size() && (low[t] == '-' || low.compare(t, 3, "–") == 0)) {
      size_t u = t + ((low[t] == '-') ? 1 : 3);
      while (u < low.size() && low[u] == ' ') u++;
      size_t v = u;
      int e2 = readNum(low, v, 3);
      if (e2 > ep && e2 - ep <= 50) { sp.episodeEnd = e2; sp.end = v; }
    }
    return true;
  }
  // "ep05" glued
  size_t at = findWord(low, "ep");
  if (at == std::string::npos) {
    for (size_t i = 0; i + 2 < low.size(); i++)
      if (low.compare(i, 2, "ep") == 0 && boundaryBefore(low, i) && isDigit(low[i + 2])) {
        at = i;
        break;
      }
  }
  if (at != std::string::npos) {
    int ep; size_t end;
    if (numAfter(at, 2, ep, end)) {
      sp = {at, end, 1, ep, 0, "episode_only", 62};
      return true;
    }
  }
  // "5 серия" (number first, no season anywhere)
  for (size_t i = 0; i < low.size(); i++) {
    if (!isDigit(low[i]) || !boundaryBefore(low, i)) continue;
    size_t j = i;
    int ep = readNum(low, j, 3);
    if (ep <= 0) continue;
    size_t k = j;
    while (k < low.size() && low[k] == ' ') k++;
    for (auto* ew : {"серия", "серии", "эпизод", "выпуск", "часть"})
      if (wordAt(low, k, ew)) {
        sp = {i, k + std::string(ew).size(), 1, ep, 0, "episode_only", 66};
        return true;
      }
  }
  return false;
}

// Anime-style absolute number: "Название - 105", "Название [105]",
// "Название 105 [1080p]". Year/quality numbers are excluded; low conf.
bool findAbsolute(const std::string& low, Span& sp) {
  for (size_t i = 0; i < low.size(); i++) {
    if (!isDigit(low[i]) || !boundaryBefore(low, i)) continue;
    size_t j = i;
    int v = readNum(low, j, 4);
    if (v <= 0 || v > 999) continue;
    if (v >= 1920 && v <= 2035) continue;                    // year
    if (v == 360 || v == 480 || v == 540 || v == 720 || v == 1080 ||
        v == 1440 || v == 2160) continue;                    // quality
    // must be preceded by " - " / "[" or followed by bracket/end junk
    std::string before = trim(low.substr(0, i));
    bool dashed = !before.empty() && (before.back() == '-' || before.back() == '[' ||
                                      before.back() == '(');
    std::string after = trim(low.substr(j));
    bool tailJunk = after.empty() || after[0] == '[' || after[0] == '(' ||
                    after[0] == '.' ;
    if (!dashed && !tailJunk) continue;
    if (before.empty()) continue;
    sp = {i, j, 1, v, 0, "absolute_number", dashed ? 58 : 50};
    return true;
  }
  return false;
}

const std::pair<const char*, const char*> kStudios[] = {
    {"lostfilm", "LostFilm"}, {"newstudio", "NewStudio"},
    {"кубик в кубе", "Кубик в Кубе"}, {"anilibria", "AniLibria"},
    {"anidub", "AniDub"}, {"shiza", "Shiza Project"},
    {"hdrezka", "HDrezka"}, {"rezka", "HDrezka"},
    {"jaskier", "Jaskier"}, {"alexfilm", "AlexFilm"},
    {"baibako", "BaibaKo"}, {"coldfilm", "ColdFilm"},
    {"amedia", "Amedia"}, {"tvshows", "TVShows"},
    {"кравец", "Кравец"}, {"гаврилов", "Гаврилов"},
};

}  // namespace

std::string lowerUtf8(const std::string& s) {
  std::string out;
  out.reserve(s.size());
  for (size_t i = 0; i < s.size();) {
    size_t len;
    uint32_t cp = decodeAt(s, i, len);
    encode(out, lowerCp(cp));
    i += len;
  }
  return out;
}
std::string normalizeKey(const std::string& s) {
  std::string low = lowerUtf8(s.substr(0, kMaxNameBytes * 2));
  std::string out;
  bool space = true;
  for (size_t i = 0; i < low.size();) {
    size_t len;
    uint32_t cp = decodeAt(low, i, len);
    if (isAlnumCp(cp)) {
      out.append(low, i, len);
      space = false;
    } else if (!space) {
      out += ' ';
      space = true;
    }
    i += len;
  }
  return trim(out);
}
std::string translitKey(const std::string& s) {
  static const std::map<uint32_t, const char*> table = {
      {0x0430,"a"},{0x0431,"b"},{0x0432,"v"},{0x0433,"g"},{0x0434,"d"},
      {0x0435,"e"},{0x0436,"zh"},{0x0437,"z"},{0x0438,"i"},{0x0439,"y"},
      {0x043A,"k"},{0x043B,"l"},{0x043C,"m"},{0x043D,"n"},{0x043E,"o"},
      {0x043F,"p"},{0x0440,"r"},{0x0441,"s"},{0x0442,"t"},{0x0443,"u"},
      {0x0444,"f"},{0x0445,"h"},{0x0446,"ts"},{0x0447,"ch"},{0x0448,"sh"},
      {0x0449,"sch"},{0x044A,""},{0x044B,"y"},{0x044C,""},{0x044D,"e"},
      {0x044E,"yu"},{0x044F,"ya"}};
  std::string key = normalizeKey(s);
  std::string out;
  for (size_t i = 0; i < key.size();) {
    size_t len;
    uint32_t cp = decodeAt(key, i, len);
    auto it = table.find(cp);
    if (it != table.end()) out += it->second;
    else out.append(key, i, len);
    i += len;
  }
  return out;
}
std::vector<std::string> tokens(const std::string& s, size_t maxTokens) {
  std::vector<std::string> out;
  for (auto& t : split(normalizeKey(s), ' ')) {
    if (t.size() < 2) continue;
    out.push_back(t);
    if (out.size() >= maxTokens) break;
  }
  return out;
}
double titleSimilarity(const std::string& a, const std::string& b) {
  std::string ka = normalizeKey(a), kb = normalizeKey(b);
  if (ka.empty() || kb.empty()) return 0;
  if (ka == kb || translitKey(a) == translitKey(b)) return 1.0;
  auto ta = tokens(a), tb = tokens(b);
  std::set<std::string> sa(ta.begin(), ta.end()), sb(tb.begin(), tb.end());
  size_t inter = 0;
  for (auto& t : sa) inter += sb.count(t) ? 1 : 0;
  double jaccard = (sa.empty() && sb.empty())
                       ? 0
                       : (double)inter / (double)(sa.size() + sb.size() - inter);
  // Bounded Levenshtein on codepoints (titles are short; cap at 80 cp).
  auto cps = [](const std::string& s) {
    std::vector<uint32_t> v;
    for (size_t i = 0; i < s.size() && v.size() < 80;) {
      size_t len;
      v.push_back(decodeAt(s, i, len));
      i += len;
    }
    return v;
  };
  auto va = cps(ka), vb = cps(kb);
  std::vector<int> prev(vb.size() + 1), cur(vb.size() + 1);
  for (size_t j = 0; j <= vb.size(); j++) prev[j] = (int)j;
  for (size_t i = 1; i <= va.size(); i++) {
    cur[0] = (int)i;
    for (size_t j = 1; j <= vb.size(); j++)
      cur[j] = std::min({prev[j] + 1, cur[j - 1] + 1,
                         prev[j - 1] + (va[i - 1] == vb[j - 1] ? 0 : 1)});
    std::swap(prev, cur);
  }
  double lev = 1.0 - (double)prev[vb.size()] /
                         (double)std::max<size_t>(1, std::max(va.size(), vb.size()));
  return std::max(jaccard, 0.10 * jaccard + 0.90 * lev);
}

// ---------------- parsing ----------------
SmartParse parseTitle(const std::string& rawName) {
  SmartParse p;
  std::string name = trim(rawName.substr(0, kMaxNameBytes));
  if (name.empty()) { p.kind = "unknown"; p.reasons.push_back("empty"); return p; }
  std::string low = lowerUtf8(name);
  p.year = extractYear(low);
  // quality / source / voice anywhere in the name
  auto has = [&](const char* w) { return low.find(w) != std::string::npos; };
  if (has("2160p") || has("4k") || has("uhd")) p.quality = "2160p";
  else if (has("1440p")) p.quality = "1440p";
  else if (has("1080p") || has("1080i") || has("fullhd") || has("full hd")) p.quality = "1080p";
  else if (has("720p")) p.quality = "720p";
  else if (has("540p")) p.quality = "540p";
  else if (has("480p")) p.quality = "480p";
  else if (has("360p")) p.quality = "360p";
  if (has("web-dl") || has("webdl") || has("web dl")) p.source = "WEB-DL";
  else if (has("webrip") || has("web-rip")) p.source = "WEBRip";
  else if (has("bdrip")) p.source = "BDRip";
  else if (has("bluray") || has("blu-ray") || has("bdremux") || has("remux")) p.source = "BluRay";
  else if (has("hdrip")) p.source = "HDRip";
  else if (has("hdtv")) p.source = "HDTV";
  else if (has("dvdrip")) p.source = "DVDRip";
  else if (has("camrip") || findWord(low, "cam") != std::string::npos) p.source = "CAM";
  for (auto& [needle, studio] : kStudios)
    if (has(needle)) { p.voiceStudio = studio; break; }
  if (has("субтитр") || findWord(low, "sub") != std::string::npos ||
      findWord(low, "subs") != std::string::npos)
    p.voiceHint = "sub";
  else if (has("дубляж") || has("озвучк") || has("многоголос") ||
           findWord(low, "dub") != std::string::npos || !p.voiceStudio.empty())
    p.voiceHint = "dub";

  Span sp;
  bool found = findSxxExx(low, sp) || findWords(low, sp);
  if (!found) {
    // Fall back to the original parser (covers its regex-only corners).
    ParsedName base = parseEpisodeName(name);
    if (base.ok) {
      p.ok = true;
      p.kind = "series";
      p.title = cleanTitle(base.title);
      p.season = base.season;
      p.episode = base.episode;
      p.episodeEnd = base.episodeEnd;
      p.confidence = 90;
      p.reasons.push_back("base_parser");
    } else if (findAbsolute(low, sp)) {
      found = true;
    }
  }
  if (found) {
    p.ok = true;
    p.kind = "series";
    p.season = sp.season;
    p.episode = sp.episode;
    p.episodeEnd = sp.episodeEnd;
    p.confidence = sp.confidence;
    p.reasons.push_back(sp.how);
    p.title = cleanTitle(name.substr(0, sp.begin));
    // Episode title: tail after the token, minus release junk.
    if (sp.end < name.size()) {
      std::string tail = cleanTitle(name.substr(sp.end));
      // A tail that is only a studio/year/junk was already stripped; a real
      // episode title has at least one word of length >= 3 and is not the
      // studio name alone.
      bool real = false;
      for (auto& t : split(tail, ' '))
        if (t.size() >= 3 && lowerUtf8(t) != lowerUtf8(p.voiceStudio)) real = true;
      if (real && normalizeKey(tail) != normalizeKey(p.voiceStudio))
        p.episodeTitle = tail;
    }
  } else if (!p.ok) {
    // No episode marker: film if it carries a year/quality/source, else
    // unknown. Title is still cleaned for catalog matching.
    p.title = cleanTitle(name);
    if (p.year > 0 || !p.quality.empty() || !p.source.empty()) {
      p.ok = true;
      p.kind = "film";
      p.confidence = p.year > 0 ? 72 : 60;
      p.reasons.push_back("film_no_episode_marker");
    } else {
      p.kind = "unknown";
      p.confidence = p.title.empty() ? 0 : 35;
      p.reasons.push_back("no_episode_marker");
    }
  }
  if (p.title.empty() && p.ok) {
    p.confidence = std::min(p.confidence, 45);
    p.reasons.push_back("title_missing");
  }
  if (!p.quality.empty()) p.reasons.push_back("quality:" + p.quality);
  if (!p.voiceStudio.empty()) p.reasons.push_back("studio:" + p.voiceStudio);
  p.normalizedTitle = normalizeKey(p.title);
  p.needsReview = !p.ok || p.confidence < 70 || p.title.empty();
  return p;
}

SmartParse applyCorrections(SmartParse p, const std::string& rawName,
                            const std::vector<Correction>& corrections) {
  std::string rawKey = normalizeKey(rawName);
  for (auto& c : corrections) {
    bool exactName = c.rawKey == rawKey;
    bool exactTitle = c.field == "title" && !p.normalizedTitle.empty() &&
                      c.rawKey == p.normalizedTitle;
    bool fuzzyTitle = c.field == "title" && c.count >= 2 &&
                      !p.title.empty() && titleSimilarity(p.title, c.rawKey) >= 0.85;
    if (!exactName && !exactTitle && !fuzzyTitle) continue;
    try {
      if (c.field == "title" && !c.value.empty()) {
        if (normalizeKey(c.value) != p.normalizedTitle) {
          p.title = c.value;
          p.normalizedTitle = normalizeKey(c.value);
          p.reasons.push_back("learned_title");
        }
      } else if (exactName && c.field == "season") {
        p.season = std::stoi(c.value); p.reasons.push_back("learned_season");
      } else if (exactName && c.field == "episode") {
        p.episode = std::stoi(c.value); p.reasons.push_back("learned_episode");
      } else if (exactName && c.field == "quality") {
        p.quality = c.value; p.reasons.push_back("learned_quality");
      } else if (exactName && c.field == "voice") {
        p.voiceStudio = c.value; p.voiceHint = "dub";
        p.reasons.push_back("learned_voice");
      } else {
        continue;
      }
    } catch (...) { continue; }
    if (p.season > 0 && p.episode > 0) { p.ok = true; p.kind = "series"; }
    // Each confirmed correction is strong evidence, but never absolute.
    p.confidence = std::min(99, std::max(p.confidence, 80 + std::min(15, c.count * 3)));
  }
  p.needsReview = !p.ok || p.confidence < 70 || p.title.empty();
  return p;
}

Json parseToJson(const SmartParse& p) {
  Json j = Json::object();
  j.obj["ok"] = Json(p.ok);
  j.obj["kind"] = Json(p.kind);
  j.obj["title"] = Json(p.title);
  j.obj["normalized_title"] = Json(p.normalizedTitle);
  j.obj["episode_title"] = Json(p.episodeTitle);
  j.obj["season"] = Json((int64_t)p.season);
  j.obj["episode"] = Json((int64_t)p.episode);
  j.obj["episode_end"] = Json((int64_t)p.episodeEnd);
  j.obj["year"] = Json((int64_t)p.year);
  j.obj["quality"] = Json(p.quality);
  j.obj["source"] = Json(p.source);
  j.obj["voice_hint"] = Json(p.voiceHint);
  j.obj["voice_studio"] = Json(p.voiceStudio);
  j.obj["confidence"] = Json((int64_t)p.confidence);
  j.obj["needs_review"] = Json(p.needsReview);
  Json reasons = Json::array();
  for (auto& r : p.reasons) reasons.arr.push_back(Json(r));
  j.obj["reasons"] = reasons;
  return j;
}

// ---------------- chapters ----------------
namespace {
// Finds h:mm:ss / mm:ss (mm may exceed 59) at or after `from`.
bool findTime(const std::string& s, size_t from, size_t& begin, size_t& end,
              int64_t& sec) {
  for (size_t i = from; i < s.size(); i++) {
    if (!isDigit(s[i])) continue;
    if (i > 0 && (isDigit(s[i - 1]) || s[i - 1] == ':')) continue;
    size_t j = i;
    int a = readNum(s, j, 3);
    if (a < 0 || j >= s.size() || s[j] != ':') continue;
    size_t k = j + 1;
    if (k + 2 > s.size() || !isDigit(s[k]) || !isDigit(s[k + 1])) continue;
    int b = (s[k] - '0') * 10 + (s[k + 1] - '0');
    if (b > 59) continue;
    size_t e = k + 2;
    int64_t total;
    if (e < s.size() && s[e] == ':' && e + 2 < s.size() && isDigit(s[e + 1]) &&
        isDigit(s[e + 2])) {
      int c = (s[e + 1] - '0') * 10 + (s[e + 2] - '0');
      if (c > 59 || b > 59) continue;
      total = (int64_t)a * 3600 + b * 60 + c;
      e += 3;
    } else {
      total = (int64_t)a * 60 + b;
    }
    // fractional seconds ".500" / ",5"
    if (e < s.size() && (s[e] == '.' || s[e] == ',') && e + 1 < s.size() &&
        isDigit(s[e + 1])) {
      e++;
      while (e < s.size() && isDigit(s[e])) e++;
    }
    begin = i; end = e; sec = total;
    return true;
  }
  return false;
}
std::string chapterKind(const std::string& lowTitle, int& season, int& episode) {
  season = 0; episode = 0;
  SmartParse p = parseTitle(lowTitle);
  if (p.ok && p.kind == "series" && p.episode > 0) {
    season = p.season; episode = p.episode;
    return "episode";
  }
  auto has = [&](const char* w) { return lowTitle.find(w) != std::string::npos; };
  if (has("опенинг") || has("opening") || has("intro") || has("интро") ||
      has("заставка") || has("начало"))
    return "intro";
  if (has("эндинг") || has("ending") || has("outro") || has("аутро"))
    return "outro";
  if (has("титры") || has("credits") || has("конец") || has("финал серии"))
    return "credits";
  if (has("ранее") || has("в предыдущих") || has("recap") || has("предыстори"))
    return "recap";
  if (has("трейлер") || has("trailer") || has("тизер") || has("анонс"))
    return "trailer";
  if (has("реклама") || has("спонсор") || has("ad ") || has("промокод"))
    return "ad";
  if (has("часть") || has("part") || has("глава") || has("chapter"))
    return "part";
  return "unknown";
}
}  // namespace

std::vector<Chapter> parseChapters(const std::string& text, int64_t durationSec) {
  std::vector<Chapter> out;
  std::string capped = text.substr(0, kMaxChapterTextBytes);
  bool wasSorted = true;
  int64_t lastStart = -1;
  for (auto& lineRaw : split(capped, '\n')) {
    if (out.size() >= kMaxChapters) break;
    std::string line = trim(lineRaw);
    if (line.empty()) continue;
    size_t b, e;
    int64_t start;
    if (!findTime(line, 0, b, e, start)) continue;
    // A timecode buried deep in prose is usually not a chapter marker.
    if (b > 24) continue;
    Chapter ch;
    ch.startSec = start;
    ch.confidence = 90;
    size_t titleFrom = e;
    // explicit range "12:34-23:45 Название" / "12:34 – 23:45"
    size_t probe = e;
    while (probe < line.size() && line[probe] == ' ') probe++;
    size_t dashLen = 0;
    if (probe < line.size() && line[probe] == '-') dashLen = 1;
    else if (line.compare(probe, 3, "–") == 0 || line.compare(probe, 3, "—") == 0)
      dashLen = 3;
    if (dashLen) {
      size_t b2, e2;
      int64_t endSec;
      if (findTime(line, probe + dashLen, b2, e2, endSec) && b2 - (probe + dashLen) <= 2 &&
          endSec > start) {
        ch.endSec = endSec;
        ch.confidence = 95;
        titleFrom = e2;
      }
    }
    std::string title = trim(line.substr(titleFrom));
    // strip separators / numbering: "- 1. Название", ": Название"
    for (bool again = true; again && !title.empty();) {
      again = false;
      for (const char* sep : {"-", "–", "—", ":", "|", "•", "·", ")", "]", "}"})
        if (title.rfind(sep, 0) == 0) {
          title = trim(title.substr(std::string(sep).size()));
          again = true;
        }
    }
    // "Глава 3: Название" before the timecode keeps its label if tail empty
    if (title.empty() && b > 0) title = trim(line.substr(0, b));
    for (bool again = true; again && !title.empty();) {
      again = false;
      for (const char* sep : {"-", "–", "—", ":", "|", "•", "·", "(", "[", "{"}) {
        std::string suf = sep;
        if (title.size() >= suf.size() &&
            title.compare(title.size() - suf.size(), suf.size(), suf) == 0) {
          title = trim(title.substr(0, title.size() - suf.size()));
          again = true;
        }
      }
    }
    ch.title = collapseSpaces(title);
    if (ch.title.empty()) ch.title = "Глава " + std::to_string(out.size() + 1);
    ch.kind = chapterKind(lowerUtf8(ch.title), ch.season, ch.episode);
    if (durationSec > 0 && ch.startSec >= durationSec) continue;
    if (ch.startSec < lastStart) wasSorted = false;
    lastStart = std::max(lastStart, ch.startSec);
    out.push_back(ch);
  }
  std::sort(out.begin(), out.end(), [](const Chapter& a, const Chapter& b) {
    return a.startSec < b.startSec;
  });
  // De-duplicate same start (keep the longer, more informative title).
  std::vector<Chapter> dedup;
  for (auto& ch : out) {
    if (!dedup.empty() && dedup.back().startSec == ch.startSec) {
      bool better = (dedup.back().kind == "unknown" && ch.kind != "unknown") ||
                    (ch.kind == dedup.back().kind &&
                     ch.title.size() > dedup.back().title.size());
      if (better) dedup.back() = ch;
      continue;
    }
    dedup.push_back(ch);
  }
  out = std::move(dedup);
  for (size_t i = 0; i < out.size(); i++) {
    if (!wasSorted) out[i].confidence = std::min(out[i].confidence, 75);
    int64_t next = (i + 1 < out.size()) ? out[i + 1].startSec : durationSec;
    if (out[i].endSec < 0) out[i].endSec = next > 0 ? next : -1;
    if (durationSec > 0 && out[i].endSec > durationSec) out[i].endSec = durationSec;
    if (out[i].endSec >= 0 && out[i].endSec <= out[i].startSec)
      out[i].endSec = out[i].startSec + 1;
  }
  // Drop sub-2-second slivers (except a lone chapter).
  if (out.size() > 1) {
    std::vector<Chapter> kept;
    for (auto& ch : out)
      if (ch.endSec < 0 || ch.endSec - ch.startSec >= 2) kept.push_back(ch);
    if (!kept.empty()) out = std::move(kept);
  }
  return out;
}
std::vector<Chapter> estimateChapters(int64_t durationSec, int count,
                                      const std::vector<std::string>& titles) {
  std::vector<Chapter> out;
  if (durationSec <= 0 || count <= 0) return out;
  count = std::min<int>(count, (int)kMaxChapters);
  for (int i = 0; i < count; i++) {
    Chapter ch;
    ch.startSec = durationSec * i / count;
    ch.endSec = durationSec * (i + 1) / count;
    ch.title = i < (int)titles.size() && !titles[i].empty()
                   ? titles[i]
                   : "Серия " + std::to_string(i + 1);
    ch.kind = "episode";
    ch.episode = i + 1;
    ch.confidence = 30;
    ch.estimated = true;
    out.push_back(ch);
  }
  return out;
}
Json chaptersToJson(const std::vector<Chapter>& chapters) {
  Json arr = Json::array();
  for (auto& ch : chapters) {
    Json j = Json::object();
    j.obj["start_sec"] = Json(ch.startSec);
    j.obj["end_sec"] = Json(ch.endSec);
    j.obj["title"] = Json(ch.title);
    j.obj["kind"] = Json(ch.kind);
    j.obj["season"] = Json((int64_t)ch.season);
    j.obj["episode"] = Json((int64_t)ch.episode);
    j.obj["confidence"] = Json((int64_t)ch.confidence);
    j.obj["estimated"] = Json(ch.estimated);
    arr.arr.push_back(j);
  }
  return arr;
}

// ---------------- recommendations ----------------
namespace {
std::string genreKey(const std::string& g) { return "genre:" + normalizeKey(g); }
std::string decadeKey(int year) {
  return year > 0 ? "decade:" + std::to_string(year / 10 * 10) : "";
}
bool isStopToken(const std::string& t) {
  static const char* stop[] = {"the", "and", "сезон", "серия", "часть",
                               "история", "жизнь", "мир", "день", "ночь"};
  for (auto* s : stop)
    if (t == s) return true;
  return t.size() < 3;
}
void addFeature(TasteProfile& p, const std::string& key, double w) {
  if (key.empty() || w == 0) return;
  auto it = p.find(key);
  if (it == p.end()) {
    if (p.size() >= kMaxTasteFeatures) return;  // hard cap: RAM first
    p[key] = w;
  } else {
    it->second = std::max(-6.0, std::min(6.0, it->second + w));
  }
}
}  // namespace

TasteProfile buildProfile(const std::vector<TasteSignal>& signals) {
  TasteProfile p;
  size_t used = 0;
  for (auto& s : signals) {
    if (++used > 1000) break;  // bounded work, oldest signals matter least
    double decay = std::exp(-std::max(0.0, s.ageDays) / 120.0);
    double w = s.weight * decay;
    if (w == 0) continue;
    for (auto& g : s.genres) addFeature(p, genreKey(g), w);
    if (!s.kind.empty()) addFeature(p, "kind:" + s.kind, w * 0.35);
    addFeature(p, decadeKey(s.year), w * 0.25);
    for (auto& t : tokens(s.title, 6))
      if (!isStopToken(t)) addFeature(p, "tok:" + t, w * 0.18);
  }
  return p;
}
double learnWeight(double oldWeight, double delta, int count) {
  double lr = 1.0 / (1.0 + std::max(0, count) * 0.15);
  return std::max(-5.0, std::min(5.0, oldWeight + delta * lr));
}
double feedbackDelta(const std::string& action) {
  if (action == "like" || action == "more_like_this" || action == "favorite")
    return 1.0;
  if (action == "watched" || action == "finished") return 0.7;
  if (action == "dislike" || action == "less_like_this") return -1.0;
  if (action == "not_interested") return -1.4;
  if (action == "skip") return -0.25;
  if (action == "abandoned") return -0.6;
  return 0;
}
std::vector<std::pair<std::string, double>> feedbackFeatures(const Candidate& c,
                                                             const std::string& action) {
  double d = feedbackDelta(action);
  std::vector<std::pair<std::string, double>> out;
  if (d == 0) return out;
  for (auto& g : c.genres) out.push_back({genreKey(g), d});
  if (!c.kind.empty()) out.push_back({"kind:" + c.kind, d * 0.35});
  if (c.year > 0) out.push_back({decadeKey(c.year), d * 0.25});
  for (auto& t : tokens(c.title, 6))
    if (!isStopToken(t)) out.push_back({"tok:" + t, d * 0.18});
  if (out.size() > 16) out.resize(16);
  return out;
}

std::vector<Scored> recommend(const std::vector<Candidate>& candidatesIn,
                              const TasteProfile& profile,
                              const TasteProfile& explicitWeights, size_t limit) {
  limit = std::min(limit == 0 ? (size_t)10 : limit, kMaxRecommendations);
  TasteProfile merged = profile;
  for (auto& [k, w] : explicitWeights) addFeature(merged, k, w);
  bool cold = merged.empty();
  std::vector<Scored> scored;
  size_t n = std::min(candidatesIn.size(), kMaxCandidates);
  scored.reserve(n);
  for (size_t i = 0; i < n; i++) {
    const Candidate& c = candidatesIn[i];
    Scored s;
    s.candidate = c;
    std::vector<std::pair<double, std::string>> why;
    double score = 0;
    if (!c.genres.empty()) {
      double sum = 0;
      for (auto& g : c.genres) {
        auto it = merged.find(genreKey(g));
        if (it != merged.end()) {
          sum += it->second;
          if (it->second > 0.4)
            why.push_back({it->second, "любишь жанр: " + g});
          else if (it->second < -0.4)
            why.push_back({it->second, "жанр не заходит: " + g});
        }
      }
      score += 2.2 * sum / (double)c.genres.size();
    }
    auto feat = [&](const std::string& key, double mul, const std::string& label) {
      auto it = merged.find(key);
      if (it == merged.end()) return;
      score += mul * it->second;
      if (std::abs(it->second) > 0.5) why.push_back({it->second, label});
    };
    if (!c.kind.empty())
      feat("kind:" + c.kind, 0.5,
           c.kind == "film" ? "ты чаще смотришь фильмы" : "ты чаще смотришь сериалы");
    if (c.year > 0)
      feat(decadeKey(c.year), 0.4,
           "нравится эпоха " + std::to_string(c.year / 10 * 10) + "-х");
    double tokSum = 0;
    for (auto& t : tokens(c.title, 6)) {
      auto it = merged.find("tok:" + t);
      if (it != merged.end()) tokSum += it->second;
    }
    score += 0.6 * tokSum;
    if (tokSum > 0.5) why.push_back({tokSum, "похоже по названию на то, что смотрел"});
    if (c.rating > 0) {
      score += (c.rating - 6.5) * 0.45;
      if (c.rating >= 8.0)
        why.push_back({1.0, "высокий рейтинг " + std::to_string((int)(c.rating * 10) / 10) +
                                 "." + std::to_string((int)(c.rating * 10) % 10)});
    }
    if (c.episodeCount > 0) score += std::min(0.5, c.episodeCount * 0.01);
    if (c.addedAgeDays < 30) {
      score += 0.35 * (1.0 - c.addedAgeDays / 30.0);
      why.push_back({0.3, "недавно добавили"});
    }
    if (c.inLater) { score += 1.2; why.push_back({1.2, "уже лежит в «посмотреть позже»"}); }
    if (c.isFavorite) score -= 3.0;                    // already loved: not a discovery
    if (c.watchedRatio >= 0.9) score -= 4.0;           // finished
    else if (c.watchedRatio > 0.05) score += 0.4;      // started: nudge to continue
    if (cold && why.empty()) why.push_back({0.1, "популярное в каталоге"});
    s.score = score;
    std::sort(why.begin(), why.end(),
              [](auto& a, auto& b) { return std::abs(a.first) > std::abs(b.first); });
    for (size_t k = 0; k < why.size() && s.reasons.size() < 3; k++)
      if (std::find(s.reasons.begin(), s.reasons.end(), why[k].second) ==
          s.reasons.end())
        s.reasons.push_back(why[k].second);
    scored.push_back(std::move(s));
  }
  // MMR-lite: greedy pick, penalise repeating the leading genre so the
  // list is not ten identical horrors. O(limit * candidates), both capped.
  std::vector<Scored> out;
  std::map<std::string, int> genrePicks;
  std::vector<bool> taken(scored.size(), false);
  while (out.size() < limit && out.size() < scored.size()) {
    int best = -1;
    double bestScore = -1e18;
    for (size_t i = 0; i < scored.size(); i++) {
      if (taken[i]) continue;
      double penalty = 0;
      if (!scored[i].candidate.genres.empty()) {
        int repeats = genrePicks[normalizeKey(scored[i].candidate.genres[0])];
        penalty = repeats * 0.45;
      }
      double eff = scored[i].score - penalty;
      if (eff > bestScore ||
          (eff == bestScore && best >= 0 &&
           scored[i].candidate.id < scored[best].candidate.id)) {
        bestScore = eff;
        best = (int)i;
      }
    }
    if (best < 0) break;
    taken[best] = true;
    if (!scored[best].candidate.genres.empty())
      genrePicks[normalizeKey(scored[best].candidate.genres[0])]++;
    out.push_back(scored[best]);
  }
  return out;
}

}  // namespace serii::smart
