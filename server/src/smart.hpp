#pragma once
// GosaKino "super smart, castrated for the task" brain.
//
// No LLM, no embeddings, no model files: deterministic rules + small
// statistics only. Everything here is bounded on purpose so the whole
// server fits systemd MemoryMax=200M (swap may absorb the rest, slowly):
//   * one name  <= 1 KiB scanned, one description <= 64 KiB / 200 chapters
//   * taste profile <= 256 features, candidates <= 500, result <= 20
//   * no regex in this module (manual scans), no unbounded containers
// Learned state lives in SQLite (gk_ai_corrections / gk_ai_taste, pruned
// by Store), never in a growing in-RAM cache.
#include <cstdint>
#include <map>
#include <string>
#include <utility>
#include <vector>

#include "util.hpp"

namespace serii::smart {

inline constexpr size_t kMaxNameBytes = 1024;
inline constexpr size_t kMaxChapterTextBytes = 64 * 1024;
inline constexpr size_t kMaxChapters = 200;
inline constexpr size_t kMaxCandidates = 500;
inline constexpr size_t kMaxRecommendations = 20;
inline constexpr size_t kMaxTasteFeatures = 256;
inline constexpr int kMemoryMaxMb = 200;

// UTF-8 aware lower-casing (EN + RU, ё->е). Byte length is preserved for
// EN/RU, so offsets found in the lowered copy map back to the original.
std::string lowerUtf8(const std::string& s);
// "Тёмная  Материя!" -> "темная материя"; punctuation -> single spaces.
std::string normalizeKey(const std::string& s);
// normalizeKey + RU->latin transliteration, for matching "темная"~"temnaya".
std::string translitKey(const std::string& s);
std::vector<std::string> tokens(const std::string& s, size_t maxTokens = 12);
// 0..1 title similarity: token Jaccard blended with bounded Levenshtein.
double titleSimilarity(const std::string& a, const std::string& b);

// ---------------- title / season / episode parsing ----------------
struct SmartParse {
  bool ok = false;             // season+episode (or a film) recognised
  std::string kind;            // series | film | unknown
  std::string title;           // cleaned show title
  std::string normalizedTitle; // normalizeKey(title)
  std::string episodeTitle;    // text after SxxExx, if it looks like one
  int season = 0;
  int episode = 0;
  int episodeEnd = 0;          // range end, 0 = single
  int year = 0;
  std::string quality;         // 2160p/1080p/720p/480p/360p
  std::string source;          // WEB-DL/HDRip/BDRip/BluRay/HDTV/CAM
  std::string voiceHint;       // dub | sub | ""
  std::string voiceStudio;     // LostFilm, Кубик в Кубе, AniLibria, ...
  int confidence = 0;          // 0..100
  bool needsReview = true;     // confidence < 70 or no title/episode
  std::vector<std::string> reasons;  // machine codes: sxxexx, learned_title...
};
SmartParse parseTitle(const std::string& name);
Json parseToJson(const SmartParse& p);

// One learned correction. rawKey is normalizeKey(full raw name) for
// season/episode/quality/voice, or normalizeKey(parsed title) for title.
struct Correction {
  std::string rawKey;
  std::string field;  // title|season|episode|quality|voice
  std::string value;
  int count = 1;
};
// Applies exact corrections; a title alias also applies fuzzily
// (similarity >= 0.85) once it was confirmed at least twice.
SmartParse applyCorrections(SmartParse p, const std::string& rawName,
                            const std::vector<Correction>& corrections);

// ---------------- chapter timecodes ----------------
struct Chapter {
  int64_t startSec = 0;
  int64_t endSec = -1;  // -1 = unknown (no duration, last chapter)
  std::string title;
  std::string kind;  // intro|outro|recap|episode|credits|trailer|ad|part|unknown
  int season = 0;
  int episode = 0;
  int confidence = 0;
  bool estimated = false;
};
// Parses "00:00 Интро", "[12:34] Серия 2", "1:02:03-1:24:00 Название",
// "Глава 3 05:10 ..." etc. Sorted, de-duplicated, ends inferred from the
// next start / durationSec. Chapters past the duration are dropped.
std::vector<Chapter> parseChapters(const std::string& text, int64_t durationSec = 0);
// No timecodes at all: equal split, clearly marked estimated (low conf).
std::vector<Chapter> estimateChapters(int64_t durationSec, int count,
                                      const std::vector<std::string>& titles = {});
Json chaptersToJson(const std::vector<Chapter>& chapters);

// ---------------- recommendations by taste ----------------
struct TasteSignal {
  std::vector<std::string> genres;
  std::string kind;    // series|film
  std::string title;
  int year = 0;
  double weight = 0;   // +favorite/watched, -abandoned/disliked
  double ageDays = 0;  // recency decay is applied inside
};
struct Candidate {
  int64_t id = 0;
  std::string title;
  std::vector<std::string> genres;
  std::string kind;
  int year = 0;
  double rating = 0;         // 0..10, 0 = unknown
  int episodeCount = 0;
  double addedAgeDays = 1e9; // freshness bonus only when small
  bool inLater = false;
  bool isFavorite = false;
  double watchedRatio = 0;   // 0..1 of episodes watched
};
struct Scored {
  Candidate candidate;
  double score = 0;
  std::vector<std::string> reasons;  // human RU: "любишь жанр: хоррор"
};
// feature -> weight ("genre:хоррор", "kind:series", "decade:2020", "tok:dark")
using TasteProfile = std::map<std::string, double>;
TasteProfile buildProfile(const std::vector<TasteSignal>& signals);
// explicitWeights = learned feedback (gk_ai_taste), merged over the profile.
// Diversity: MMR-lite penalty for repeating the same leading genre.
std::vector<Scored> recommend(const std::vector<Candidate>& candidates,
                              const TasteProfile& profile,
                              const TasteProfile& explicitWeights = {},
                              size_t limit = 10);
// Learning rate shrinks with repetitions; result clamped to [-5, 5] so one
// angry evening cannot poison the profile forever.
double learnWeight(double oldWeight, double delta, int count);
double feedbackDelta(const std::string& action);  // like/dislike/skip/... 0 = unknown
// Features a feedback action on this candidate should move.
std::vector<std::pair<std::string, double>> feedbackFeatures(const Candidate& c,
                                                             const std::string& action);

}  // namespace serii::smart
