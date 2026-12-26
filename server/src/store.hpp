#pragma once
#include <optional>
#include <string>

#include "db.hpp"
#include "util.hpp"

namespace serii {

// Result of a domain operation: HTTP status + JSON body ({"error":...} on failure).
struct Res {
  int status = 200;
  Json body;
  static Res ok(Json b, int status = 200) { return {status, std::move(b)}; }
  static Res err(int status, const std::string& code, const std::string& msg = "") {
    Json b = Json::object();
    b.obj["error"] = Json(code);
    if (!msg.empty()) b.obj["message"] = Json(msg);
    return {status, b};
  }
};

struct User {
  int64_t id = 0;
  std::string username;
  std::string displayName;
  std::string role;  // owner | viewer | disabled
  int64_t telegramChatId = 0;
  bool isOwner() const { return role == "owner"; }
  bool active() const { return role == "owner" || role == "viewer"; }
};

struct Variant {
  int64_t id = 0;
  int64_t episodeId = 0;
  std::string quality, voice, language, sourceType;  // sourceType: url | telegram
  std::string sourceUrl, telegramFileId;
  int64_t telegramChannelId = 0, telegramMessageId = 0;
  int64_t fileSize = 0;
  std::string mime;
  bool isReserve = false;
};

class Store {
 public:
  static constexpr int kMaxAccounts = 5;
  static constexpr int kMaxDevices = 3;
  static constexpr int kMaxNotificationsPerDay = 5;
  static constexpr int64_t kInviteTtlSec = 24 * 3600;      // код сутки
  static constexpr int64_t kSessionTtlSec = 30LL * 24 * 3600;
  static constexpr double kWatchedThreshold = 0.90;          // 90% = просмотрено
  static constexpr int kProgressIntervalSec = 10;            // клиент шлёт каждые 10 с
  static constexpr int64_t kBotLoginTtlSec = 600;            // код входа через бота: 10 минут

  // adminTelegramId: Telegram user id allowed to upload episodes via the bot
  // (env SERII_TELEGRAM_ADMIN_ID). 0 = not configured: then only the linked
  // owner account may upload (legacy behaviour, documented in README).
  Store(const std::string& dbPath, int tzOffsetMin, int64_t adminTelegramId = 0);
  void initSchema();
  void setTelegramAdminId(int64_t id) { adminTelegramId_ = id; }
  int64_t telegramAdminId() const { return adminTelegramId_; }
  bool telegramAdminConfigured() const { return adminTelegramId_ != 0; }
  // True only for the configured admin Telegram id (or, when none is
  // configured, for the Telegram chat linked to the owner account).
  bool isTelegramAdmin(int64_t telegramUserId);
  int tzOffsetMin() const { return tzOffsetMin_; }

  // accounts / invites / sessions
  Res bootstrap(const std::string& username, const std::string& password,
                const std::string& displayName, int64_t now = 0);
  Res createInvite(const User& actor, int64_t now = 0);
  Res registerWithInvite(const std::string& code, const std::string& username,
                         const std::string& password, const std::string& displayName,
                         int64_t now = 0);
  Res login(const std::string& username, const std::string& password,
            const std::string& deviceId, const std::string& deviceName, int64_t now = 0);
  std::optional<User> auth(const std::string& token, int64_t now = 0);
  Res logout(const std::string& token);
  Res listUsers(const User& actor);
  Res setRole(const User& actor, int64_t userId, const std::string& role);
  Res listSessions(const User& actor, int64_t userId);
  Res revokeSession(const User& actor, int64_t sessionId);
  Res me(const User& user);

  // catalog (owner writes, everyone active reads)
  Res listShows(const std::string& search);
  // App catalog JSON ({series:[...]}) with signed stream URLs.
  Json catalogJson(const std::string& baseUrl, const std::string& secret);
  // show + seasons + episodes + variants; raw source/file_id only for owner.
  Res getShow(int64_t showId, bool forOwner = false);
  // ---- admin (owner account only; everyone else gets 403 owner_only) ----
  Res adminOverview(const User& actor);
  // Whole series layout in one call: title/description/poster/backdrop/year/
  // rating/genres/kind/status + seasons[] -> episodes[] -> variants[]
  // (variant: source_url OR telegram_file_id). showId=0 creates a new show.
  Res upsertShowLayout(const User& actor, int64_t showId, const Json& in, int64_t now = 0);
  Res createShow(const User& actor, const Json& in, int64_t now = 0);
  Res updateShow(const User& actor, int64_t showId, const Json& in);
  Res deleteShow(const User& actor, int64_t showId);
  Res upsertSeason(const User& actor, int64_t showId, const Json& in);
  Res upsertEpisode(const User& actor, int64_t seasonId, const Json& in);
  Res upsertVariant(const User& actor, int64_t episodeId, const Json& in);
  Res deleteVariant(const User& actor, int64_t variantId);
  // Owner shortcut: parse "Show.Name.S02E05.1080p..." + source, create chain.
  Res ingestByName(const User& actor, const Json& in, int64_t now = 0);
  std::optional<Variant> getVariant(int64_t variantId);
  std::optional<Variant> reserveVariantFor(int64_t episodeId, int64_t excludeVariantId);

  // progress / continue / next
  Res saveProgress(const User& user, const Json& in, int64_t now = 0);
  Res continueWatching(const User& user);
  // next = number+1; a hole (higher number exists, +1 missing) stops playback.
  Json nextEpisodeJson(int64_t episodeId);
  Res markWatched(const User& user, int64_t episodeId, bool watched, int64_t now = 0);

  // favorites / watch later / history
  Res toggleList(const User& user, const std::string& list, int64_t showId, int64_t now = 0);
  Res getList(const User& user, const std::string& list);  // favorites|later
  Res history(const User& user, int limit = 50);
  Res clearHistory(const User& user);

