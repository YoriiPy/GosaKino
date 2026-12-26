#include "store.hpp"

#include <cstdio>

#include "smart.hpp"

#include <algorithm>
#include <cctype>

namespace serii {
namespace {
smart::SmartParse parseWithLearning(Db& db, const std::string& name);
}  // namespace
namespace {
int64_t at(int64_t now) { return now > 0 ? now : nowSec(); }
bool validUsername(const std::string& u) {
  if (u.size() < 3 || u.size() > 32) return false;
  for (unsigned char c : u)
    if (!std::isalnum(c) && c != '_' && c != '-' && c != '.') return false;
  return true;
}
Json genresJson(const Row& r) {
  Json arr = Json::array();
  for (auto& g : split(colStr(r, "genres"), ','))
    if (!trim(g).empty()) arr.arr.push_back(Json(trim(g)));
  return arr;
}
std::string genresCsv(const Json& in) {
  const Json* g = in.find("genres");
  if (!g) return "";
  if (g->isArr()) {
    std::string out;
    for (auto& item : g->arr)
      if (item.type == Json::Type::Str && !trim(item.s).empty()) {
        if (!out.empty()) out += ",";
        out += trim(item.s);
      }
    return out;
  }
  return g->type == Json::Type::Str ? g->s : "";
}
Json showRowJson(const Row& r) {
  Json j = Json::object();
  j.obj["id"] = Json(colInt(r, "id"));
  j.obj["title"] = Json(colStr(r, "title"));
  j.obj["original_title"] = Json(colStr(r, "original_title"));
  j.obj["year"] = Json(colInt(r, "year"));
  j.obj["description"] = Json(colStr(r, "description"));
  j.obj["poster_url"] = Json(colStr(r, "poster_url"));
  j.obj["backdrop_url"] = Json(colStr(r, "backdrop_url"));
  j.obj["genres"] = genresJson(r);
  j.obj["rating"] = Json(colNum(r, "rating"));
  j.obj["kind"] = Json(colStr(r, "kind", "series").empty() ? "series" : colStr(r, "kind"));
  j.obj["status"] = Json(colStr(r, "status"));
  j.obj["created_at"] = Json(isoUtc(colInt(r, "created_at")));
  return j;
}
}  // namespace

Store::Store(const std::string& dbPath, int tzOffsetMin, int64_t adminTelegramId)
    : db_(dbPath), tzOffsetMin_(tzOffsetMin), adminTelegramId_(adminTelegramId) {
  initSchema();
}

void Store::initSchema() {
  auto lk = db_.lock();
  db_.exec(R"SQL(
CREATE TABLE IF NOT EXISTS users(
  id INTEGER PRIMARY KEY, username TEXT UNIQUE COLLATE NOCASE NOT NULL,
  display_name TEXT NOT NULL DEFAULT '', role TEXT NOT NULL CHECK(role IN ('owner','viewer','disabled')),
  password_salt TEXT NOT NULL, password_hash TEXT NOT NULL, pbkdf2_iter INTEGER NOT NULL DEFAULT 100000,
  telegram_chat_id INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS invites(
  id INTEGER PRIMARY KEY, code_hash TEXT UNIQUE NOT NULL, created_by INTEGER NOT NULL,
  expires_at INTEGER NOT NULL, used_by INTEGER, used_at INTEGER, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sessions(
  id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash TEXT UNIQUE NOT NULL, device_id TEXT NOT NULL, device_name TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,
  UNIQUE(user_id, device_id));
CREATE TABLE IF NOT EXISTS shows(
  id INTEGER PRIMARY KEY, title TEXT NOT NULL, original_title TEXT NOT NULL DEFAULT '',
  year INTEGER NOT NULL DEFAULT 0, description TEXT NOT NULL DEFAULT '',
  poster_url TEXT NOT NULL DEFAULT '', backdrop_url TEXT NOT NULL DEFAULT '',
  genres TEXT NOT NULL DEFAULT '', rating REAL NOT NULL DEFAULT 0,
  kind TEXT NOT NULL DEFAULT 'series', status TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS seasons(
  id INTEGER PRIMARY KEY, show_id INTEGER NOT NULL REFERENCES shows(id) ON DELETE CASCADE,
  season_number INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '',
  UNIQUE(show_id, season_number));
CREATE TABLE IF NOT EXISTS episodes(
  id INTEGER PRIMARY KEY, season_id INTEGER NOT NULL REFERENCES seasons(id) ON DELETE CASCADE,
  episode_number INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '',
  duration_sec INTEGER NOT NULL DEFAULT 0, air_date TEXT NOT NULL DEFAULT '',
  UNIQUE(season_id, episode_number));
CREATE TABLE IF NOT EXISTS variants(
  id INTEGER PRIMARY KEY, episode_id INTEGER NOT NULL REFERENCES episodes(id) ON DELETE CASCADE,
  quality TEXT NOT NULL DEFAULT '', voice TEXT NOT NULL DEFAULT '', language TEXT NOT NULL DEFAULT 'ru',
  source_type TEXT NOT NULL CHECK(source_type IN ('url','telegram')),
  source_url TEXT NOT NULL DEFAULT '', telegram_file_id TEXT NOT NULL DEFAULT '',
  telegram_channel_id INTEGER NOT NULL DEFAULT 0, telegram_message_id INTEGER NOT NULL DEFAULT 0,
  file_size INTEGER NOT NULL DEFAULT 0, mime TEXT NOT NULL DEFAULT 'video/mp4',
  is_reserve INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
  UNIQUE(episode_id, quality, voice, source_type, source_url, telegram_file_id));
CREATE TABLE IF NOT EXISTS progress(
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  episode_id INTEGER NOT NULL REFERENCES episodes(id) ON DELETE CASCADE,
  variant_id INTEGER NOT NULL DEFAULT 0, position_sec REAL NOT NULL DEFAULT 0,
  duration_sec REAL NOT NULL DEFAULT 0, watched INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL, PRIMARY KEY(user_id, episode_id));
CREATE TABLE IF NOT EXISTS user_lists(
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  list TEXT NOT NULL CHECK(list IN ('favorites','later')),
  show_id INTEGER NOT NULL REFERENCES shows(id) ON DELETE CASCADE,
  added_at INTEGER NOT NULL, PRIMARY KEY(user_id, list, show_id));
CREATE TABLE IF NOT EXISTS history(
  id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  episode_id INTEGER NOT NULL REFERENCES episodes(id) ON DELETE CASCADE,
  variant_id INTEGER NOT NULL DEFAULT 0, played_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS notifications(
  id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  type TEXT NOT NULL DEFAULT 'info', title TEXT NOT NULL, body TEXT NOT NULL DEFAULT '',
  scheduled_for INTEGER NOT NULL, day_key TEXT NOT NULL, sent_at INTEGER,
  read_at INTEGER, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS telegram_link_codes(
  code_hash TEXT PRIMARY KEY, user_id INTEGER NOT NULL, expires_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS kv(key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS idx_episodes_season ON episodes(season_id, episode_number);
CREATE INDEX IF NOT EXISTS idx_variants_episode ON variants(episode_id);
CREATE INDEX IF NOT EXISTS idx_progress_user ON progress(user_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_notif_user_day ON notifications(user_id, day_key);
-- GosaKino tables shared with the video bot (cinema.hpp): one DB, one catalog.
CREATE TABLE IF NOT EXISTS cinema_items(
  id INTEGER PRIMARY KEY,file_id TEXT NOT NULL UNIQUE,
  kind TEXT NOT NULL DEFAULT 'video',title TEXT NOT NULL DEFAULT '',
  short_title TEXT NOT NULL DEFAULT '',platform TEXT NOT NULL DEFAULT '',
  user_id INTEGER NOT NULL DEFAULT 0,added_at INTEGER NOT NULL,
  added_date TEXT NOT NULL,show_title TEXT NOT NULL DEFAULT '',
  episode_title TEXT NOT NULL DEFAULT '',season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,quality TEXT NOT NULL DEFAULT '',
  duration_sec INTEGER NOT NULL DEFAULT 0,file_size INTEGER NOT NULL DEFAULT 0,
  source_key TEXT NOT NULL DEFAULT '',start_sec REAL NOT NULL DEFAULT -1,
  end_sec REAL NOT NULL DEFAULT -1,air_date TEXT NOT NULL DEFAULT '');
CREATE TABLE IF NOT EXISTS gk_watch(user_id INTEGER NOT NULL,item_id INTEGER NOT NULL,
  position_sec INTEGER NOT NULL DEFAULT 0,duration_sec INTEGER NOT NULL DEFAULT 0,
  watched INTEGER NOT NULL DEFAULT 0,updated_at INTEGER NOT NULL,
  PRIMARY KEY(user_id,item_id));
CREATE TABLE IF NOT EXISTS gk_fav(user_id INTEGER NOT NULL,item_id INTEGER NOT NULL,
  added_at INTEGER NOT NULL,PRIMARY KEY(user_id,item_id));
CREATE TABLE IF NOT EXISTS gk_schedule(id INTEGER PRIMARY KEY,title TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,episode INTEGER NOT NULL DEFAULT 0,
  air_at INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',
  created_by INTEGER NOT NULL DEFAULT 0,created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS gk_users(user_id INTEGER PRIMARY KEY,
  name TEXT NOT NULL DEFAULT '',created_at INTEGER NOT NULL,last_seen INTEGER NOT NULL);
-- Smart brain learned state: tiny, pruned, never a growing RAM cache.
CREATE TABLE IF NOT EXISTS gk_ai_corrections(
  raw_key TEXT NOT NULL,field TEXT NOT NULL,value TEXT NOT NULL,
  count INTEGER NOT NULL DEFAULT 1,updated_at INTEGER NOT NULL,
  PRIMARY KEY(raw_key,field));
CREATE TABLE IF NOT EXISTS gk_ai_taste(
  user_id INTEGER NOT NULL,feature TEXT NOT NULL,weight REAL NOT NULL,
  count INTEGER NOT NULL DEFAULT 1,updated_at INTEGER NOT NULL,
  PRIMARY KEY(user_id,feature));
CREATE TABLE IF NOT EXISTS gk_file_cache(source_key TEXT NOT NULL,
  quality TEXT NOT NULL DEFAULT '',kind TEXT NOT NULL DEFAULT 'video',
  file_id TEXT NOT NULL,width INTEGER NOT NULL DEFAULT 0,
  height INTEGER NOT NULL DEFAULT 0,duration INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL,PRIMARY KEY(source_key,quality));
-- 50 GB ingest conveyor: one downloading task at a time, qualities in order.
-- pending/done are CSV of heights (240,360,...); current_quality is the one
-- being downloaded now and stays in pending until published.
CREATE TABLE IF NOT EXISTS ingest_queue(
  id INTEGER PRIMARY KEY,
  episode_id INTEGER NOT NULL DEFAULT 0,
  title TEXT NOT NULL DEFAULT '', source_url TEXT NOT NULL,
  qualities TEXT NOT NULL, pending_qualities TEXT NOT NULL,
  done_qualities TEXT NOT NULL DEFAULT '',
  current_quality INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'queued'
    CHECK(status IN ('queued','downloading','paused','done','failed')),
  downloaded_percent REAL NOT NULL DEFAULT 0,
  partial_deleted INTEGER NOT NULL DEFAULT 0,
  last_error TEXT NOT NULL DEFAULT '', attempts INTEGER NOT NULL DEFAULT 0,
  created_by INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS idx_ingest_queue_status ON ingest_queue(status,id);
-- Login via bot: code stored only as SHA-256 hash (like invites/link codes).
-- token_cipher is the session token XORed with SHA-256(code): the DB alone
-- does not reveal it, the TV polling with the code gets it exactly once,
-- then the cipher is wiped.
CREATE TABLE IF NOT EXISTS bot_login_codes(
  code_hash TEXT PRIMARY KEY,
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK(status IN ('pending','confirmed')),
  telegram_id INTEGER NOT NULL DEFAULT 0, user_id INTEGER NOT NULL DEFAULT 0,
  device_id TEXT NOT NULL DEFAULT 'bot-login',
  device_name TEXT NOT NULL DEFAULT '',
  token_cipher TEXT NOT NULL DEFAULT '',
  token_delivered INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,
  confirmed_at INTEGER NOT NULL DEFAULT 0);
)SQL");
  // Migration for databases created before the admin layout fields existed.
  auto cols = db_.query("PRAGMA table_info(shows)");
  auto hasCol = [&](const std::string& name) {
    for (auto& c : cols) if (colStr(c, "name") == name) return true;
    return false;
  };
  for (auto [name, decl] : {std::pair{"backdrop_url", "TEXT NOT NULL DEFAULT ''"},
                            {"genres", "TEXT NOT NULL DEFAULT ''"},
                            {"rating", "REAL NOT NULL DEFAULT 0"},
                            {"kind", "TEXT NOT NULL DEFAULT 'series'"},
                            {"status", "TEXT NOT NULL DEFAULT ''"}})
    if (!hasCol(name)) db_.exec("ALTER TABLE shows ADD COLUMN " + std::string(name) + " " + decl);
}

// ---------------- accounts ----------------
Json Store::userJson(const User& u) {
  Json j = Json::object();
  j.obj["id"] = Json(u.id);
  j.obj["username"] = Json(u.username);
  j.obj["display_name"] = Json(u.displayName);
  j.obj["role"] = Json(u.role);
  // Clients gate the admin menu on this; the server re-checks on every write.
  j.obj["is_owner"] = Json(u.isOwner());
  j.obj["is_admin"] = Json(u.isOwner());
  j.obj["telegram_linked"] = Json(u.telegramChatId != 0);
  return j;
}
std::optional<User> Store::userById(int64_t id) {
  auto r = db_.one("SELECT * FROM users WHERE id=?", {id});
  if (!r) return std::nullopt;
  return User{colInt(*r, "id"), colStr(*r, "username"), colStr(*r, "display_name"),
              colStr(*r, "role"), colInt(*r, "telegram_chat_id")};
}

Res Store::createUserInternal(const std::string& username, const std::string& password,
                              const std::string& displayName, const std::string& role, int64_t now) {
  if (!validUsername(username)) return Res::err(400, "bad_username", "3-32 chars: letters, digits, _ - .");
  if (password.size() < 8) return Res::err(400, "weak_password", "min 8 chars");
  auto cnt = db_.one("SELECT COUNT(*) c FROM users");
  if (cnt && colInt(*cnt, "c") >= kMaxAccounts)
    return Res::err(409, "accounts_limit", "max 5 accounts");
  if (db_.one("SELECT id FROM users WHERE username=? COLLATE NOCASE", {username}))
    return Res::err(409, "username_taken");
  std::string salt = randomHex(16);
  const int iter = 100000;
  db_.run("INSERT INTO users(username,display_name,role,password_salt,password_hash,pbkdf2_iter,created_at)"
          " VALUES(?,?,?,?,?,?,?)",
          {username, displayName.empty() ? username : displayName, role, salt,
           pbkdf2Hex(password, salt, iter), (int64_t)iter, now});
  auto u = userById(db_.lastId());
  return Res::ok(userJson(*u), 201);
}

Res Store::bootstrap(const std::string& username, const std::string& password,
                     const std::string& displayName, int64_t now) {
  auto lk = db_.lock();
  auto cnt = db_.one("SELECT COUNT(*) c FROM users");
  if (cnt && colInt(*cnt, "c") > 0) return Res::err(409, "already_bootstrapped");
  return createUserInternal(username, password, displayName, "owner", at(now));
}

Res Store::createInvite(const User& actor, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  now = at(now);
  auto cnt = db_.one("SELECT COUNT(*) c FROM users");
  if (cnt && colInt(*cnt, "c") >= kMaxAccounts) return Res::err(409, "accounts_limit", "max 5 accounts");
  std::string code = randomHex(6);  // 12 hex chars, shown once, stored hashed
  db_.run("INSERT INTO invites(code_hash,created_by,expires_at,created_at) VALUES(?,?,?,?)",
          {sha256Hex(code), actor.id, now + kInviteTtlSec, now});
  Json j = Json::object();
  j.obj["invite_code"] = Json(code);
  j.obj["expires_at"] = Json(isoUtc(now + kInviteTtlSec));
  j.obj["ttl_hours"] = Json(24);
  return Res::ok(j, 201);
}

Res Store::registerWithInvite(const std::string& code, const std::string& username,
                              const std::string& password, const std::string& displayName, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  auto inv = db_.one("SELECT * FROM invites WHERE code_hash=?", {sha256Hex(trim(code))});
  if (!inv) return Res::err(404, "invite_not_found");
  if (!colNull(*inv, "used_by")) return Res::err(409, "invite_used");
  if (colInt(*inv, "expires_at") < now) return Res::err(410, "invite_expired", "invite lives 24h");
  Res r = createUserInternal(username, password, displayName, "viewer", now);
  if (r.status >= 400) return r;
  db_.run("UPDATE invites SET used_by=?, used_at=? WHERE id=?",
          {r.body.getInt("id"), now, colInt(*inv, "id")});
  return r;
}

Res Store::login(const std::string& username, const std::string& password,
                 const std::string& deviceId, const std::string& deviceName, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  if (deviceId.empty()) return Res::err(400, "device_id_required");
  auto r = db_.one("SELECT * FROM users WHERE username=? COLLATE NOCASE", {username});
  if (!r) return Res::err(401, "bad_credentials");
  std::string hash = pbkdf2Hex(password, colStr(*r, "password_salt"), (int)colInt(*r, "pbkdf2_iter", 100000));
  if (!constTimeEq(hash, colStr(*r, "password_hash"))) return Res::err(401, "bad_credentials");
  if (colStr(*r, "role") == "disabled") return Res::err(403, "account_disabled");
  auto u = userById(colInt(*r, "id"));
  return createSession(*u, deviceId, deviceName, now);
}

Res Store::createSession(const User& user, const std::string& deviceId,
                         const std::string& deviceName, int64_t now) {
  // Caller holds db_.lock() (recursive) and has authenticated the user.
  if (deviceId.empty()) return Res::err(400, "device_id_required");
  if (!user.active()) return Res::err(403, "account_disabled");
  db_.run("DELETE FROM sessions WHERE user_id=? AND expires_at<?", {user.id, now});
  auto existing = db_.one("SELECT id FROM sessions WHERE user_id=? AND device_id=?",
                          {user.id, deviceId});
  if (!existing) {
    auto cnt = db_.one("SELECT COUNT(*) c FROM sessions WHERE user_id=?", {user.id});
    if (cnt && colInt(*cnt, "c") >= kMaxDevices)
      return Res::err(409, "devices_limit", "max 3 devices; revoke a session first");
  }
  std::string token = randomHex(32);
  db_.run("INSERT INTO sessions(user_id,token_hash,device_id,device_name,created_at,last_seen_at,expires_at)"
          " VALUES(?,?,?,?,?,?,?) ON CONFLICT(user_id,device_id) DO UPDATE SET"
          " token_hash=excluded.token_hash, device_name=excluded.device_name,"
          " last_seen_at=excluded.last_seen_at, expires_at=excluded.expires_at",
          {user.id, sha256Hex(token), deviceId, deviceName, now, now,
           now + kSessionTtlSec});
  Json j = Json::object();
  j.obj["token"] = Json(token);
  j.obj["user"] = userJson(user);
  j.obj["expires_at"] = Json(isoUtc(now + kSessionTtlSec));
  return Res::ok(j);
}

std::optional<User> Store::auth(const std::string& token, int64_t now) {
  if (token.empty()) return std::nullopt;
  auto lk = db_.lock();
  now = at(now);
  auto r = db_.one("SELECT user_id, expires_at FROM sessions WHERE token_hash=?", {sha256Hex(token)});
  if (!r || colInt(*r, "expires_at") < now) return std::nullopt;
  db_.run("UPDATE sessions SET last_seen_at=? WHERE token_hash=?", {now, sha256Hex(token)});
  auto u = userById(colInt(*r, "user_id"));
  if (!u || !u->active()) return std::nullopt;
  return u;
}

Res Store::logout(const std::string& token) {
  auto lk = db_.lock();
  db_.run("DELETE FROM sessions WHERE token_hash=?", {sha256Hex(token)});
  return Res::ok(Json::object({{"ok", Json(true)}}));
}
Res Store::me(const User& user) { return Res::ok(userJson(user)); }

Res Store::listUsers(const User& actor) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  Json arr = Json::array();
  for (auto& r : db_.query("SELECT * FROM users ORDER BY id"))
    arr.arr.push_back(userJson(User{colInt(r, "id"), colStr(r, "username"),
                                    colStr(r, "display_name"), colStr(r, "role"),
                                    colInt(r, "telegram_chat_id")}));
  Json j = Json::object();
  j.obj["users"] = arr;
  j.obj["max_accounts"] = Json(kMaxAccounts);
  return Res::ok(j);
}

Res Store::setRole(const User& actor, int64_t userId, const std::string& role) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (role != "owner" && role != "viewer" && role != "disabled")
    return Res::err(400, "bad_role", "owner|viewer|disabled");
  auto target = userById(userId);
  if (!target) return Res::err(404, "user_not_found");
  if (target->isOwner() && role != "owner") {
    auto cnt = db_.one("SELECT COUNT(*) c FROM users WHERE role='owner'");
    if (cnt && colInt(*cnt, "c") <= 1) return Res::err(409, "last_owner", "cannot demote/disable the last owner");
  }
  db_.run("UPDATE users SET role=? WHERE id=?", {role, userId});
  if (role == "disabled") db_.run("DELETE FROM sessions WHERE user_id=?", {userId});
  return Res::ok(userJson(*userById(userId)));
}

Res Store::listSessions(const User& actor, int64_t userId) {
  auto lk = db_.lock();
  if (actor.id != userId && !actor.isOwner()) return Res::err(403, "forbidden");
  Json arr = Json::array();
  for (auto& r : db_.query("SELECT * FROM sessions WHERE user_id=? ORDER BY last_seen_at DESC", {userId})) {
    Json j = Json::object();
    j.obj["id"] = Json(colInt(r, "id"));
    j.obj["device_id"] = Json(colStr(r, "device_id"));
    j.obj["device_name"] = Json(colStr(r, "device_name"));
    j.obj["last_seen_at"] = Json(isoUtc(colInt(r, "last_seen_at")));
    j.obj["expires_at"] = Json(isoUtc(colInt(r, "expires_at")));
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["sessions"] = arr;
  j.obj["max_devices"] = Json(kMaxDevices);
  return Res::ok(j);
}

Res Store::revokeSession(const User& actor, int64_t sessionId) {
  auto lk = db_.lock();
  auto r = db_.one("SELECT user_id FROM sessions WHERE id=?", {sessionId});
  if (!r) return Res::err(404, "session_not_found");
  if (colInt(*r, "user_id") != actor.id && !actor.isOwner()) return Res::err(403, "forbidden");
  db_.run("DELETE FROM sessions WHERE id=?", {sessionId});
  return Res::ok(Json::object({{"ok", Json(true)}}));
}

// ---------------- catalog ----------------
Json Store::variantJson(const Row& r, bool forOwner) {
  Json j = Json::object();
  j.obj["id"] = Json(colInt(r, "id"));
  j.obj["episode_id"] = Json(colInt(r, "episode_id"));
  j.obj["quality"] = Json(colStr(r, "quality"));
  j.obj["voice"] = Json(colStr(r, "voice"));
  j.obj["language"] = Json(colStr(r, "language"));
  j.obj["source_type"] = Json(colStr(r, "source_type"));
  j.obj["is_reserve"] = Json(colInt(r, "is_reserve") != 0);
  j.obj["file_size"] = Json(colInt(r, "file_size"));
  j.obj["mime"] = Json(colStr(r, "mime"));
  j.obj["stream_path"] = Json("/api/v1/stream/" + std::to_string(colInt(r, "id")));
  if (forOwner) {  // raw source / file_id never leak to viewers
    j.obj["source_url"] = Json(colStr(r, "source_url"));
    j.obj["telegram_file_id"] = Json(colStr(r, "telegram_file_id"));
    j.obj["telegram_channel_id"] = Json(colInt(r, "telegram_channel_id"));
    j.obj["telegram_message_id"] = Json(colInt(r, "telegram_message_id"));
  }
  return j;
}
Json Store::episodeJson(const Row& r) {
  Json j = Json::object();
  j.obj["id"] = Json(colInt(r, "id"));
  j.obj["season_id"] = Json(colInt(r, "season_id"));
  j.obj["episode_number"] = Json(colInt(r, "episode_number"));
  j.obj["title"] = Json(colStr(r, "title"));
  j.obj["duration_sec"] = Json(colInt(r, "duration_sec"));
  j.obj["air_date"] = Json(colStr(r, "air_date"));
  return j;
}


Json Store::catalogJson(const std::string& baseUrl, const std::string& secret) {
  auto lk = db_.lock();
  Json series = Json::array();
  for (auto& r : db_.query("SELECT * FROM shows ORDER BY id DESC")) {
    Json j = Json::object();
    j.obj["id"] = Json(std::to_string(colInt(r, "id")));
    j.obj["title"] = Json(colStr(r, "title"));
    if (!colStr(r, "original_title").empty())
      j.obj["originalTitle"] = Json(colStr(r, "original_title"));
    j.obj["description"] = Json(colStr(r, "description"));
    j.obj["year"] = Json(colInt(r, "year"));
    j.obj["rating"] = Json(colNum(r, "rating"));
    j.obj["genres"] = genresJson(r);
    if (!colStr(r, "poster_url").empty()) j.obj["posterUrl"] = Json(colStr(r, "poster_url"));
    if (!colStr(r, "backdrop_url").empty()) j.obj["backdropUrl"] = Json(colStr(r, "backdrop_url"));
    j.obj["isNew"] = Json(true);
    if (!colStr(r, "status").empty()) j.obj["status"] = Json(colStr(r, "status"));
    Json seasons = Json::array();
    for (auto& sr : db_.query("SELECT * FROM seasons WHERE show_id=? ORDER BY season_number",
                              {colInt(r, "id")})) {
      Json sj = Json::object();
      sj.obj["number"] = Json(colInt(sr, "season_number"));
      if (!colStr(sr, "title").empty()) sj.obj["title"] = Json(colStr(sr, "title"));
      Json eps = Json::array();
      for (auto& er : db_.query("SELECT * FROM episodes WHERE season_id=? ORDER BY episode_number",
                                {colInt(sr, "id")})) {
        auto vr = db_.one("SELECT * FROM variants WHERE episode_id=? "
                          "ORDER BY is_reserve, CAST(quality AS INTEGER) DESC LIMIT 1",
                          {colInt(er, "id")});
        if (!vr) continue;  // no playable variant yet: do not show a dead episode
        int64_t vid = colInt(*vr, "id");
        std::string sig = sha256Hex(secret + ":" + std::to_string(vid)).substr(0, 32);
        std::string url = baseUrl + "/api/v1/stream/" + std::to_string(vid) + "?sig=" + sig;
        Json ej = Json::object();
        ej.obj["id"] = Json(std::to_string(colInt(er, "id")));
        ej.obj["number"] = Json(colInt(er, "episode_number"));
        ej.obj["title"] = Json(colStr(er, "title"));
        ej.obj["durationMin"] = Json(colInt(er, "duration_sec") / 60);
        ej.obj["streamUrl"] = Json(url);
        ej.obj["downloadUrl"] = Json(url);
        ej.obj["quality"] = Json(colStr(*vr, "quality"));
        // All ready qualities with their own signed URLs: the player menu
        // must offer only what is actually published, never a fake ladder.
        Json qualities = Json::array();
        for (auto& qr : db_.query("SELECT * FROM variants WHERE episode_id=? "
                                  "ORDER BY is_reserve, CAST(quality AS INTEGER) DESC",
                                  {colInt(er, "id")})) {
          int64_t qvid = colInt(qr, "id");
          std::string qsig = sha256Hex(secret + ":" + std::to_string(qvid)).substr(0, 32);
          std::string qurl = baseUrl + "/api/v1/stream/" + std::to_string(qvid) + "?sig=" + qsig;
          Json qj = Json::object();
          qj.obj["quality"] = Json(colStr(qr, "quality"));
          qj.obj["streamUrl"] = Json(qurl);
          qj.obj["downloadUrl"] = Json(qurl);
          qualities.arr.push_back(qj);
        }
        ej.obj["qualities"] = qualities;
        eps.arr.push_back(ej);
      }
      if (!eps.arr.empty()) { sj.obj["episodes"] = eps; seasons.arr.push_back(sj); }
    }
    if (seasons.arr.empty()) continue;
    j.obj["seasons"] = seasons;
    series.arr.push_back(j);
  }
  Json root = Json::object();
  root.obj["series"] = series;
  return root;
}

Res Store::listShows(const std::string& search) {
  auto lk = db_.lock();
  std::vector<Row> rows;
  if (search.empty())
    rows = db_.query("SELECT s.*, (SELECT COUNT(*) FROM seasons WHERE show_id=s.id) seasons_count,"
                     " (SELECT COUNT(*) FROM episodes e JOIN seasons se ON se.id=e.season_id WHERE se.show_id=s.id) episodes_count"
                     " FROM shows s ORDER BY s.title COLLATE NOCASE");
  else
    rows = db_.query("SELECT s.*, (SELECT COUNT(*) FROM seasons WHERE show_id=s.id) seasons_count,"
                     " (SELECT COUNT(*) FROM episodes e JOIN seasons se ON se.id=e.season_id WHERE se.show_id=s.id) episodes_count"
                     " FROM shows s WHERE s.title LIKE ? OR s.original_title LIKE ? ORDER BY s.title COLLATE NOCASE",
                     {"%" + search + "%", "%" + search + "%"});
  Json arr = Json::array();
  for (auto& r : rows) {
    Json j = showRowJson(r);
    j.obj["seasons_count"] = Json(colInt(r, "seasons_count"));
    j.obj["episodes_count"] = Json(colInt(r, "episodes_count"));
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["shows"] = arr;
  return Res::ok(j);
}

Res Store::getShow(int64_t showId, bool forOwner) {
  auto lk = db_.lock();
  auto show = db_.one("SELECT * FROM shows WHERE id=?", {showId});
  if (!show) return Res::err(404, "show_not_found");
  Json j = showRowJson(*show);
  Json seasons = Json::array();
  for (auto& sr : db_.query("SELECT * FROM seasons WHERE show_id=? ORDER BY season_number", {showId})) {
    Json sj = Json::object();
    sj.obj["id"] = Json(colInt(sr, "id"));
    sj.obj["season_number"] = Json(colInt(sr, "season_number"));
    sj.obj["title"] = Json(colStr(sr, "title"));
    Json eps = Json::array();
    for (auto& er : db_.query("SELECT * FROM episodes WHERE season_id=? ORDER BY episode_number",
                              {colInt(sr, "id")})) {
      Json ej = episodeJson(er);
      Json vars = Json::array();
      for (auto& vr : db_.query("SELECT * FROM variants WHERE episode_id=? ORDER BY is_reserve, CAST(quality AS INTEGER) DESC",
                                {colInt(er, "id")}))
        vars.arr.push_back(variantJson(vr, forOwner));
      ej.obj["variants"] = vars;
      eps.arr.push_back(ej);
    }
    sj.obj["episodes"] = eps;
    seasons.arr.push_back(sj);
  }
  j.obj["seasons"] = seasons;
  return Res::ok(j);
}

Res Store::createShow(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  std::string title = trim(in.getStr("title"));
  if (title.empty()) return Res::err(400, "title_required");
  db_.run("INSERT INTO shows(title,original_title,year,description,poster_url,backdrop_url,genres,"
          "rating,kind,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
          {title, in.getStr("original_title"), in.getInt("year"), in.getStr("description"),
           in.getStr("poster_url"), in.getStr("backdrop_url"), genresCsv(in),
           in.getNum("rating"), in.getStr("kind", "series"), in.getStr("status"), at(now)});
  auto r = db_.one("SELECT * FROM shows WHERE id=?", {db_.lastId()});
  return Res::ok(showRowJson(*r), 201);
}
Res Store::updateShow(const User& actor, int64_t showId, const Json& in) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  auto cur = db_.one("SELECT * FROM shows WHERE id=?", {showId});
  if (!cur) return Res::err(404, "show_not_found");
  db_.run("UPDATE shows SET title=?,original_title=?,year=?,description=?,poster_url=?,backdrop_url=?,"
          "genres=?,rating=?,kind=?,status=? WHERE id=?",
          {in.find("title") ? in.getStr("title") : colStr(*cur, "title"),
           in.find("original_title") ? in.getStr("original_title") : colStr(*cur, "original_title"),
           in.find("year") ? in.getInt("year") : colInt(*cur, "year"),
           in.find("description") ? in.getStr("description") : colStr(*cur, "description"),
           in.find("poster_url") ? in.getStr("poster_url") : colStr(*cur, "poster_url"),
           in.find("backdrop_url") ? in.getStr("backdrop_url") : colStr(*cur, "backdrop_url"),
           in.find("genres") ? genresCsv(in) : colStr(*cur, "genres"),
           in.find("rating") ? in.getNum("rating") : colNum(*cur, "rating"),
           in.find("kind") ? in.getStr("kind", "series") : colStr(*cur, "kind", "series"),
           in.find("status") ? in.getStr("status") : colStr(*cur, "status"), showId});
  return getShow(showId, true);
}
Res Store::deleteShow(const User& actor, int64_t showId) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (!db_.run("DELETE FROM shows WHERE id=?", {showId})) return Res::err(404, "show_not_found");
  return Res::ok(Json::object({{"ok", Json(true)}}));
}
Res Store::upsertSeason(const User& actor, int64_t showId, const Json& in) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  int64_t num = in.getInt("season_number");
  if (num <= 0) return Res::err(400, "season_number_required");
  if (!db_.one("SELECT id FROM shows WHERE id=?", {showId})) return Res::err(404, "show_not_found");
  db_.run("INSERT INTO seasons(show_id,season_number,title) VALUES(?,?,?)"
          " ON CONFLICT(show_id,season_number) DO UPDATE SET title=excluded.title",
          {showId, num, in.getStr("title")});
  auto r = db_.one("SELECT * FROM seasons WHERE show_id=? AND season_number=?", {showId, num});
  Json j = Json::object();
  j.obj["id"] = Json(colInt(*r, "id"));
  j.obj["show_id"] = Json(showId);
  j.obj["season_number"] = Json(num);
  j.obj["title"] = Json(colStr(*r, "title"));
  return Res::ok(j, 201);
}
Res Store::upsertEpisode(const User& actor, int64_t seasonId, const Json& in) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  int64_t num = in.getInt("episode_number");
  if (num <= 0) return Res::err(400, "episode_number_required");
  if (!db_.one("SELECT id FROM seasons WHERE id=?", {seasonId})) return Res::err(404, "season_not_found");
  db_.run("INSERT INTO episodes(season_id,episode_number,title,duration_sec,air_date) VALUES(?,?,?,?,?)"
          " ON CONFLICT(season_id,episode_number) DO UPDATE SET title=excluded.title,"
          " duration_sec=excluded.duration_sec, air_date=excluded.air_date",
          {seasonId, num, in.getStr("title"), in.getInt("duration_sec"), in.getStr("air_date")});
  auto r = db_.one("SELECT * FROM episodes WHERE season_id=? AND episode_number=?", {seasonId, num});
  return Res::ok(episodeJson(*r), 201);
}
Res Store::upsertVariant(const User& actor, int64_t episodeId, const Json& in) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (!db_.one("SELECT id FROM episodes WHERE id=?", {episodeId})) return Res::err(404, "episode_not_found");
  std::string sourceType = in.getStr("source_type", in.getStr("telegram_file_id").empty() ? "url" : "telegram");
  if (sourceType != "url" && sourceType != "telegram") return Res::err(400, "bad_source_type");
  if (sourceType == "url" && in.getStr("source_url").empty()) return Res::err(400, "source_url_required");
  if (sourceType == "telegram" && in.getStr("telegram_file_id").empty())
    return Res::err(400, "telegram_file_id_required");
  db_.run("INSERT INTO variants(episode_id,quality,voice,language,source_type,source_url,telegram_file_id,"
          "telegram_channel_id,telegram_message_id,file_size,mime,is_reserve,created_at)"
          " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)"
          " ON CONFLICT(episode_id,quality,voice,source_type,source_url,telegram_file_id) DO UPDATE SET"
          " language=excluded.language, telegram_channel_id=excluded.telegram_channel_id,"
          " telegram_message_id=excluded.telegram_message_id, file_size=excluded.file_size,"
          " mime=excluded.mime, is_reserve=excluded.is_reserve",
          {episodeId, in.getStr("quality"), in.getStr("voice"), in.getStr("language", "ru"),
           sourceType, in.getStr("source_url"), in.getStr("telegram_file_id"),
           in.getInt("telegram_channel_id"), in.getInt("telegram_message_id"),
           in.getInt("file_size"), in.getStr("mime", "video/mp4"),
           (int64_t)(in.getBool("is_reserve") ? 1 : 0), at(0)});
  auto r = db_.one("SELECT * FROM variants WHERE episode_id=? AND quality=? AND voice=? AND source_type=?"
                   " AND source_url=? AND telegram_file_id=?",
                   {episodeId, in.getStr("quality"), in.getStr("voice"), sourceType,
                    in.getStr("source_url"), in.getStr("telegram_file_id")});
  return Res::ok(variantJson(*r, true), 201);
}
Res Store::deleteVariant(const User& actor, int64_t variantId) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (!db_.run("DELETE FROM variants WHERE id=?", {variantId})) return Res::err(404, "variant_not_found");
  return Res::ok(Json::object({{"ok", Json(true)}}));
}

Res Store::adminOverview(const User& actor) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only", "admin menu is owner-only");
  Json j = stats();
  j.obj["admin"] = userJson(actor);
  j.obj["telegram_admin_configured"] = Json(telegramAdminConfigured());
  // Never echo the admin id itself back; the owner knows it from env.
  j.obj["telegram_upload"] = Json(telegramAdminConfigured()
                                      ? "only the configured admin Telegram id"
                                      : "only the owner account linked in Telegram");
  Res shows = listShows("");
  j.obj["shows"] = *shows.body.find("shows");
  return Res::ok(j);
}

Res Store::upsertShowLayout(const User& actor, int64_t showId, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only", "admin menu is owner-only");
  if (trim(in.getStr("title")).empty() && showId == 0)
    return Res::err(400, "title_required");
  const Json* seasons = in.find("seasons");
  if (seasons && !seasons->isArr()) return Res::err(400, "seasons_must_be_array");
  // Validate the whole layout before writing anything.
  if (seasons) {
    for (auto& s : seasons->arr) {
      if (!s.isObj() || s.getInt("season_number") <= 0)
        return Res::err(400, "season_number_required");
      const Json* eps = s.find("episodes");
      if (eps && !eps->isArr()) return Res::err(400, "episodes_must_be_array");
      if (!eps) continue;
      for (auto& e : eps->arr) {
        if (!e.isObj() || e.getInt("episode_number") <= 0)
          return Res::err(400, "episode_number_required");
        const Json* vars = e.find("variants");
        if (vars && !vars->isArr()) return Res::err(400, "variants_must_be_array");
        // Shorthand on the episode itself: source_url / telegram_file_id.
        if (!e.getStr("source_url").empty() && extractFirstUrl(e.getStr("source_url")) != e.getStr("source_url"))
          return Res::err(400, "bad_source_url");
        if (vars) for (auto& v : vars->arr) {
          bool hasUrl = !v.getStr("source_url").empty();
          bool hasFile = !v.getStr("telegram_file_id", v.getStr("file_id")).empty();
          if (!hasUrl && !hasFile) return Res::err(400, "variant_source_required",
                                                   "variant needs source_url or telegram_file_id");
          if (hasUrl && extractFirstUrl(v.getStr("source_url")) != v.getStr("source_url"))
            return Res::err(400, "bad_source_url");
        }
      }
    }
  }
  if (showId == 0) {
    Res created = createShow(actor, in, now);
    if (created.status >= 400) return created;
    showId = created.body.getInt("id");
  } else {
    Res updated = updateShow(actor, showId, in);
    if (updated.status >= 400) return updated;
  }
  if (seasons) {
    for (auto& s : seasons->arr) {
      Res sr = upsertSeason(actor, showId, s);
      if (sr.status >= 400) return sr;
      int64_t seasonId = sr.body.getInt("id");
      const Json* eps = s.find("episodes");
      if (!eps) continue;
      for (auto& e : eps->arr) {
        Json epIn = e;
        if (!epIn.find("duration_sec") && e.getInt("duration_min") > 0)
          epIn.obj["duration_sec"] = Json(e.getInt("duration_min") * 60);
        Res er = upsertEpisode(actor, seasonId, epIn);
        if (er.status >= 400) return er;
        int64_t episodeId = er.body.getInt("id");
        std::vector<Json> variants;
        if (const Json* vars = e.find("variants")) variants = vars->arr;
        if (!e.getStr("source_url").empty() || !e.getStr("telegram_file_id").empty()) {
          Json v = Json::object();
          v.obj["source_url"] = Json(e.getStr("source_url"));
          v.obj["telegram_file_id"] = Json(e.getStr("telegram_file_id"));
          v.obj["quality"] = Json(e.getStr("quality"));
          v.obj["voice"] = Json(e.getStr("voice"));
          variants.push_back(v);
        }
        for (auto& v : variants) {
          Json vIn = v;
          if (vIn.getStr("telegram_file_id").empty() && !v.getStr("file_id").empty())
            vIn.obj["telegram_file_id"] = Json(v.getStr("file_id"));
          if (!vIn.find("source_type"))
            vIn.obj["source_type"] =
                Json(vIn.getStr("telegram_file_id").empty() ? "url" : "telegram");
          Res vr = upsertVariant(actor, episodeId, vIn);
          if (vr.status >= 400) return vr;
        }
      }
    }
  }
  Res full = getShow(showId, true);
  full.status = 201;
  return full;
}

Res Store::ingestByName(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  std::string name = in.getStr("name", in.getStr("filename"));
  smart::SmartParse p = parseWithLearning(db_, name);
  if (!p.ok || p.kind != "series")
    return Res::err(422, "cannot_parse_episode", "expected e.g. Show.S02E05.1080p.mkv");
  std::string title = in.getStr("title", p.title);
  if (title.empty()) return Res::err(400, "title_required", "no title before SxxExx token");
  auto show = db_.one("SELECT * FROM shows WHERE title=? COLLATE NOCASE", {title});
  int64_t showId;
  if (show) showId = colInt(*show, "id");
  else {
    Res r = createShow(actor, Json::object({{"title", Json(title)}}), now);
    if (r.status >= 400) return r;
    showId = r.body.getInt("id");
  }
  Res sr = upsertSeason(actor, showId, Json::object({{"season_number", Json((int64_t)p.season)}}));
  int64_t seasonId = sr.body.getInt("id");
  Json epIn = Json::object();
  epIn.obj["episode_number"] = Json((int64_t)p.episode);
  epIn.obj["title"] = Json(in.getStr("episode_title", p.episodeTitle));
  epIn.obj["duration_sec"] = Json(in.getInt("duration_sec"));
  Res er = upsertEpisode(actor, seasonId, epIn);
  int64_t episodeId = er.body.getInt("id");
  Json vIn = in;
  if (!vIn.find("quality") || vIn.getStr("quality").empty()) vIn.obj["quality"] = Json(p.quality);
  if (!vIn.find("voice") || vIn.getStr("voice").empty())
    vIn.obj["voice"] = Json(!p.voiceStudio.empty() ? p.voiceStudio
                            : p.voiceHint == "sub" ? "субтитры"
                            : (p.voiceHint == "dub" ? "дубляж" : ""));
  Res vr = upsertVariant(actor, episodeId, vIn);
  if (vr.status >= 400) return vr;
  Json j = Json::object();
  j.obj["show_id"] = Json(showId);
  j.obj["season"] = Json((int64_t)p.season);
  j.obj["episode"] = Json((int64_t)p.episode);
  j.obj["episode_end"] = Json((int64_t)p.episodeEnd);
  j.obj["episode_id"] = Json(episodeId);
  j.obj["title"] = Json(title);
  j.obj["episode_title"] = Json(p.episodeTitle);
  j.obj["confidence"] = Json((int64_t)p.confidence);
  j.obj["needs_review"] = Json(p.needsReview);
  j.obj["variant"] = vr.body;
  return Res::ok(j, 201);
}

std::optional<Variant> Store::getVariant(int64_t variantId) {
  auto lk = db_.lock();
  auto r = db_.one("SELECT * FROM variants WHERE id=?", {variantId});
  if (!r) return std::nullopt;
  Variant v;
  v.id = colInt(*r, "id"); v.episodeId = colInt(*r, "episode_id");
  v.quality = colStr(*r, "quality"); v.voice = colStr(*r, "voice");
  v.language = colStr(*r, "language"); v.sourceType = colStr(*r, "source_type");
  v.sourceUrl = colStr(*r, "source_url"); v.telegramFileId = colStr(*r, "telegram_file_id");
  v.telegramChannelId = colInt(*r, "telegram_channel_id");
  v.telegramMessageId = colInt(*r, "telegram_message_id");
  v.fileSize = colInt(*r, "file_size"); v.mime = colStr(*r, "mime");
  v.isReserve = colInt(*r, "is_reserve") != 0;
  return v;
}
std::optional<Variant> Store::reserveVariantFor(int64_t episodeId, int64_t excludeVariantId) {
  auto lk = db_.lock();
  auto r = db_.one("SELECT id FROM variants WHERE episode_id=? AND id<>? AND is_reserve=1 ORDER BY id LIMIT 1",
                   {episodeId, excludeVariantId});
  if (!r) return std::nullopt;
  return getVariant(colInt(*r, "id"));
}

// ---------------- progress / continue / next ----------------
void Store::addHistory(int64_t userId, int64_t episodeId, int64_t variantId, int64_t now) {
  // One history row per (user,episode) per hour: progress ticks must not spam it.
  auto recent = db_.one("SELECT id FROM history WHERE user_id=? AND episode_id=? AND played_at>?",
                        {userId, episodeId, now - 3600});
  if (!recent)
    db_.run("INSERT INTO history(user_id,episode_id,variant_id,played_at) VALUES(?,?,?,?)",
            {userId, episodeId, variantId, now});
}

Json Store::nextEpisodeJson(int64_t episodeId) {
  auto lk = db_.lock();
  Json j = Json::object();
  j.obj["next"] = Json();
  j.obj["reason"] = Json("end");
  auto cur = db_.one(
      "SELECT e.episode_number ep, se.season_number sn, se.show_id show_id, se.id season_id"
      " FROM episodes e JOIN seasons se ON se.id=e.season_id WHERE e.id=?", {episodeId});
  if (!cur) { j.obj["reason"] = Json("episode_not_found"); return j; }
  int64_t ep = colInt(*cur, "ep"), sn = colInt(*cur, "sn");
  int64_t showId = colInt(*cur, "show_id"), seasonId = colInt(*cur, "season_id");
  auto describe = [&](const Row& r) {
    Json n = Json::object();
    n.obj["episode_id"] = Json(colInt(r, "id"));
    n.obj["season_number"] = Json(colInt(r, "season_number"));
    n.obj["episode_number"] = Json(colInt(r, "episode_number"));
    n.obj["title"] = Json(colStr(r, "title"));
    return n;
  };
  // Strictly number+1 in the same season.
  auto nxt = db_.one("SELECT e.*, ? season_number FROM episodes e WHERE e.season_id=? AND e.episode_number=?",
                     {sn, seasonId, ep + 1});
  if (nxt) { j.obj["next"] = describe(*nxt); j.obj["reason"] = Json("ok"); return j; }
  // Hole: a higher episode exists in this season but ep+1 is missing -> stop, never jump.
  auto higher = db_.one("SELECT MIN(episode_number) m FROM episodes WHERE season_id=? AND episode_number>?",
                        {seasonId, ep});
  if (higher && !colNull(*higher, "m")) { j.obj["reason"] = Json("hole"); return j; }
  // Season finished: next season must be exactly sn+1, starting at episode 1.
  auto nextSeason = db_.one("SELECT * FROM seasons WHERE show_id=? AND season_number=?", {showId, sn + 1});
  if (!nextSeason) {
    auto higherSeason = db_.one("SELECT MIN(season_number) m FROM seasons WHERE show_id=? AND season_number>?",
                                {showId, sn});
    j.obj["reason"] = Json((higherSeason && !colNull(*higherSeason, "m")) ? "hole" : "end");
    return j;
  }
  auto first = db_.one("SELECT e.*, ? season_number FROM episodes e WHERE e.season_id=? AND e.episode_number=1",
                       {sn + 1, colInt(*nextSeason, "id")});
  if (!first) { j.obj["reason"] = Json("hole"); return j; }  // S(n+1) exists but no E01
  j.obj["next"] = describe(*first);
  j.obj["reason"] = Json("ok");
  return j;
}

Res Store::saveProgress(const User& user, const Json& in, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  int64_t episodeId = in.getInt("episode_id");
  int64_t variantId = in.getInt("variant_id");
  double pos = in.getNum("position_sec", -1);
  double dur = in.getNum("duration_sec", 0);
  if (episodeId <= 0 || pos < 0) return Res::err(400, "episode_id_and_position_required");
  auto ep = db_.one("SELECT duration_sec FROM episodes WHERE id=?", {episodeId});
  if (!ep) return Res::err(404, "episode_not_found");
  if (dur <= 0) dur = (double)colInt(*ep, "duration_sec");
  if (dur > 0 && pos > dur) pos = dur;
  double frac = dur > 0 ? pos / dur : 0;
  bool watched = frac >= kWatchedThreshold;
  db_.run("INSERT INTO progress(user_id,episode_id,variant_id,position_sec,duration_sec,watched,updated_at)"
          " VALUES(?,?,?,?,?,?,?) ON CONFLICT(user_id,episode_id) DO UPDATE SET"
          " variant_id=excluded.variant_id, position_sec=excluded.position_sec,"
          " duration_sec=excluded.duration_sec, watched=excluded.watched, updated_at=excluded.updated_at",
          {user.id, episodeId, variantId, pos, dur, (int64_t)(watched ? 1 : 0), now});
  addHistory(user.id, episodeId, variantId, now);
  Json j = Json::object();
  j.obj["episode_id"] = Json(episodeId);
  j.obj["position_sec"] = Json(pos);
  j.obj["duration_sec"] = Json(dur);
  j.obj["percent"] = Json(frac * 100.0);
  j.obj["watched"] = Json(watched);
  j.obj["progress_interval_sec"] = Json(kProgressIntervalSec);
  if (watched) {
    Json nx = nextEpisodeJson(episodeId);
    j.obj["next"] = nx.obj["next"];
    j.obj["next_reason"] = nx.obj["reason"];  // ok | hole | end
  }
  return Res::ok(j);
}

Res Store::continueWatching(const User& user) {
  auto lk = db_.lock();
  Json arr = Json::array();
  for (auto& r : db_.query(
           "SELECT p.episode_id, p.variant_id, p.position_sec, p.duration_sec, p.updated_at,"
           " e.episode_number, e.title ep_title, se.season_number, sh.id show_id, sh.title show_title,"
           " sh.poster_url FROM progress p JOIN episodes e ON e.id=p.episode_id"
           " JOIN seasons se ON se.id=e.season_id JOIN shows sh ON sh.id=se.show_id"
           " WHERE p.user_id=? AND p.watched=0 AND p.position_sec>5 ORDER BY p.updated_at DESC LIMIT 20",
           {user.id})) {
    Json j = Json::object();
    j.obj["show_id"] = Json(colInt(r, "show_id"));
    j.obj["show_title"] = Json(colStr(r, "show_title"));
    j.obj["poster_url"] = Json(colStr(r, "poster_url"));
    j.obj["episode_id"] = Json(colInt(r, "episode_id"));
    j.obj["variant_id"] = Json(colInt(r, "variant_id"));
    j.obj["season_number"] = Json(colInt(r, "season_number"));
    j.obj["episode_number"] = Json(colInt(r, "episode_number"));
    j.obj["episode_title"] = Json(colStr(r, "ep_title"));
    j.obj["position_sec"] = Json(colNum(r, "position_sec"));
    j.obj["duration_sec"] = Json(colNum(r, "duration_sec"));
    double dur = colNum(r, "duration_sec");
    j.obj["percent"] = Json(dur > 0 ? colNum(r, "position_sec") / dur * 100.0 : 0.0);
    j.obj["updated_at"] = Json(isoUtc(colInt(r, "updated_at")));
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["continue"] = arr;
  return Res::ok(j);
}

Res Store::markWatched(const User& user, int64_t episodeId, bool watched, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  auto ep = db_.one("SELECT duration_sec FROM episodes WHERE id=?", {episodeId});
  if (!ep) return Res::err(404, "episode_not_found");
  double dur = (double)colInt(*ep, "duration_sec");
  db_.run("INSERT INTO progress(user_id,episode_id,variant_id,position_sec,duration_sec,watched,updated_at)"
          " VALUES(?,?,0,?,?,?,?) ON CONFLICT(user_id,episode_id) DO UPDATE SET watched=excluded.watched,"
          " updated_at=excluded.updated_at",
          {user.id, episodeId, watched ? dur : 0.0, dur, (int64_t)(watched ? 1 : 0), now});
  Json j = Json::object();
  j.obj["episode_id"] = Json(episodeId);
  j.obj["watched"] = Json(watched);
  if (watched) {
    Json nx = nextEpisodeJson(episodeId);
    j.obj["next"] = nx.obj["next"];
    j.obj["next_reason"] = nx.obj["reason"];
  }
  return Res::ok(j);
}

// ---------------- favorites / later / history ----------------
Res Store::toggleList(const User& user, const std::string& list, int64_t showId, int64_t now) {
  auto lk = db_.lock();
  if (list != "favorites" && list != "later") return Res::err(400, "bad_list");
  if (!db_.one("SELECT id FROM shows WHERE id=?", {showId})) return Res::err(404, "show_not_found");
  bool exists = db_.one("SELECT 1 x FROM user_lists WHERE user_id=? AND list=? AND show_id=?",
                        {user.id, list, showId}).has_value();
  if (exists) db_.run("DELETE FROM user_lists WHERE user_id=? AND list=? AND show_id=?", {user.id, list, showId});
  else db_.run("INSERT INTO user_lists(user_id,list,show_id,added_at) VALUES(?,?,?,?)",
               {user.id, list, showId, at(now)});
  Json j = Json::object();
  j.obj["list"] = Json(list);
  j.obj["show_id"] = Json(showId);
  j.obj["in_list"] = Json(!exists);
  return Res::ok(j);
}
Res Store::getList(const User& user, const std::string& list) {
  auto lk = db_.lock();
  if (list != "favorites" && list != "later") return Res::err(400, "bad_list");
  Json arr = Json::array();
  for (auto& r : db_.query("SELECT s.* FROM user_lists ul JOIN shows s ON s.id=ul.show_id"
                           " WHERE ul.user_id=? AND ul.list=? ORDER BY ul.added_at DESC",
                           {user.id, list}))
    arr.arr.push_back(showRowJson(r));
  Json j = Json::object();
  j.obj[list] = arr;
  return Res::ok(j);
}
Res Store::history(const User& user, int limit) {
  auto lk = db_.lock();
  if (limit <= 0 || limit > 200) limit = 50;
  Json arr = Json::array();
  for (auto& r : db_.query(
           "SELECT h.episode_id, h.variant_id, h.played_at, e.episode_number, e.title ep_title,"
           " se.season_number, sh.id show_id, sh.title show_title, sh.poster_url,"
           " COALESCE(p.watched,0) watched, COALESCE(p.position_sec,0) position_sec"
           " FROM history h JOIN episodes e ON e.id=h.episode_id JOIN seasons se ON se.id=e.season_id"
           " JOIN shows sh ON sh.id=se.show_id"
           " LEFT JOIN progress p ON p.user_id=h.user_id AND p.episode_id=h.episode_id"
           " WHERE h.user_id=? ORDER BY h.played_at DESC, h.id DESC LIMIT ?",
           {user.id, (int64_t)limit})) {
    Json j = Json::object();
    j.obj["show_id"] = Json(colInt(r, "show_id"));
    j.obj["show_title"] = Json(colStr(r, "show_title"));
    j.obj["poster_url"] = Json(colStr(r, "poster_url"));
    j.obj["episode_id"] = Json(colInt(r, "episode_id"));
    j.obj["variant_id"] = Json(colInt(r, "variant_id"));
    j.obj["season_number"] = Json(colInt(r, "season_number"));
    j.obj["episode_number"] = Json(colInt(r, "episode_number"));
    j.obj["episode_title"] = Json(colStr(r, "ep_title"));
    j.obj["watched"] = Json(colInt(r, "watched") != 0);
    j.obj["position_sec"] = Json(colNum(r, "position_sec"));
    j.obj["played_at"] = Json(isoUtc(colInt(r, "played_at")));
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["history"] = arr;
  return Res::ok(j);
}
Res Store::clearHistory(const User& user) {
  auto lk = db_.lock();
  db_.run("DELETE FROM history WHERE user_id=?", {user.id});
  return Res::ok(Json::object({{"ok", Json(true)}}));
}

// ---------------- notifications ----------------
Res Store::enqueueNotification(int64_t userId, const std::string& type, const std::string& title,
                               const std::string& body, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  if (!userById(userId)) return Res::err(404, "user_not_found");
  int64_t scheduled = nextNonQuiet(now, tzOffsetMin_);  // quiet 23-09 -> 09:00 local
  std::string day = localDayKey(scheduled, tzOffsetMin_);
  auto cnt = db_.one("SELECT COUNT(*) c FROM notifications WHERE user_id=? AND day_key=?", {userId, day});
  if (cnt && colInt(*cnt, "c") >= kMaxNotificationsPerDay)
    return Res::err(429, "notifications_limit", "max 5 per day");
  db_.run("INSERT INTO notifications(user_id,type,title,body,scheduled_for,day_key,created_at)"
          " VALUES(?,?,?,?,?,?,?)",
          {userId, type, title, body, scheduled, day, now});
  Json j = Json::object();
  j.obj["id"] = Json(db_.lastId());
  j.obj["scheduled_for"] = Json(isoUtc(scheduled));
  j.obj["deferred_quiet_hours"] = Json(scheduled != now);
  return Res::ok(j, 201);
}
Res Store::notifyAll(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  std::string title = trim(in.getStr("title"));
  if (title.empty()) return Res::err(400, "title_required");
  int queued = 0, skippedLimit = 0;
  for (auto& r : db_.query("SELECT id FROM users WHERE role IN ('owner','viewer')")) {
    Res one = enqueueNotification(colInt(r, "id"), in.getStr("type", "info"), title,
                                  in.getStr("body"), now);
    if (one.status < 400) queued++;
    else skippedLimit++;
  }
  Json j = Json::object();
  j.obj["queued"] = Json((int64_t)queued);
  j.obj["skipped_daily_limit"] = Json((int64_t)skippedLimit);
  return Res::ok(j, 201);
}
Res Store::listNotifications(const User& user, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  Json arr = Json::array();
  for (auto& r : db_.query("SELECT * FROM notifications WHERE user_id=? AND scheduled_for<=?"
                           " ORDER BY scheduled_for DESC, id DESC LIMIT 50",
                           {user.id, now})) {
    Json j = Json::object();
    j.obj["id"] = Json(colInt(r, "id"));
    j.obj["type"] = Json(colStr(r, "type"));
    j.obj["title"] = Json(colStr(r, "title"));
    j.obj["body"] = Json(colStr(r, "body"));
    j.obj["scheduled_for"] = Json(isoUtc(colInt(r, "scheduled_for")));
    j.obj["read"] = Json(!colNull(r, "read_at"));
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["notifications"] = arr;
  j.obj["quiet_hours"] = Json("23:00-09:00");
  j.obj["max_per_day"] = Json(kMaxNotificationsPerDay);
  j.obj["push"] = Json(false);  // no APNS/FCM in v1: in-app poll + Telegram
  return Res::ok(j);
}
Res Store::markNotificationsRead(const User& user) {
  auto lk = db_.lock();
  db_.run("UPDATE notifications SET read_at=? WHERE user_id=? AND read_at IS NULL", {at(0), user.id});
  return Res::ok(Json::object({{"ok", Json(true)}}));
}
std::vector<Row> Store::dueTelegramNotifications(int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  if (isQuietHour(localHour(now, tzOffsetMin_))) return {};
  return db_.query(
      "SELECT n.id, n.title, n.body, u.telegram_chat_id FROM notifications n"
      " JOIN users u ON u.id=n.user_id"
      " WHERE n.sent_at IS NULL AND n.scheduled_for<=? AND u.telegram_chat_id<>0"
      " AND u.role IN ('owner','viewer') ORDER BY n.scheduled_for LIMIT 50", {now});
}
void Store::markNotificationSent(int64_t id, int64_t now) {
  auto lk = db_.lock();
  db_.run("UPDATE notifications SET sent_at=? WHERE id=?", {at(now), id});
}

// ---------------- offline manifest ----------------
Res Store::offlineManifest(const User& user, int64_t episodeId, int64_t variantId) {
  auto lk = db_.lock();
  (void)user;
  auto ep = db_.one(
      "SELECT e.*, se.season_number, sh.title show_title FROM episodes e"
      " JOIN seasons se ON se.id=e.season_id JOIN shows sh ON sh.id=se.show_id WHERE e.id=?",
      {episodeId});
  if (!ep) return Res::err(404, "episode_not_found");
  std::optional<Row> vr;
  if (variantId > 0)
    vr = db_.one("SELECT * FROM variants WHERE id=? AND episode_id=?", {variantId, episodeId});
  else
    vr = db_.one("SELECT * FROM variants WHERE episode_id=? ORDER BY is_reserve, CAST(quality AS INTEGER) DESC LIMIT 1",
                 {episodeId});
  if (!vr) return Res::err(404, "variant_not_found");
  char code[16];
  std::snprintf(code, sizeof(code), "S%02lldE%02lld", (long long)colInt(*ep, "season_number"),
                (long long)colInt(*ep, "episode_number"));
  std::string ext = colStr(*vr, "mime") == "video/x-matroska" ? "mkv" : "mp4";
  std::string filename = sanitizeFilename(colStr(*ep, "show_title") + " " + code +
                                          (colStr(*vr, "quality").empty() ? "" : " " + colStr(*vr, "quality"))) +
                         "." + ext;
  Json j = Json::object();
  j.obj["episode_id"] = Json(episodeId);
  j.obj["variant_id"] = Json(colInt(*vr, "id"));
  j.obj["show_title"] = Json(colStr(*ep, "show_title"));
  j.obj["season_number"] = Json(colInt(*ep, "season_number"));
  j.obj["episode_number"] = Json(colInt(*ep, "episode_number"));
  j.obj["code"] = Json(std::string(code));
  j.obj["quality"] = Json(colStr(*vr, "quality"));
  j.obj["voice"] = Json(colStr(*vr, "voice"));
  j.obj["file_name"] = Json(filename);
  j.obj["file_size"] = Json(colInt(*vr, "file_size"));  // 0 = unknown until first range reply
  j.obj["mime"] = Json(colStr(*vr, "mime"));
  j.obj["download_path"] = Json("/api/v1/stream/" + std::to_string(colInt(*vr, "id")));
  j.obj["auth"] = Json("Authorization: Bearer <token>");
  j.obj["range_supported"] = Json(true);
  j.obj["resume_supported"] = Json(true);
  j.obj["chunk_bytes"] = Json((int64_t)1048576);
  j.obj["server_stores_video"] = Json(false);
  return Res::ok(j);
}

// ---------------- backup JSON ----------------
Json Store::backupExport() {
  auto lk = db_.lock();
  Json root = Json::object();
  root.obj["app"] = Json("serii");
  root.obj["version"] = Json("1.0.0");
  root.obj["exported_at"] = Json(isoUtc(nowSec()));
  root.obj["warning"] = Json("contains password hashes and telegram file_ids; keep private");
  auto dumpTable = [&](const std::string& table, const std::string& sql) {
    Json arr = Json::array();
    for (auto& r : db_.query(sql)) {
      Json j = Json::object();
      for (auto& [k, v] : r) j.obj[k] = v ? Json(*v) : Json();
      arr.arr.push_back(j);
    }
    root.obj[table] = arr;
  };
  // Sessions/invites/link codes are intentionally NOT exported (live credentials).
  dumpTable("users", "SELECT id,username,display_name,role,password_salt,password_hash,pbkdf2_iter,"
                     "telegram_chat_id,created_at FROM users ORDER BY id");
  dumpTable("shows", "SELECT * FROM shows ORDER BY id");
  dumpTable("seasons", "SELECT * FROM seasons ORDER BY id");
  dumpTable("episodes", "SELECT * FROM episodes ORDER BY id");
  dumpTable("variants", "SELECT * FROM variants ORDER BY id");
  dumpTable("progress", "SELECT * FROM progress");
  dumpTable("user_lists", "SELECT * FROM user_lists");
  dumpTable("history", "SELECT * FROM history ORDER BY id");
  return root;
}

Res Store::backupImport(const User& actor, const Json& in) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (in.getStr("app") != "serii") return Res::err(400, "bad_backup", "app must be serii");
  // Restore replaces catalog + user data in one transaction. The importing
  // owner must exist in the backup or everyone gets locked out: check first.
  const Json* users = in.find("users");
  bool ownerInBackup = false;
  if (users && users->isArr())
    for (auto& u : users->arr)
      if (u.getStr("username") == actor.username && u.getStr("role") == "owner") ownerInBackup = true;
  if (!ownerInBackup)
    return Res::err(422, "owner_not_in_backup", "backup must contain current owner as owner");
  auto rowsOf = [&](const std::string& t) -> std::vector<Json> {
    const Json* p = in.find(t);
    return (p && p->isArr()) ? p->arr : std::vector<Json>{};
  };
  db_.exec("BEGIN");
  try {
    db_.exec("DELETE FROM history; DELETE FROM user_lists; DELETE FROM progress;"
             "DELETE FROM notifications; DELETE FROM variants; DELETE FROM episodes;"
             "DELETE FROM seasons; DELETE FROM shows; DELETE FROM sessions;"
             "DELETE FROM invites; DELETE FROM telegram_link_codes; DELETE FROM users;");
    for (auto& u : rowsOf("users"))
      db_.run("INSERT INTO users(id,username,display_name,role,password_salt,password_hash,pbkdf2_iter,"
              "telegram_chat_id,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
              {u.getInt("id"), u.getStr("username"), u.getStr("display_name"), u.getStr("role", "viewer"),
               u.getStr("password_salt"), u.getStr("password_hash"),
               u.getInt("pbkdf2_iter", 100000), u.getInt("telegram_chat_id"), u.getInt("created_at")});
    for (auto& s : rowsOf("shows"))
      db_.run("INSERT INTO shows(id,title,original_title,year,description,poster_url,backdrop_url,"
              "genres,rating,kind,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
              {s.getInt("id"), s.getStr("title"), s.getStr("original_title"), s.getInt("year"),
               s.getStr("description"), s.getStr("poster_url"), s.getStr("backdrop_url"),
               s.getStr("genres"), s.getNum("rating"), s.getStr("kind", "series"),
               s.getStr("status"), s.getInt("created_at")});
    for (auto& s : rowsOf("seasons"))
      db_.run("INSERT INTO seasons(id,show_id,season_number,title) VALUES(?,?,?,?)",
              {s.getInt("id"), s.getInt("show_id"), s.getInt("season_number"), s.getStr("title")});
    for (auto& e : rowsOf("episodes"))
      db_.run("INSERT INTO episodes(id,season_id,episode_number,title,duration_sec,air_date)"
              " VALUES(?,?,?,?,?,?)",
              {e.getInt("id"), e.getInt("season_id"), e.getInt("episode_number"), e.getStr("title"),
               e.getInt("duration_sec"), e.getStr("air_date")});
    for (auto& v : rowsOf("variants"))
      db_.run("INSERT INTO variants(id,episode_id,quality,voice,language,source_type,source_url,"
              "telegram_file_id,telegram_channel_id,telegram_message_id,file_size,mime,is_reserve,created_at)"
              " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
              {v.getInt("id"), v.getInt("episode_id"), v.getStr("quality"), v.getStr("voice"),
               v.getStr("language", "ru"), v.getStr("source_type", "url"), v.getStr("source_url"),
               v.getStr("telegram_file_id"), v.getInt("telegram_channel_id"),
               v.getInt("telegram_message_id"), v.getInt("file_size"), v.getStr("mime", "video/mp4"),
               v.getInt("is_reserve"), v.getInt("created_at")});
    for (auto& p : rowsOf("progress"))
      db_.run("INSERT OR IGNORE INTO progress(user_id,episode_id,variant_id,position_sec,duration_sec,"
              "watched,updated_at) VALUES(?,?,?,?,?,?,?)",
              {p.getInt("user_id"), p.getInt("episode_id"), p.getInt("variant_id"),
               p.getNum("position_sec"), p.getNum("duration_sec"), p.getInt("watched"),
               p.getInt("updated_at")});
    for (auto& l : rowsOf("user_lists"))
      db_.run("INSERT OR IGNORE INTO user_lists(user_id,list,show_id,added_at) VALUES(?,?,?,?)",
              {l.getInt("user_id"), l.getStr("list"), l.getInt("show_id"), l.getInt("added_at")});
    db_.exec("COMMIT");
  } catch (const std::exception& e) {
    db_.exec("ROLLBACK");
    return Res::err(422, "import_failed", e.what());
  }
  Json j = Json::object();
  j.obj["ok"] = Json(true);
  j.obj["note"] = Json("all sessions revoked; log in again");
  return Res::ok(j);
}

// ---------------- telegram ----------------
Res Store::createTelegramLinkCode(const User& user, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  std::string code = randomHex(4);  // 8 hex chars, 10 minutes
  db_.run("INSERT INTO telegram_link_codes(code_hash,user_id,expires_at) VALUES(?,?,?)",
          {sha256Hex(code), user.id, now + 600});
  Json j = Json::object();
  j.obj["link_code"] = Json(code);
  j.obj["expires_at"] = Json(isoUtc(now + 600));
  j.obj["how"] = Json("send to the bot: /link " + code);
  return Res::ok(j, 201);
}
Res Store::linkTelegramByCode(const std::string& code, int64_t chatId, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  auto r = db_.one("SELECT * FROM telegram_link_codes WHERE code_hash=?", {sha256Hex(trim(code))});
  if (!r) return Res::err(404, "link_code_not_found");
  if (colInt(*r, "expires_at") < now) return Res::err(410, "link_code_expired");
  db_.run("UPDATE users SET telegram_chat_id=? WHERE id=?", {chatId, colInt(*r, "user_id")});
  db_.run("DELETE FROM telegram_link_codes WHERE code_hash=?", {sha256Hex(trim(code))});
  return Res::ok(userJson(*userById(colInt(*r, "user_id"))));
}
std::optional<User> Store::userByTelegram(int64_t chatId) {
  auto lk = db_.lock();
  if (chatId == 0) return std::nullopt;
  auto r = db_.one("SELECT id FROM users WHERE telegram_chat_id=?", {chatId});
  if (!r) return std::nullopt;
  return userById(colInt(*r, "id"));
}

bool Store::isTelegramAdmin(int64_t telegramUserId) {
  auto lk = db_.lock();
  if (telegramUserId == 0) return false;
  if (adminTelegramId_ != 0) return telegramUserId == adminTelegramId_;
  auto user = userByTelegram(telegramUserId);  // fallback: linked owner only
  return user && user->isOwner();
}

std::optional<Res> Store::telegramAdminGate(const Json& in) {
  // Reserve channel is configured by the owner and the bot is its admin;
  // the bot sets this flag only for that exact channel id.
  if (in.getBool("from_reserve_channel")) return std::nullopt;
  int64_t sender = in.getInt("sender_telegram_id",
                             in.getInt("telegram_user_id", in.getInt("from_id")));
  if (!isTelegramAdmin(sender))
    return Res::err(403, "admin_only",
                    "episodes are accepted only from the GosaKino admin Telegram id");
  return std::nullopt;
}

Res Store::ingestTelegramFile(const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (auto denied = telegramAdminGate(in)) return *denied;
  std::string fileId = in.getStr("telegram_file_id", in.getStr("file_id"));
  if (fileId.empty()) return Res::err(400, "file_id_required");
  std::string name = in.getStr("file_name");
  std::string caption = in.getStr("caption");
  std::string chosenName = caption.empty() ? name : caption;
  smart::SmartParse p = parseWithLearning(db_, chosenName);
  if ((!p.ok || p.title.empty()) && !name.empty() && name != chosenName) {
    smart::SmartParse byFile = parseWithLearning(db_, name);
    if (byFile.ok && (byFile.confidence > p.confidence || p.title.empty())) {
      p = byFile;
      chosenName = name;
    }
  }
  if (!p.ok || p.kind != "series")
    return Res::err(422, "cannot_parse_episode", "caption/file_name must contain S02E05");
  // Ingest acts as the (single) owner for catalog writes.
  auto ownerRow = db_.one("SELECT id FROM users WHERE role='owner' ORDER BY id LIMIT 1");
  if (!ownerRow) return Res::err(409, "no_owner_yet");
  auto owner = userById(colInt(*ownerRow, "id"));
  Json v = Json::object();
  v.obj["name"] = Json(chosenName);
  if (!in.getStr("title").empty()) v.obj["title"] = Json(in.getStr("title"));
  v.obj["source_type"] = Json("telegram");
  v.obj["telegram_file_id"] = Json(fileId);
  v.obj["telegram_channel_id"] = Json(in.getInt("telegram_channel_id", in.getInt("chat_id")));
  v.obj["telegram_message_id"] = Json(in.getInt("telegram_message_id", in.getInt("message_id")));
  v.obj["file_size"] = Json(in.getInt("file_size"));
  v.obj["mime"] = Json(in.getStr("mime", "video/mp4"));
  v.obj["is_reserve"] = Json(in.getBool("is_reserve", true));
  if (!in.getStr("quality").empty()) v.obj["quality"] = Json(in.getStr("quality"));
  if (!in.getStr("voice").empty()) v.obj["voice"] = Json(in.getStr("voice"));
  return ingestByName(*owner, v, now);
}

Res Store::ingestTelegramLink(const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (auto denied = telegramAdminGate(in)) return *denied;
  std::string text = in.getStr("text", in.getStr("caption"));
  std::string url = in.getStr("url", in.getStr("source_url"));
  if (url.empty()) url = extractFirstUrl(text);
  if (url.empty() || extractFirstUrl(url) != url)
    return Res::err(400, "url_required", "send an http(s) link plus e.g. Title S01E01");
  std::string name = in.getStr("name", in.getStr("file_name"));
  if (name.empty()) {
    // Name is the message text without the link itself.
    name = text;
    size_t at = name.find(url);
    if (at != std::string::npos) name.erase(at, url.size());
    name = trim(name);
  }
  smart::SmartParse p = parseWithLearning(db_, name);
  if (!p.ok || p.kind != "series")
    return Res::err(422, "cannot_parse_episode",
                    "text must contain S01E01, e.g. Title S01E01 https://...");
  auto ownerRow = db_.one("SELECT id FROM users WHERE role='owner' ORDER BY id LIMIT 1");
  if (!ownerRow) return Res::err(409, "no_owner_yet");
  auto owner = userById(colInt(*ownerRow, "id"));
  Json v = Json::object();
  v.obj["name"] = Json(name);
  if (!in.getStr("title").empty()) v.obj["title"] = Json(in.getStr("title"));
  v.obj["source_type"] = Json("url");
  v.obj["source_url"] = Json(url);
  v.obj["is_reserve"] = Json(in.getBool("is_reserve", false));
  if (!in.getStr("quality").empty()) v.obj["quality"] = Json(in.getStr("quality"));
  if (!in.getStr("voice").empty()) v.obj["voice"] = Json(in.getStr("voice"));
  if (in.getInt("duration_sec") > 0) v.obj["duration_sec"] = Json(in.getInt("duration_sec"));
  return ingestByName(*owner, v, now);
}

std::string Store::kvGet(const std::string& key, const std::string& def) {
  auto lk = db_.lock();
  auto r = db_.one("SELECT value FROM kv WHERE key=?", {key});
  return r ? colStr(*r, "value", def) : def;
}
void Store::kvSet(const std::string& key, const std::string& value) {
  auto lk = db_.lock();
  db_.run("INSERT INTO kv(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
          {key, value});
}
Res Store::scheduleList(int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  Json arr = Json::array();
  for (auto& r : db_.query(
           "SELECT * FROM gk_schedule WHERE air_at>=? ORDER BY air_at LIMIT 100",
           {now - 7 * 24 * 3600})) {
    Json j = Json::object();
    j.obj["id"] = Json(colInt(r, "id"));
    j.obj["title"] = Json(colStr(r, "title"));
    j.obj["season"] = Json(colInt(r, "season"));
    j.obj["episode"] = Json(colInt(r, "episode"));
    j.obj["air_at"] = Json(isoUtc(colInt(r, "air_at")));
    j.obj["note"] = Json(colStr(r, "note"));
    arr.arr.push_back(j);
  }
  // Episodes with an air_date are part of the same schedule.
  for (auto& r : db_.query(
           "SELECT s.title t,se.season_number sn,e.episode_number en,e.air_date ad"
           " FROM episodes e JOIN seasons se ON se.id=e.season_id"
           " JOIN shows s ON s.id=se.show_id WHERE e.air_date<>''"
           " ORDER BY e.air_date LIMIT 100")) {
    Json j = Json::object();
    j.obj["id"] = Json((int64_t)0);
    j.obj["title"] = Json(colStr(r, "t"));
    j.obj["season"] = Json(colInt(r, "sn"));
    j.obj["episode"] = Json(colInt(r, "en"));
    j.obj["air_at"] = Json(colStr(r, "ad"));
    j.obj["note"] = Json("");
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["schedule"] = arr;
  return Res::ok(j);
}
Res Store::scheduleAdd(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  std::string title = trim(in.getStr("title"));
  int64_t airAt = in.getInt("air_at");
  if (title.empty() || airAt <= 0)
    return Res::err(400, "title_and_air_at_required", "air_at = unix seconds");
  db_.run("INSERT INTO gk_schedule(title,season,episode,air_at,note,created_by,created_at)"
          " VALUES(?,?,?,?,?,?,?)",
          {title, in.getInt("season"), in.getInt("episode"), airAt,
           in.getStr("note"), actor.telegramChatId, at(now)});
  Json j = Json::object();
  j.obj["id"] = Json(db_.lastId());
  j.obj["ok"] = Json(true);
  return Res::ok(j, 201);
}
Res Store::scheduleDelete(const User& actor, int64_t id) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  if (!db_.run("DELETE FROM gk_schedule WHERE id=?", {id}))
    return Res::err(404, "schedule_not_found");
  return Res::ok(Json::object({{"ok", Json(true)}}));
}

// ---------------- ingest conveyor + bot login ----------------
namespace {
// Canonical quality ladder: strictly this order, never in parallel.
const int kConveyorQualities[] = {240, 360, 480, 720, 1080, 1440, 2160};
bool conveyorQualityOk(int q) {
  for (int v : kConveyorQualities) if (v == q) return true;
  return false;
}
// Accepts 720, "720", "720p", "4K"/"2160p". 0 = unparsable.
int parseQualityValue(const Json& v) {
  if (v.type == Json::Type::Num) return (int)v.n;
  if (v.type != Json::Type::Str) return 0;
  std::string s = toLower(trim(v.s));
  if (s == "4k" || s == "uhd") return 2160;
  if (!s.empty() && s.back() == 'p') s.pop_back();
  try { return std::stoi(s); } catch (...) { return 0; }
}
std::vector<int> csvQualities(const std::string& csv) {
  std::vector<int> out;
  for (auto& part : split(csv, ','))
    if (!trim(part).empty()) { try { out.push_back(std::stoi(trim(part))); } catch (...) {} }
  return out;
}
std::string qualitiesCsv(const std::vector<int>& qs) {
  std::string out;
  for (int q : qs) { if (!out.empty()) out += ","; out += std::to_string(q); }
  return out;
}
Json qualitiesJson(const std::vector<int>& qs) {
  Json arr = Json::array();
  for (int q : qs) arr.arr.push_back(Json((int64_t)q));
  return arr;
}
Json conveyorTaskJson(const Row& r) {
  auto pending = csvQualities(colStr(r, "pending_qualities"));
  auto done = csvQualities(colStr(r, "done_qualities"));
  Json j = Json::object();
  j.obj["id"] = Json(colInt(r, "id"));
  j.obj["task_id"] = Json(colInt(r, "id"));
  j.obj["episode_id"] = Json(colInt(r, "episode_id"));
  j.obj["title"] = Json(colStr(r, "title"));
  j.obj["source_url"] = Json(colStr(r, "source_url"));
  j.obj["status"] = Json(colStr(r, "status"));
  j.obj["qualities"] = qualitiesJson(csvQualities(colStr(r, "qualities")));
  j.obj["pending_qualities"] = qualitiesJson(pending);
  j.obj["remaining_qualities"] = qualitiesJson(pending);
  j.obj["done_qualities"] = qualitiesJson(done);
  int64_t cur = colInt(r, "current_quality");
  j.obj["current_quality"] = cur ? Json(cur) : Json(nullptr);
  j.obj["next_quality"] = pending.empty() ? Json(nullptr) : Json((int64_t)pending[0]);
  j.obj["downloaded_percent"] = Json(colNum(r, "downloaded_percent"));
  j.obj["partial_deleted"] = Json(colInt(r, "partial_deleted") != 0);
  j.obj["last_error"] = Json(colStr(r, "last_error"));
  j.obj["attempts"] = Json(colInt(r, "attempts"));
  j.obj["created_at"] = Json(isoUtc(colInt(r, "created_at")));
  j.obj["updated_at"] = Json(isoUtc(colInt(r, "updated_at")));
  return j;
}
// Session token at rest in bot_login_codes: XOR with SHA-256(code), hex.
// Only whoever holds the code (the TV polling status) can recover it.
std::string tokenCipher(const std::string& token, const std::string& code) {
  std::string keyHex = sha256Hex(code);
  std::string out;
  char buf[3];
  for (size_t i = 0; i < token.size(); i++) {
    unsigned int kb = 0;
    std::sscanf(keyHex.c_str() + (i % 32) * 2, "%2x", &kb);
    std::snprintf(buf, sizeof(buf), "%02x", (unsigned char)token[i] ^ kb);
    out += buf;
  }
  return out;
}
std::string tokenDecipher(const std::string& cipherHex, const std::string& code) {
  std::string keyHex = sha256Hex(code), out;
  for (size_t i = 0; i + 1 < cipherHex.size(); i += 2) {
    unsigned int cb = 0, kb = 0;
    std::sscanf(cipherHex.c_str() + i, "%2x", &cb);
    std::sscanf(keyHex.c_str() + ((i / 2) % 32) * 2, "%2x", &kb);
    out += (char)(cb ^ kb);
  }
  return out;
}
}  // namespace

Res Store::conveyorEnqueue(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  now = at(now);
  int64_t episodeId = in.getInt("episode_id");
  if (episodeId <= 0) return Res::err(400, "episode_id_required");
  if (!db_.one("SELECT id FROM episodes WHERE id=?", {episodeId}))
    return Res::err(404, "episode_not_found");
  std::string sourceUrl = trim(in.getStr("source_url", in.getStr("url")));
  if (sourceUrl.empty() || extractFirstUrl(sourceUrl) != sourceUrl)
    return Res::err(400, "bad_source_url", "source_url must be one http(s) URL");
  std::vector<int> qualities;
  const Json* qIn = in.find("qualities");
  if (!qIn) {
    for (int q : kConveyorQualities) qualities.push_back(q);
  } else {
    if (!qIn->isArr() || qIn->arr.empty())
      return Res::err(400, "bad_qualities", "qualities: [240,360,480,720,1080,1440,2160]");
    for (auto& item : qIn->arr) {
      int q = parseQualityValue(item);
      if (!conveyorQualityOk(q))
        return Res::err(400, "bad_quality", "allowed: 240 360 480 720 1080 1440 2160");
      if (std::find(qualities.begin(), qualities.end(), q) == qualities.end())
        qualities.push_back(q);
    }
    // Ladder order always wins over input order: 240 first, 2160 last.
    std::sort(qualities.begin(), qualities.end(), [](int a, int b) {
      auto rank = [](int q) {
        for (int i = 0; i < 7; i++) if (kConveyorQualities[i] == q) return i;
        return 99;
      };
      return rank(a) < rank(b);
    });
  }
  std::string csv = qualitiesCsv(qualities);
  db_.run("INSERT INTO ingest_queue(episode_id,title,source_url,qualities,"
          "pending_qualities,status,created_by,created_at,updated_at)"
          " VALUES(?,?,?,?,?,'queued',?,?,?)",
          {episodeId, trim(in.getStr("title")), sourceUrl, csv, csv, actor.id, now, now});
  auto r = db_.one("SELECT * FROM ingest_queue WHERE id=?", {db_.lastId()});
  Json j = conveyorTaskJson(*r);
  j.obj["task"] = conveyorTaskJson(*r);
  return Res::ok(j, 201);
}

Res Store::conveyorList(const User& actor) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  Json arr = Json::array();
  int64_t active = 0;
  for (auto& r : db_.query("SELECT * FROM ingest_queue ORDER BY id LIMIT 200")) {
    if (colStr(r, "status") == "downloading") active = colInt(r, "id");
    arr.arr.push_back(conveyorTaskJson(r));
  }
  Json j = Json::object();
  j.obj["tasks"] = arr;
  j.obj["active_task_id"] = active ? Json(active) : Json(nullptr);
  return Res::ok(j);
}

Res Store::conveyorNext(const User& actor, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  now = at(now);
  // One active task at a time: a second claim returns the running task
  // instead of starting another download (disk/RAM stay bounded).
  if (auto active = db_.one(
          "SELECT * FROM ingest_queue WHERE status='downloading' ORDER BY id LIMIT 1")) {
    Json j = Json::object();
    j.obj["claimed"] = Json(false);
    j.obj["active"] = Json(true);
    j.obj["task"] = conveyorTaskJson(*active);
    return Res::ok(j);
  }
  while (true) {
    auto next = db_.one("SELECT * FROM ingest_queue WHERE status IN ('queued','paused')"
                        " ORDER BY id LIMIT 1");
    if (!next) {
      Json j = Json::object();
      j.obj["claimed"] = Json(false);
      j.obj["active"] = Json(false);
      j.obj["task"] = Json(nullptr);
      return Res::ok(j);
    }
    auto pending = csvQualities(colStr(*next, "pending_qualities"));
    if (pending.empty()) {  // defensive: nothing left -> done, look further
      db_.run("UPDATE ingest_queue SET status='done',current_quality=0,updated_at=? WHERE id=?",
              {now, colInt(*next, "id")});
      continue;
    }
    db_.run("UPDATE ingest_queue SET status='downloading',current_quality=?,"
            "downloaded_percent=0,partial_deleted=0,updated_at=? WHERE id=?",
            {(int64_t)pending[0], now, colInt(*next, "id")});
    auto r = db_.one("SELECT * FROM ingest_queue WHERE id=?", {colInt(*next, "id")});
    Json j = Json::object();
    j.obj["claimed"] = Json(true);
    j.obj["active"] = Json(true);
    j.obj["task"] = conveyorTaskJson(*r);
    j.obj["quality"] = Json((int64_t)pending[0]);
    return Res::ok(j);
  }
}

Res Store::conveyorComplete(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  now = at(now);
  int64_t taskId = in.getInt("task_id", in.getInt("id"));
  auto task = db_.one("SELECT * FROM ingest_queue WHERE id=?", {taskId});
  if (!task) return Res::err(404, "task_not_found");
  if (colStr(*task, "status") != "downloading")
    return Res::err(409, "task_not_downloading", "claim it via conveyor/next first");
  std::string fileId = trim(in.getStr("telegram_file_id", in.getStr("file_id")));
  if (fileId.empty()) return Res::err(400, "telegram_file_id_required");
  int current = (int)colInt(*task, "current_quality");
  int quality = current;
  if (const Json* q = in.find("quality")) quality = parseQualityValue(*q);
  if (quality != current)
    return Res::err(409, "quality_out_of_order",
                    "qualities go strictly in order; current is " +
                        std::to_string(current));
  // Publish first, only then mark done: a crash between the two re-publishes
  // the same variant (upsert), never loses a finished quality.
  Json vIn = Json::object();
  vIn.obj["source_type"] = Json("telegram");
  vIn.obj["telegram_file_id"] = Json(fileId);
  vIn.obj["quality"] = Json(std::to_string(quality) + "p");
  vIn.obj["voice"] = Json(in.getStr("voice"));
  vIn.obj["language"] = Json(in.getStr("language", "ru"));
  vIn.obj["file_size"] = Json(in.getInt("file_size"));
  vIn.obj["mime"] = Json(in.getStr("mime", "video/mp4"));
  vIn.obj["telegram_channel_id"] = Json(in.getInt("telegram_channel_id"));
  vIn.obj["telegram_message_id"] = Json(in.getInt("telegram_message_id"));
  Res vr = upsertVariant(actor, colInt(*task, "episode_id"), vIn);
  if (vr.status >= 400) return vr;
  auto pending = csvQualities(colStr(*task, "pending_qualities"));
  auto done = csvQualities(colStr(*task, "done_qualities"));
  pending.erase(std::remove(pending.begin(), pending.end(), quality), pending.end());
  if (std::find(done.begin(), done.end(), quality) == done.end()) done.push_back(quality);
  bool finished = pending.empty();
  db_.run("UPDATE ingest_queue SET pending_qualities=?,done_qualities=?,"
          "current_quality=?,status=?,downloaded_percent=0,partial_deleted=0,"
          "last_error='',updated_at=? WHERE id=?",
          {qualitiesCsv(pending), qualitiesCsv(done),
           (int64_t)(finished ? 0 : pending[0]),
           std::string(finished ? "done" : "downloading"), now, taskId});
  auto r = db_.one("SELECT * FROM ingest_queue WHERE id=?", {taskId});
  Json j = conveyorTaskJson(*r);
  j.obj["task"] = conveyorTaskJson(*r);
  j.obj["variant"] = vr.body;
  j.obj["published_quality"] = Json((int64_t)quality);
  // Worker contract: delete the local file now, then download next_quality
  // (same task, still the only active one) or claim the next task.
  j.obj["delete_local_file"] = Json(true);
  return Res::ok(j);
}

Res Store::conveyorFail(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  now = at(now);
  int64_t taskId = in.getInt("task_id", in.getInt("id"));
  auto task = db_.one("SELECT * FROM ingest_queue WHERE id=?", {taskId});
  if (!task) return Res::err(404, "task_not_found");
  if (colStr(*task, "status") != "downloading")
    return Res::err(409, "task_not_downloading");
  std::string reason = toLower(trim(in.getStr("reason", "error")));
  if (reason != "disk_full" && reason != "error")
    return Res::err(400, "bad_reason", "reason: disk_full|error");
  double percent = in.getNum("downloaded_percent", in.getNum("percent"));
  if (percent < 0) percent = 0;
  if (percent > 100) percent = 100;
  // disk_full (e.g. died at 60%): the partial file is deleted by the worker,
  // the task pauses, published qualities stay published, and the resume
  // re-downloads only the current + remaining qualities.
  bool partialDeleted = in.getBool("partial_deleted", reason == "disk_full");
  std::string status = reason == "disk_full" ? "paused" : "queued";
  db_.run("UPDATE ingest_queue SET status=?,downloaded_percent=?,partial_deleted=?,"
          "last_error=?,attempts=attempts+1,updated_at=? WHERE id=?",
          {status, percent, (int64_t)(partialDeleted ? 1 : 0), reason, now, taskId});
  auto r = db_.one("SELECT * FROM ingest_queue WHERE id=?", {taskId});
  Json j = conveyorTaskJson(*r);
  j.obj["task"] = conveyorTaskJson(*r);
  j.obj["reason"] = Json(reason);
  j.obj["delete_partial_file"] = Json(true);
  j.obj["resume_quality"] = Json(colInt(*r, "current_quality"));
  return Res::ok(j);
}

Res Store::botLoginStart(const Json& in, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  db_.run("DELETE FROM bot_login_codes WHERE expires_at<?", {now});
  auto cnt = db_.one("SELECT COUNT(*) c FROM bot_login_codes WHERE status='pending'");
  if (cnt && colInt(*cnt, "c") >= 100)
    return Res::err(429, "too_many_login_codes", "try again in a few minutes");
  std::string code = randomHex(8);  // 16 hex chars, shown once, stored hashed
  std::string deviceId = trim(in.getStr("device_id", "bot-login"));
  if (deviceId.empty() || deviceId.size() > 64) deviceId = "bot-login";
  db_.run("INSERT INTO bot_login_codes(code_hash,device_id,device_name,created_at,expires_at)"
          " VALUES(?,?,?,?,?)",
          {sha256Hex(code), deviceId, in.getStr("device_name"), now, now + kBotLoginTtlSec});
  Json j = Json::object();
  j.obj["code"] = Json(code);
  // The TV QR encodes exactly this deep_link; no separate QR endpoint.
  j.obj["deep_link"] = Json("https://t.me/VideoSoboyBot?start=gosakino_" + code);
  j.obj["expires"] = Json(isoUtc(now + kBotLoginTtlSec));
  j.obj["expires_at"] = Json(isoUtc(now + kBotLoginTtlSec));
  j.obj["ttl_sec"] = Json(kBotLoginTtlSec);
  j.obj["status"] = Json("pending");
  return Res::ok(j, 201);
}

Res Store::botLoginConfirm(const Json& in, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  std::string code = trim(in.getStr("code"));
  // The bot passes the payload after gosakino_ or the whole start payload.
  if (startsWith(code, "gosakino_")) code = code.substr(9);
  int64_t telegramId = in.getInt("telegram_id", in.getInt("telegram_user_id"));
  auto row = db_.one("SELECT * FROM bot_login_codes WHERE code_hash=?", {sha256Hex(code)});
  if (!row) {
    // Apps (TV QR / phone button) generate the code locally and open
    // t.me/VideoSoboyBot?start=gosakino_<code>: it was never registered
    // via bot-login/start. The trusted bot confirming as admin registers
    // it on the spot; a stranger still gets 403 and nothing is stored.
    bool codeOk = code.size() >= 6 && code.size() <= 32;
    for (char c : code)
      if (!std::isalnum((unsigned char)c) && c != '-' && c != '_') codeOk = false;
    if (!codeOk) return Res::err(404, "login_code_not_found");
    auto linked0 = userByTelegram(telegramId);
    bool allowed0 = telegramId != 0 &&
                    (isTelegramAdmin(telegramId) || (linked0 && linked0->isOwner()));
    if (!allowed0)
      return Res::err(403, "admin_only",
                      "bot login can be confirmed only by the GosaKino admin/owner");
    db_.run("INSERT OR IGNORE INTO bot_login_codes(code_hash,device_id,"
            "device_name,created_at,expires_at) VALUES(?,?,?,?,?)",
            {sha256Hex(code), trim(in.getStr("device_id", "bot-login")),
             in.getStr("device_name"), now, now + kBotLoginTtlSec});
    row = db_.one("SELECT * FROM bot_login_codes WHERE code_hash=?", {sha256Hex(code)});
    if (!row) return Res::err(404, "login_code_not_found");
  }
  if (colInt(*row, "expires_at") < now) return Res::err(410, "login_code_expired");
  if (colStr(*row, "status") == "confirmed")
    return Res::err(409, "login_code_already_confirmed");
  // Only the admin Telegram id or the linked owner may confirm. A stranger
  // gets 403 and the code stays pending for the real owner.
  auto linked = userByTelegram(telegramId);
  bool allowed = telegramId != 0 &&
                 (isTelegramAdmin(telegramId) || (linked && linked->isOwner()));
  if (!allowed)
    return Res::err(403, "admin_only",
                    "bot login can be confirmed only by the GosaKino admin/owner");
  std::optional<User> user = linked;
  if (!user) {
    if (auto ownerRow = db_.one("SELECT id FROM users WHERE role='owner' ORDER BY id LIMIT 1"))
      user = userById(colInt(*ownerRow, "id"));
  }
  if (!user) {
    // First run ever: the admin confirming creates the owner account.
    Res created = createUserInternal("tg_" + std::to_string(telegramId), randomHex(16),
                                     trim(in.getStr("name")), "owner", now);
    if (created.status >= 400) return created;
    user = userById(created.body.getInt("id"));
  }
  if (!user->active()) return Res::err(403, "account_disabled");
  // Link (or re-link) this Telegram id to the account; one Telegram id
  // belongs to exactly one account.
  db_.run("UPDATE users SET telegram_chat_id=0 WHERE telegram_chat_id=? AND id<>?",
          {telegramId, user->id});
  db_.run("UPDATE users SET telegram_chat_id=? WHERE id=?", {telegramId, user->id});
  if (!trim(in.getStr("name")).empty() && user->displayName.empty())
    db_.run("UPDATE users SET display_name=? WHERE id=?", {trim(in.getStr("name")), user->id});
  user = userById(user->id);
  Res session = createSession(*user, colStr(*row, "device_id", "bot-login"),
                              colStr(*row, "device_name"), now);
  if (session.status >= 400) return session;  // e.g. 3 devices: code stays pending
  db_.run("UPDATE bot_login_codes SET status='confirmed',telegram_id=?,user_id=?,"
          "token_cipher=?,confirmed_at=? WHERE code_hash=?",
          {telegramId, user->id, tokenCipher(session.body.getStr("token"), code), now,
           sha256Hex(code)});
  Json j = session.body;
  j.obj["status"] = Json("confirmed");
  return Res::ok(j);
}

Res Store::botLoginStatus(const std::string& codeIn, int64_t now) {
  auto lk = db_.lock();
  now = at(now);
  std::string code = trim(codeIn);
  if (startsWith(code, "gosakino_")) code = code.substr(9);
  auto row = db_.one("SELECT * FROM bot_login_codes WHERE code_hash=?", {sha256Hex(code)});
  Json j = Json::object();
  if (!row) {  // unknown code looks exactly like an expired one
    j.obj["status"] = Json("expired");
    return Res::ok(j);
  }
  if (colStr(*row, "status") == "pending") {
    j.obj["status"] = Json(colInt(*row, "expires_at") < now ? "expired" : "pending");
    return Res::ok(j);
  }
  // Confirmed: token is handed out exactly once, and only inside the TTL.
  bool delivered = colInt(*row, "token_delivered") != 0;
  if (!delivered && colInt(*row, "expires_at") < now) {
    db_.run("UPDATE bot_login_codes SET token_cipher='' WHERE code_hash=?",
            {sha256Hex(code)});
    j.obj["status"] = Json("expired");
    return Res::ok(j);
  }
  j.obj["status"] = Json("confirmed");
  if (auto user = userById(colInt(*row, "user_id"))) j.obj["user"] = userJson(*user);
  if (!delivered) {
    j.obj["token"] = Json(tokenDecipher(colStr(*row, "token_cipher"), code));
    db_.run("UPDATE bot_login_codes SET token_delivered=1,token_cipher=''"
            " WHERE code_hash=?",
            {sha256Hex(code)});
  }
  return Res::ok(j);
}

// ---------------- smart brain (rules+statistics, no LLM) ----------------
namespace {
// Learned corrections relevant to one name: exact raw/title keys plus a
// bounded set of title aliases for fuzzy matching. Never loads the table.
std::vector<smart::Correction> loadCorrections(Db& db, const std::string& rawName,
                                               const smart::SmartParse& parsed) {
  std::vector<smart::Correction> out;
  for (auto& r : db.query(
           "SELECT raw_key,field,value,count FROM gk_ai_corrections"
           " WHERE raw_key IN (?,?) OR (field='title' AND count>=2)"
           " ORDER BY count DESC LIMIT 200",
           {smart::normalizeKey(rawName), parsed.normalizedTitle}))
    out.push_back({colStr(r, "raw_key"), colStr(r, "field"), colStr(r, "value"),
                   (int)colInt(r, "count")});
  return out;
}
smart::SmartParse parseWithLearning(Db& db, const std::string& name) {
  smart::SmartParse p = smart::parseTitle(name);
  return smart::applyCorrections(p, name, loadCorrections(db, name, p));
}
std::vector<std::string> genreList(const Row& r) {
  std::vector<std::string> out;
  for (auto& g : split(colStr(r, "genres"), ','))
    if (!trim(g).empty() && out.size() < 8) out.push_back(trim(g));
  return out;
}
smart::Candidate candidateFromRow(const Row& r, int64_t now) {
  smart::Candidate c;
  c.id = colInt(r, "id");
  c.title = colStr(r, "title");
  c.genres = genreList(r);
  c.kind = colStr(r, "kind", "series");
  c.year = (int)colInt(r, "year");
  c.rating = colNum(r, "rating");
  c.episodeCount = (int)colInt(r, "episode_count");
  int64_t created = colInt(r, "created_at");
  if (created > 0 && now >= created) c.addedAgeDays = (now - created) / 86400.0;
  c.inLater = colInt(r, "in_later") != 0;
  c.isFavorite = colInt(r, "is_favorite") != 0;
  c.watchedRatio = colNum(r, "watched_ratio");
  return c;
}
int64_t rssKb() {
  std::FILE* f = std::fopen("/proc/self/status", "r");
  if (!f) return 0;
  char line[256];
  int64_t rss = 0;
  while (std::fgets(line, sizeof(line), f))
    if (std::sscanf(line, "VmRSS: %lld kB", (long long*)&rss) == 1) break;
  std::fclose(f);
  return rss;
}
}  // namespace

Res Store::aiParse(const User& user, const Json& in) {
  auto lk = db_.lock();
  if (!user.active()) return Res::err(403, "disabled");
  std::string name = in.getStr("name", in.getStr("filename", in.getStr("title")));
  if (trim(name).empty()) return Res::err(400, "name_required");
  smart::SmartParse p = parseWithLearning(db_, name);
  Json j = smart::parseToJson(p);
  j.obj["voice_hint"] = Json(p.voiceHint);  // catalog/parse compat field
  std::string text = in.getStr("description", in.getStr("chapters_text"));
  int64_t duration = in.getInt("duration_sec");
  if (!text.empty() || in.getInt("episode_count") > 0) {
    auto chapters = smart::parseChapters(text, duration);
    if (chapters.empty() && duration > 0 && in.getInt("episode_count") > 1)
      chapters = smart::estimateChapters(duration, (int)in.getInt("episode_count"));
    j.obj["chapters"] = smart::chaptersToJson(chapters);
    int episodes = 0;
    for (auto& ch : chapters) episodes += ch.kind == "episode" ? 1 : 0;
    j.obj["chapter_episodes"] = Json((int64_t)episodes);
  }
  // Duplicate hint: best title match in the catalog (bounded scan).
  if (!p.title.empty()) {
    double best = 0;
    int64_t bestId = 0;
    std::string bestTitle;
    for (auto& r : db_.query("SELECT id,title,original_title FROM shows LIMIT 500")) {
      double sim = std::max(smart::titleSimilarity(p.title, colStr(r, "title")),
                            smart::titleSimilarity(p.title, colStr(r, "original_title")));
      if (sim > best) { best = sim; bestId = colInt(r, "id"); bestTitle = colStr(r, "title"); }
    }
    if (best >= 0.8) {
      Json m = Json::object();
      m.obj["show_id"] = Json(bestId);
      m.obj["title"] = Json(bestTitle);
      m.obj["similarity"] = Json((double)((int)(best * 1000)) / 1000.0);
      j.obj["catalog_match"] = m;
    }
  }
  return Res::ok(j);
}

Res Store::aiChapters(const User& user, const Json& in) {
  if (!user.active()) return Res::err(403, "disabled");
  std::string text = in.getStr("text", in.getStr("description"));
  int64_t duration = in.getInt("duration_sec");
  auto chapters = smart::parseChapters(text, duration);
  bool estimated = false;
  if (chapters.empty() && duration > 0 && in.getInt("episode_count") > 1) {
    chapters = smart::estimateChapters(duration, (int)in.getInt("episode_count"));
    estimated = true;
  }
  Json j = Json::object();
  j.obj["chapters"] = smart::chaptersToJson(chapters);
  j.obj["count"] = Json((int64_t)chapters.size());
  j.obj["estimated"] = Json(estimated);
  int episodes = 0;
  for (auto& ch : chapters) episodes += ch.kind == "episode" ? 1 : 0;
  j.obj["episode_segments"] = Json((int64_t)episodes);
  return Res::ok(j);
}

Res Store::aiRecommendations(const User& user, int limit, int64_t now) {
  auto lk = db_.lock();
  if (!user.active()) return Res::err(403, "disabled");
  now = at(now);
  std::vector<smart::TasteSignal> signals;
  auto addSignal = [&](const Row& r, double weight, int64_t when) {
    smart::TasteSignal s;
    s.genres = genreList(r);
    s.kind = colStr(r, "kind", "series");
    s.title = colStr(r, "title");
    s.year = (int)colInt(r, "year");
    s.weight = weight;
    s.ageDays = when > 0 && now >= when ? (now - when) / 86400.0 : 0;
    signals.push_back(std::move(s));
  };
  for (auto& r : db_.query(
           "SELECT s.*,ul.list,ul.added_at FROM user_lists ul"
           " JOIN shows s ON s.id=ul.show_id WHERE ul.user_id=? LIMIT 200",
           {user.id}))
    addSignal(r, colStr(r, "list") == "favorites" ? 3.0 : 1.2, colInt(r, "added_at"));
  for (auto& r : db_.query(
           "SELECT s.*,COUNT(p.episode_id) eps,SUM(p.watched) watched_eps,"
           " AVG(CASE WHEN p.duration_sec>0 THEN p.position_sec/p.duration_sec"
           "     ELSE p.watched END) avg_ratio,MAX(p.updated_at) last_at"
           " FROM progress p JOIN episodes e ON e.id=p.episode_id"
           " JOIN seasons se ON se.id=e.season_id JOIN shows s ON s.id=se.show_id"
           " WHERE p.user_id=? GROUP BY s.id LIMIT 200",
           {user.id})) {
    int64_t watched = colInt(r, "watched_eps");
    double ratio = colNum(r, "avg_ratio");
    double weight;
    if (watched >= 3) weight = 2.5;                       // binged it: love
    else if (watched >= 1) weight = 1.6;
    else if (ratio >= 0.1) weight = 0.6;                  // started, ongoing
    else weight = -0.8;                                   // opened and dropped
    addSignal(r, weight, colInt(r, "last_at"));
  }
  smart::TasteProfile profile = smart::buildProfile(signals);
  smart::TasteProfile learned;
  for (auto& r : db_.query(
           "SELECT feature,weight FROM gk_ai_taste WHERE user_id=?"
           " ORDER BY ABS(weight) DESC LIMIT 256",
           {user.id}))
    learned[colStr(r, "feature")] = colNum(r, "weight");

  std::vector<smart::Candidate> candidates;
  std::map<int64_t, Row> rowsById;
  for (auto& r : db_.query(
           "SELECT s.*,"
           " (SELECT COUNT(*) FROM episodes e JOIN seasons se ON se.id=e.season_id"
           "   WHERE se.show_id=s.id) episode_count,"
           " EXISTS(SELECT 1 FROM user_lists ul WHERE ul.user_id=? AND"
           "   ul.list='later' AND ul.show_id=s.id) in_later,"
           " EXISTS(SELECT 1 FROM user_lists ul WHERE ul.user_id=? AND"
           "   ul.list='favorites' AND ul.show_id=s.id) is_favorite,"
           " COALESCE((SELECT CAST(SUM(p.watched) AS REAL)/NULLIF(COUNT(*),0)"
           "   FROM progress p JOIN episodes e ON e.id=p.episode_id"
           "   JOIN seasons se ON se.id=e.season_id"
           "   WHERE p.user_id=? AND se.show_id=s.id),0) watched_ratio"
           " FROM shows s ORDER BY in_later DESC,s.rating DESC,s.id LIMIT 500",
           {user.id, user.id, user.id})) {
    candidates.push_back(candidateFromRow(r, now));
    rowsById[colInt(r, "id")] = r;
  }
  auto scored = smart::recommend(candidates, profile, learned,
                                 limit > 0 ? (size_t)limit : 10);
  Json arr = Json::array();
  for (auto& s : scored) {
    Json j = showRowJson(rowsById[s.candidate.id]);
    j.obj["score"] = Json((double)((int64_t)(s.score * 1000)) / 1000.0);
    Json reasons = Json::array();
    for (auto& reason : s.reasons) reasons.arr.push_back(Json(reason));
    j.obj["reasons"] = reasons;
    j.obj["in_later"] = Json(s.candidate.inLater);
    arr.arr.push_back(j);
  }
  Json j = Json::object();
  j.obj["recommendations"] = arr;
  j.obj["cold_start"] = Json(profile.empty() && learned.empty());
  j.obj["profile_features"] = Json((int64_t)(profile.size() + learned.size()));
  j.obj["candidates_considered"] = Json((int64_t)candidates.size());
  return Res::ok(j);
}

Res Store::aiFeedback(const User& user, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!user.active()) return Res::err(403, "disabled");
  std::string action = in.getStr("action");
  if (smart::feedbackDelta(action) == 0)
    return Res::err(400, "bad_action",
                    "like|dislike|skip|not_interested|more_like_this|"
                    "less_like_this|abandoned|finished");
  auto show = db_.one("SELECT * FROM shows WHERE id=?", {in.getInt("show_id")});
  if (!show) return Res::err(404, "show_not_found");
  now = at(now);
  smart::Candidate c = candidateFromRow(*show, now);
  int moved = 0;
  for (auto& [feature, delta] : smart::feedbackFeatures(c, action)) {
    auto cur = db_.one("SELECT weight,count FROM gk_ai_taste"
                       " WHERE user_id=? AND feature=?",
                       {user.id, feature});
    double weight = smart::learnWeight(cur ? colNum(*cur, "weight") : 0, delta,
                                       cur ? (int)colInt(*cur, "count") : 0);
    db_.run("INSERT INTO gk_ai_taste(user_id,feature,weight,count,updated_at)"
            " VALUES(?,?,?,?,?) ON CONFLICT(user_id,feature) DO UPDATE SET"
            " weight=excluded.weight,count=gk_ai_taste.count+1,"
            " updated_at=excluded.updated_at",
            {user.id, feature, weight, (int64_t)1, now});
    moved++;
  }
  // Prune: taste memory is capped, weakest features go first.
  auto cnt = db_.one("SELECT COUNT(*) c FROM gk_ai_taste WHERE user_id=?", {user.id});
  int64_t excess = (cnt ? colInt(*cnt, "c") : 0) - 512;
  if (excess > 0)
    db_.run("DELETE FROM gk_ai_taste WHERE user_id=? AND feature IN"
            " (SELECT feature FROM gk_ai_taste WHERE user_id=?"
            "  ORDER BY ABS(weight) ASC,updated_at ASC LIMIT ?)",
            {user.id, user.id, excess});
  Json j = Json::object();
  j.obj["ok"] = Json(true);
  j.obj["action"] = Json(action);
  j.obj["features_updated"] = Json((int64_t)moved);
  return Res::ok(j);
}

Res Store::aiLearnCorrection(const User& actor, const Json& in, int64_t now) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  std::string name = in.getStr("name", in.getStr("filename"));
  if (trim(name).empty()) return Res::err(400, "name_required");
  now = at(now);
  smart::SmartParse before = smart::parseTitle(name);
  std::string rawKey = smart::normalizeKey(name);
  std::vector<std::pair<std::string, std::string>> learned;  // field,value + key
  auto teach = [&](const std::string& key, const std::string& field,
                   const std::string& value) {
    if (key.empty() || value.empty()) return;
    auto cur = db_.one("SELECT value FROM gk_ai_corrections"
                       " WHERE raw_key=? AND field=?",
                       {key, field});
    if (cur && colStr(*cur, "value") == value)
      db_.run("UPDATE gk_ai_corrections SET count=count+1,updated_at=?"
              " WHERE raw_key=? AND field=?",
              {now, key, field});
    else
      // A changed mind replaces the old lesson instead of stacking votes.
      db_.run("INSERT INTO gk_ai_corrections(raw_key,field,value,count,updated_at)"
              " VALUES(?,?,?,1,?) ON CONFLICT(raw_key,field) DO UPDATE SET"
              " value=excluded.value,count=1,updated_at=excluded.updated_at",
              {key, field, value, now});
    learned.push_back({field, value});
  };
  std::string title = trim(in.getStr("title"));
  if (!title.empty() && smart::normalizeKey(title) != before.normalizedTitle)
    teach(before.normalizedTitle.empty() ? rawKey : before.normalizedTitle,
          "title", title);
  if (in.getInt("season") > 0 && in.getInt("season") != before.season)
    teach(rawKey, "season", std::to_string(in.getInt("season")));
  if (in.getInt("episode") > 0 && in.getInt("episode") != before.episode)
    teach(rawKey, "episode", std::to_string(in.getInt("episode")));
  if (!in.getStr("quality").empty() && in.getStr("quality") != before.quality)
    teach(rawKey, "quality", in.getStr("quality"));
  if (!in.getStr("voice").empty() && in.getStr("voice") != before.voiceStudio)
    teach(rawKey, "voice", in.getStr("voice"));
  auto cnt = db_.one("SELECT COUNT(*) c FROM gk_ai_corrections");
  int64_t excess = (cnt ? colInt(*cnt, "c") : 0) - 2000;
  if (excess > 0)
    db_.run("DELETE FROM gk_ai_corrections WHERE rowid IN"
            " (SELECT rowid FROM gk_ai_corrections ORDER BY updated_at ASC LIMIT ?)",
            {excess});
  Json j = smart::parseToJson(parseWithLearning(db_, name));
  Json arr = Json::array();
  for (auto& [field, value] : learned) {
    Json item = Json::object();
    item.obj["field"] = Json(field);
    item.obj["value"] = Json(value);
    arr.arr.push_back(item);
  }
  j.obj["learned"] = arr;
  j.obj["ok"] = Json(true);
  return Res::ok(j, learned.empty() ? 200 : 201);
}

Res Store::aiStats(const User& actor) {
  auto lk = db_.lock();
  if (!actor.isOwner()) return Res::err(403, "owner_only");
  auto count = [&](const char* t) {
    auto r = db_.one(std::string("SELECT COUNT(*) c FROM ") + t);
    return r ? colInt(*r, "c") : (int64_t)0;
  };
  Json j = Json::object();
  j.obj["engine"] = Json("rules+statistics, no LLM");
  j.obj["corrections"] = Json(count("gk_ai_corrections"));
  j.obj["taste_features"] = Json(count("gk_ai_taste"));
  j.obj["rss_kb"] = Json(rssKb());
  j.obj["memory_max_mb"] = Json((int64_t)smart::kMemoryMaxMb);
  j.obj["caps"] = Json::object({
      {"name_bytes", Json((int64_t)smart::kMaxNameBytes)},
      {"chapter_text_bytes", Json((int64_t)smart::kMaxChapterTextBytes)},
      {"chapters", Json((int64_t)smart::kMaxChapters)},
      {"candidates", Json((int64_t)smart::kMaxCandidates)},
      {"recommendations", Json((int64_t)smart::kMaxRecommendations)},
      {"taste_features", Json((int64_t)smart::kMaxTasteFeatures)},
  });
  return Res::ok(j);
}

Json Store::stats() {
  auto lk = db_.lock();
  Json j = Json::object();
  j.obj["app"] = Json("serii");
  j.obj["name"] = Json("GosaKino");
  j.obj["version"] = Json("1.0.0");
  auto count = [&](const char* t) {
    auto r = db_.one(std::string("SELECT COUNT(*) c FROM ") + t);
    return r ? colInt(*r, "c") : (int64_t)0;
  };
  j.obj["users"] = Json(count("users"));
  j.obj["shows"] = Json(count("shows"));
  j.obj["episodes"] = Json(count("episodes"));
  j.obj["variants"] = Json(count("variants"));
  j.obj["catalog_items"] = Json(count("cinema_items"));
  j.obj["scheduled"] = Json(count("gk_schedule"));
  j.obj["file_id_cache"] = Json(count("gk_file_cache"));
  j.obj["watching"] = Json(count("gk_watch"));
  return j;
}

}  // namespace serii