  // notifications: max 5/day/user, quiet 23:00-09:00 local (deferred to 09:00)
  Res enqueueNotification(int64_t userId, const std::string& type, const std::string& title,
                          const std::string& body, int64_t now = 0);
  Res notifyAll(const User& actor, const Json& in, int64_t now = 0);  // owner broadcast
  Res listNotifications(const User& user, int64_t now = 0);
  Res markNotificationsRead(const User& user);
  // For the Telegram dispatcher: due, unsent, user has telegram, not quiet now.
  std::vector<Row> dueTelegramNotifications(int64_t now = 0);
  void markNotificationSent(int64_t id, int64_t now = 0);

  // offline manifest + backup
  Res offlineManifest(const User& user, int64_t episodeId, int64_t variantId);
  Json backupExport();
  Res backupImport(const User& actor, const Json& in);

  // telegram linking + reserve-channel ingest
  Res createTelegramLinkCode(const User& user, int64_t now = 0);
  Res linkTelegramByCode(const std::string& code, int64_t chatId, int64_t now = 0);
  std::optional<User> userByTelegram(int64_t chatId);
  // A video/document arrived via the bot. Sender must be the admin Telegram
  // id (in.sender_telegram_id); anyone else gets 403 admin_only and nothing
  // is written. Exception: in.from_reserve_channel=true, set by the bot only
  // for the owner-configured reserve channel. Stores file_id, never downloads.
  Res ingestTelegramFile(const Json& in, int64_t now = 0);
  // Same admin check, but the episode arrives as a link: in.url (or a URL
  // inside in.text/caption) + "Title S01E01" text -> url variant in catalog.
  Res ingestTelegramLink(const Json& in, int64_t now = 0);

  // ---- 50 GB ingest conveyor (owner only) ----
  // One active task at a time; qualities strictly in order
  // 240,360,480,720,1080,1440,2160 (never in parallel): the worker downloads
  // one quality, publishes it (conveyorComplete -> telegram variant), deletes
  // the local file, then takes the next quality of the same task. On
  // disk_full the partial file is deleted by the worker, the task goes back
  // to paused/queued, already published qualities stay published, and the
  // resume continues from the first unpublished quality.
  Res conveyorEnqueue(const User& actor, const Json& in, int64_t now = 0);
  Res conveyorList(const User& actor);
  // Claim the oldest queued/paused task (status=downloading). If a task is
  // already downloading, returns it with claimed=false: never a second one.
  Res conveyorNext(const User& actor, int64_t now = 0);
  // {task_id, telegram_file_id, quality} -> publish variant, mark quality
  // done, advance current_quality (or status=done when none are left).
  Res conveyorComplete(const User& actor, const Json& in, int64_t now = 0);
  // {task_id, reason: disk_full|error, downloaded_percent}: disk_full ->
  // partial_deleted=true, status=paused, done qualities untouched.
  Res conveyorFail(const User& actor, const Json& in, int64_t now = 0);

  // ---- login via the bot (TV QR encodes the same deep_link) ----
  // start is public; confirm is called by the trusted bot backend with the
  // real Telegram sender id and only passes for the admin Telegram id
  // (isTelegramAdmin) or the linked owner. Code is stored hashed, TTL 10 min.
  Res botLoginStart(const Json& in = Json::object(), int64_t now = 0);
  Res botLoginConfirm(const Json& in, int64_t now = 0);
  // pending | confirmed (token exactly once) | expired
  Res botLoginStatus(const std::string& code, int64_t now = 0);

  // GosaKino shared with the video bot (same SQLite file): schedule written
  // by the bot admin / here is read by both; catalog file_ids in cinema_items.
  Res scheduleList(int64_t now = 0);
  Res scheduleAdd(const User& actor, const Json& in, int64_t now = 0);
  Res scheduleDelete(const User& actor, int64_t id);

  // ---- GosaKino smart brain (rules+statistics, no LLM; see smart.hpp) ----
  // Parse a name (+ optional description/duration for chapters) with
  // learned corrections applied. Any active user.
  Res aiParse(const User& user, const Json& in);
  Res aiChapters(const User& user, const Json& in);
  // Taste recommendations from favorites/later/progress + learned feedback.
  Res aiRecommendations(const User& user, int limit = 10, int64_t now = 0);
  // like|dislike|skip|not_interested|more_like_this|less_like_this|abandoned
  Res aiFeedback(const User& user, const Json& in, int64_t now = 0);
  // Owner teaches a correction: {name, title?, season?, episode?,
  // quality?, voice?} -> applied to future parses/ingests.
  Res aiLearnCorrection(const User& actor, const Json& in, int64_t now = 0);
  Res aiStats(const User& actor);

  std::string kvGet(const std::string& key, const std::string& def = "");
  void kvSet(const std::string& key, const std::string& value);
  Json stats();

 private:
  Db db_;
  int tzOffsetMin_;
  int64_t adminTelegramId_ = 0;
  // Shared gate for bot uploads; 403 Res when the sender is not the admin.
  std::optional<Res> telegramAdminGate(const Json& in);
  std::optional<User> userById(int64_t id);
  Json userJson(const User& u);
  Json episodeJson(const Row& r);
  Json variantJson(const Row& r, bool forOwner);
  void addHistory(int64_t userId, int64_t episodeId, int64_t variantId, int64_t now);
  Res createUserInternal(const std::string& username, const std::string& password,
                         const std::string& displayName, const std::string& role, int64_t now);
  // Session row + raw token (hashed in DB), honouring the 3-device cap.
  Res createSession(const User& user, const std::string& deviceId,
                    const std::string& deviceName, int64_t now);
};

}  // namespace serii
