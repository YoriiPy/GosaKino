#include "http_server.hpp"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <thread>
#include <sys/stat.h>
#include <fcntl.h>

#include "net.hpp"

namespace serii {
namespace {

struct Request {
  std::string method, path, rawQuery;
  std::map<std::string, std::string> query;
  std::map<std::string, std::string> headers;  // lower-cased
  std::string body;
  std::string header(const std::string& k) const {
    auto it = headers.find(k);
    return it == headers.end() ? "" : it->second;
  }
};

bool sendAll(int fd, const char* data, size_t len) {
  while (len > 0) {
    ssize_t n = send(fd, data, len, MSG_NOSIGNAL);
    if (n <= 0) return false;
    data += n;
    len -= (size_t)n;
  }
  return true;
}
bool sendAll(int fd, const std::string& s) { return sendAll(fd, s.data(), s.size()); }

const char* statusText(int st) {
  switch (st) {
    case 200: return "OK"; case 201: return "Created"; case 206: return "Partial Content";
    case 400: return "Bad Request"; case 401: return "Unauthorized"; case 403: return "Forbidden";
    case 404: return "Not Found"; case 409: return "Conflict"; case 410: return "Gone";
    case 416: return "Range Not Satisfiable"; case 422: return "Unprocessable Entity";
    case 429: return "Too Many Requests"; case 500: return "Internal Server Error";
    case 502: return "Bad Gateway"; default: return "OK";
  }
}

void sendJson(int fd, int status, const Json& body) {
  std::string payload = body.dump();
  std::string head = "HTTP/1.1 " + std::to_string(status) + " " + statusText(status) + "\r\n" +
                     "Content-Type: application/json; charset=utf-8\r\n" +
                     "Content-Length: " + std::to_string(payload.size()) + "\r\n" +
                     "Access-Control-Allow-Origin: *\r\n"
                     "Access-Control-Allow-Headers: Authorization, Content-Type, Range\r\n"
                     "Access-Control-Allow-Methods: GET, POST, PUT, DELETE, OPTIONS\r\n"
                     "Access-Control-Expose-Headers: Content-Range, Accept-Ranges, Content-Length\r\n"
                     "Connection: close\r\n\r\n";
  sendAll(fd, head);
  sendAll(fd, payload);
}
void sendRes(int fd, const Res& r) { sendJson(fd, r.status, r.body); }

bool readRequest(int fd, Request& req) {
  std::string data;
  char tmp[16384];
  size_t headEnd = std::string::npos;
  while ((headEnd = data.find("\r\n\r\n")) == std::string::npos) {
    if (data.size() > 128 * 1024) return false;
    ssize_t n = recv(fd, tmp, sizeof(tmp), 0);
    if (n <= 0) return false;
    data.append(tmp, (size_t)n);
  }
  std::string head = data.substr(0, headEnd);
  std::string rest = data.substr(headEnd + 4);
  auto lines = split(head, '\n');
  if (lines.empty()) return false;
  auto first = split(trim(lines[0]), ' ');
  if (first.size() < 2) return false;
  req.method = first[0];
  std::string target = first[1];
  auto q = target.find('?');
  req.path = urlDecode(q == std::string::npos ? target : target.substr(0, q));
  req.rawQuery = q == std::string::npos ? "" : target.substr(q + 1);
  req.query = parseQuery(req.rawQuery);
  for (size_t i = 1; i < lines.size(); i++) {
    auto colon = lines[i].find(':');
    if (colon == std::string::npos) continue;
    req.headers[toLower(trim(lines[i].substr(0, colon)))] = trim(lines[i].substr(colon + 1));
  }
  size_t contentLength = 0;
  try { contentLength = (size_t)std::stoull(req.header("content-length")); } catch (...) {}
  if (contentLength > 16 * 1024 * 1024) return false;  // backup import ceiling
  req.body = rest;
  while (req.body.size() < contentLength) {
    ssize_t n = recv(fd, tmp, std::min(sizeof(tmp), contentLength - req.body.size()), 0);
    if (n <= 0) return false;
    req.body.append(tmp, (size_t)n);
  }
  req.body.resize(contentLength);
  return true;
}

// Path segments after /api/v1, e.g. {"shows","3","seasons"}
std::vector<std::string> segments(const std::string& path) {
  std::vector<std::string> out;
  for (auto& p : split(path, '/'))
    if (!p.empty()) out.push_back(p);
  return out;
}
bool parseId(const std::string& s, int64_t& id) {
  if (s.empty()) return false;
  for (char c : s) if (!std::isdigit((unsigned char)c)) return false;
  try { id = std::stoll(s); return true; } catch (...) { return false; }
}
Json bodyJson(const Request& req) {
  if (req.body.empty()) return Json::object();
  auto j = Json::parse(req.body);
  return (j && j->isObj()) ? *j : Json::object();
}
}  // namespace

HttpServer::HttpServer(Store& store, TelegramBot& bot, ServerConfig cfg)
    : store_(store), bot_(bot), cfg_(std::move(cfg)) {}

void HttpServer::stop() {
  running_ = false;
  if (listenFd_ >= 0) { shutdown(listenFd_, SHUT_RDWR); close(listenFd_); listenFd_ = -1; }
}

void HttpServer::run() {
  listenFd_ = socket(AF_INET, SOCK_STREAM, 0);
  if (listenFd_ < 0) throw std::runtime_error("socket failed");
  int one = 1;
  setsockopt(listenFd_, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
  sockaddr_in addr{};
  addr.sin_family = AF_INET;
  addr.sin_port = htons((uint16_t)cfg_.port);
  if (inet_pton(AF_INET, cfg_.bindAddr.c_str(), &addr.sin_addr) != 1)
    throw std::runtime_error("bad bind address " + cfg_.bindAddr);
  if (bind(listenFd_, (sockaddr*)&addr, sizeof(addr)) != 0)
    throw std::runtime_error("bind failed on port " + std::to_string(cfg_.port));
  if (listen(listenFd_, 64) != 0) throw std::runtime_error("listen failed");
  running_ = true;
  std::fprintf(stderr, "[serii] listening on %s:%d\n", cfg_.bindAddr.c_str(), cfg_.port);
  while (running_) {
    int fd = accept(listenFd_, nullptr, nullptr);
    if (fd < 0) {
      if (!running_) break;
      continue;
    }
    std::thread([this, fd] {
      try { handleClient(fd); } catch (const std::exception& e) {
        std::fprintf(stderr, "[serii] client error: %s\n", e.what());
      }
      close(fd);
    }).detach();
  }
}

void HttpServer::handleClient(int fd) {
  timeval tv{30, 0};
  setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
  Request req;
  if (!readRequest(fd, req)) return;
  if (req.method == "OPTIONS") { sendJson(fd, 200, Json::object({{"ok", Json(true)}})); return; }

  auto seg = segments(req.path);
  // /health and /api/v1/health are public.
  if (req.path == "/health" || req.path == "/api/v1/health") {
    Json j = store_.stats();
    j.obj["ok"] = Json(true);
    j.obj["telegram_bot"] = Json(bot_.enabled());
    sendJson(fd, 200, j);
    return;
  }
  // App catalog: the phone/TV apps have no server session (local accounts),
  // so catalog.json is served by URL and stream URLs inside are signed
  // with the bot-login secret (per-variant sig, checked below).
  if (req.method == "GET" && (req.path == "/catalog.json" ||
                     req.path == "/api/v1/catalog.json")) {
    std::string proto = req.header("x-forwarded-proto");
    std::string base = (proto.empty() ? "http" : proto) + "://" + req.header("host") +
                       (proto.empty() ? "" : "/gosakino");
    sendJson(fd, 200, store_.catalogJson(base, cfg_.botLoginSecret));
    return;
  }
  if (seg.size() < 2 || seg[0] != "api" || seg[1] != "v1") {
    sendRes(fd, Res::err(404, "not_found", "API base is /api/v1"));
    return;
  }
  std::vector<std::string> p(seg.begin() + 2, seg.end());
  Json in = bodyJson(req);
  const std::string& m = req.method;

  auto bearer = [&]() -> std::string {
    std::string a = req.header("authorization");
    if (startsWith(toLower(a), "bearer ")) return trim(a.substr(7));
    auto it = req.query.find("token");  // players that cannot set headers
    return it == req.query.end() ? "" : it->second;
  };

  // ---- public auth endpoints ----
  if (p.size() == 2 && p[0] == "auth" && m == "POST") {
    if (p[1] == "bootstrap") {
      if (!cfg_.bootstrapToken.empty() &&
          !constTimeEq(req.header("x-bootstrap-token"), cfg_.bootstrapToken)) {
        sendRes(fd, Res::err(403, "bootstrap_token_required"));
        return;
      }
      sendRes(fd, store_.bootstrap(in.getStr("username"), in.getStr("password"),
                                   in.getStr("display_name")));
      return;
    }
    if (p[1] == "register") {
      sendRes(fd, store_.registerWithInvite(in.getStr("invite_code"), in.getStr("username"),
                                            in.getStr("password"), in.getStr("display_name")));
      return;
    }
    if (p[1] == "login") {
      sendRes(fd, store_.login(in.getStr("username"), in.getStr("password"),
                               in.getStr("device_id"), in.getStr("device_name")));
      return;
    }
  }

  // ---- login via the bot (TV QR encodes the same deep_link) ----
  // start/status are public (code is the secret, TTL 10 min, token once);
  // confirm is for the trusted bot backend and re-checks the Telegram id.
  if (p.size() == 3 && p[0] == "auth" && p[1] == "bot-login" && p[2] == "start" &&
      m == "POST") {
    sendRes(fd, store_.botLoginStart(in)); return;
  }
  if (p.size() == 3 && p[0] == "auth" && p[1] == "bot-login" && p[2] == "confirm" &&
      m == "POST") {
    if (!cfg_.botLoginSecret.empty() &&
        !constTimeEq(req.header("x-bot-secret"), cfg_.botLoginSecret)) {
      sendRes(fd, Res::err(403, "bot_secret_required"));
      return;
    }
    sendRes(fd, store_.botLoginConfirm(in)); return;
  }
  if (p.size() == 3 && p[0] == "auth" && p[1] == "bot-login" && p[2] == "status" &&
      m == "GET") {
    auto it = req.query.find("code");
    sendRes(fd, store_.botLoginStatus(it == req.query.end() ? "" : it->second));
    return;
  }

  // ---- everything below needs a session ----
  auto user = store_.auth(bearer());
  // Signed stream URL from catalog.json plays without a session.
  bool signedStream = false;
  if (!user && p.size() == 2 && p[0] == "stream" && m == "GET") {
    int64_t vid = 0;
    auto it = req.query.find("sig");
    if (parseId(p[1], vid) && it != req.query.end() && !cfg_.botLoginSecret.empty())
      signedStream = constTimeEq(
          it->second,
          sha256Hex(cfg_.botLoginSecret + ":" + std::to_string(vid)).substr(0, 32));
  }
  if (!user && !signedStream) { sendRes(fd, Res::err(401, "unauthorized")); return; }
  int64_t id = 0, id2 = 0;

  if (p.size() == 2 && p[0] == "auth" && p[1] == "logout" && m == "POST") {
    sendRes(fd, store_.logout(bearer())); return;
  }
  if (p.size() == 1 && p[0] == "me" && m == "GET") { sendRes(fd, store_.me(*user)); return; }
  // ---- admin menu (owner account only; store re-checks, viewer gets 403) ----
  if (p.size() == 2 && p[0] == "admin" && p[1] == "overview" && m == "GET") {
    sendRes(fd, store_.adminOverview(*user)); return;
  }
  if (p.size() == 2 && p[0] == "admin" && p[1] == "shows" && m == "POST") {
    sendRes(fd, store_.upsertShowLayout(*user, 0, in)); return;
  }
  // ---- 50 GB ingest conveyor (owner only; store re-checks) ----
  if (p.size() == 2 && p[0] == "admin" && p[1] == "conveyor") {
    if (m == "POST") sendRes(fd, store_.conveyorEnqueue(*user, in));
    else if (m == "GET") sendRes(fd, store_.conveyorList(*user));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }
  if (p.size() == 3 && p[0] == "admin" && p[1] == "conveyor" && m == "POST") {
    if (p[2] == "next") sendRes(fd, store_.conveyorNext(*user));
    else if (p[2] == "complete") sendRes(fd, store_.conveyorComplete(*user, in));
    else if (p[2] == "fail") sendRes(fd, store_.conveyorFail(*user, in));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }
  if (p.size() == 3 && p[0] == "admin" && p[1] == "shows" && parseId(p[2], id) &&
      (m == "PUT" || m == "POST")) {
    sendRes(fd, store_.upsertShowLayout(*user, id, in)); return;
  }
  if (p.size() == 1 && p[0] == "invites" && m == "POST") { sendRes(fd, store_.createInvite(*user)); return; }
  if (p.size() == 1 && p[0] == "users" && m == "GET") { sendRes(fd, store_.listUsers(*user)); return; }
  if (p.size() == 3 && p[0] == "users" && p[2] == "role" && m == "POST" && parseId(p[1], id)) {
    sendRes(fd, store_.setRole(*user, id, in.getStr("role"))); return;
  }
  if (p.size() == 3 && p[0] == "users" && p[2] == "sessions" && m == "GET" && parseId(p[1], id)) {
    sendRes(fd, store_.listSessions(*user, id)); return;
  }
  if (p.size() == 2 && p[0] == "sessions" && m == "DELETE" && parseId(p[1], id)) {
    sendRes(fd, store_.revokeSession(*user, id)); return;
  }

  // ---- catalog ----
  if (p.size() == 1 && p[0] == "shows" && m == "GET") {
    auto it = req.query.find("search");
    sendRes(fd, store_.listShows(it == req.query.end() ? "" : it->second)); return;
  }
  if (p.size() == 1 && p[0] == "shows" && m == "POST") { sendRes(fd, store_.createShow(*user, in)); return; }
  if (p.size() == 2 && p[0] == "shows" && parseId(p[1], id)) {
    if (m == "GET") sendRes(fd, store_.getShow(id, user->isOwner()));
    else if (m == "PUT" || m == "POST") sendRes(fd, store_.updateShow(*user, id, in));
    else if (m == "DELETE") sendRes(fd, store_.deleteShow(*user, id));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }
  if (p.size() == 3 && p[0] == "shows" && p[2] == "seasons" && m == "POST" && parseId(p[1], id)) {
    sendRes(fd, store_.upsertSeason(*user, id, in)); return;
  }
  if (p.size() == 3 && p[0] == "seasons" && p[2] == "episodes" && m == "POST" && parseId(p[1], id)) {
    sendRes(fd, store_.upsertEpisode(*user, id, in)); return;
  }
  if (p.size() == 3 && p[0] == "episodes" && p[2] == "variants" && m == "POST" && parseId(p[1], id)) {
    sendRes(fd, store_.upsertVariant(*user, id, in)); return;
  }
  if (p.size() == 2 && p[0] == "variants" && m == "DELETE" && parseId(p[1], id)) {
    sendRes(fd, store_.deleteVariant(*user, id)); return;
  }
  if (p.size() == 2 && p[0] == "catalog" && p[1] == "ingest" && m == "POST") {
    sendRes(fd, store_.ingestByName(*user, in)); return;
  }
  if (p.size() == 2 && p[0] == "catalog" && p[1] == "parse" && m == "POST") {
    // Superset of the old response (ok/title/season/episode/episode_end/
    // quality/voice_hint) plus smart fields: confidence, studio, chapters.
    sendRes(fd, store_.aiParse(*user, in)); return;
  }
  // ---- smart brain: rules+statistics, no LLM (see smart.hpp) ----
  if (p.size() == 2 && p[0] == "ai" && m == "POST" && p[1] == "parse") {
    sendRes(fd, store_.aiParse(*user, in)); return;
  }
  if (p.size() == 2 && p[0] == "ai" && m == "POST" && p[1] == "chapters") {
    sendRes(fd, store_.aiChapters(*user, in)); return;
  }
  if (p.size() == 2 && p[0] == "ai" && m == "GET" && p[1] == "recommendations") {
    int limit = 10;
    auto it = req.query.find("limit");
    if (it != req.query.end()) { try { limit = std::stoi(it->second); } catch (...) {} }
    sendRes(fd, store_.aiRecommendations(*user, limit)); return;
  }
  if (p.size() == 2 && p[0] == "ai" && m == "POST" && p[1] == "feedback") {
    sendRes(fd, store_.aiFeedback(*user, in)); return;
  }
  if (p.size() == 2 && p[0] == "ai" && m == "POST" && p[1] == "corrections") {
    sendRes(fd, store_.aiLearnCorrection(*user, in)); return;
  }
  if (p.size() == 2 && p[0] == "ai" && m == "GET" && p[1] == "stats") {
    sendRes(fd, store_.aiStats(*user)); return;
  }

  // ---- GosaKino schedule (shared with the video bot) ----
  if (p.size() == 1 && p[0] == "schedule") {
    if (m == "GET") sendRes(fd, store_.scheduleList());
    else if (m == "POST") sendRes(fd, store_.scheduleAdd(*user, in));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }
  if (p.size() == 2 && p[0] == "schedule" && m == "DELETE" && parseId(p[1], id)) {
    sendRes(fd, store_.scheduleDelete(*user, id)); return;
  }
  if (p.size() == 1 && p[0] == "stats" && m == "GET") {
    if (!user->isOwner()) { sendRes(fd, Res::err(403, "owner_only")); return; }
    sendJson(fd, 200, store_.stats()); return;
  }

  // ---- progress / lists / history ----
  if (p.size() == 1 && p[0] == "progress" && m == "POST") { sendRes(fd, store_.saveProgress(*user, in)); return; }
  if (p.size() == 1 && p[0] == "continue" && m == "GET") { sendRes(fd, store_.continueWatching(*user)); return; }
  if (p.size() == 3 && p[0] == "episodes" && p[2] == "next" && m == "GET" && parseId(p[1], id)) {
    sendJson(fd, 200, store_.nextEpisodeJson(id)); return;
  }
  if (p.size() == 3 && p[0] == "episodes" && p[2] == "watched" && m == "POST" && parseId(p[1], id)) {
    sendRes(fd, store_.markWatched(*user, id, in.getBool("watched", true))); return;
  }
  if ((p.size() == 1 || p.size() == 2) && (p[0] == "favorites" || p[0] == "later")) {
    if (p.size() == 1 && m == "GET") { sendRes(fd, store_.getList(*user, p[0])); return; }
    if (p.size() == 2 && m == "POST" && parseId(p[1], id)) {
      sendRes(fd, store_.toggleList(*user, p[0], id)); return;
    }
  }
  if (p.size() == 1 && p[0] == "history") {
    if (m == "GET") {
      int limit = 50;
      auto it = req.query.find("limit");
      if (it != req.query.end()) { try { limit = std::stoi(it->second); } catch (...) {} }
      sendRes(fd, store_.history(*user, limit));
    } else if (m == "DELETE") sendRes(fd, store_.clearHistory(*user));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }

  // ---- notifications / telegram link / offline / backup ----
  if (p.size() == 1 && p[0] == "notifications") {
    if (m == "GET") sendRes(fd, store_.listNotifications(*user));
    else if (m == "POST") sendRes(fd, store_.notifyAll(*user, in));
    else sendRes(fd, Res::err(404, "not_found"));
    return;
  }
  if (p.size() == 2 && p[0] == "notifications" && p[1] == "read" && m == "POST") {
    sendRes(fd, store_.markNotificationsRead(*user)); return;
  }
  if (p.size() == 2 && p[0] == "telegram" && p[1] == "link-code" && m == "POST") {
    sendRes(fd, store_.createTelegramLinkCode(*user)); return;
  }
  if (p.size() == 3 && p[0] == "offline" && p[1] == "manifest" && m == "GET" && parseId(p[2], id)) {
    int64_t variantId = 0;
    auto it = req.query.find("variant_id");
    if (it != req.query.end()) parseId(it->second, variantId);
    sendRes(fd, store_.offlineManifest(*user, id, variantId)); return;
  }
  if (p.size() == 2 && p[0] == "backup" && p[1] == "export" && m == "GET") {
    if (!user->isOwner()) { sendRes(fd, Res::err(403, "owner_only")); return; }
    sendJson(fd, 200, store_.backupExport()); return;
  }
  if (p.size() == 2 && p[0] == "backup" && p[1] == "import" && m == "POST") {
    sendRes(fd, store_.backupImport(*user, in)); return;
  }

  // ---- streaming: range proxy in chunks, video never stored ----
  if (p.size() == 2 && p[0] == "stream" && m == "GET" && parseId(p[1], id)) {
    auto variant = store_.getVariant(id);
    if (!variant) { sendRes(fd, Res::err(404, "variant_not_found")); return; }
    std::string range = req.header("range");
    bool headSent = false;
    auto trySource = [&](const Variant& v) -> bool {
      std::string url;
      if (v.sourceType == "telegram") {
        auto resolved = bot_.fileDownloadUrl(v.telegramFileId);
        if (!resolved) return false;
        url = *resolved;  // contains bot token: never logged, never sent to client
      } else url = v.sourceUrl;
      std::string error;
      if (url.rfind("file://", 0) == 0) {
        // Local Bot API file on disk: serve range requests directly.
        std::string path = url.substr(7);
        int f = open(path.c_str(), O_RDONLY);
        if (f < 0) return false;
        struct stat st {};
        if (fstat(f, &st) != 0) { close(f); return false; }
        int64_t total = st.st_size, from = 0, to = total - 1;
        bool partial = false;
        if (range.rfind("bytes=", 0) == 0) {
          std::string spec = range.substr(6);
          auto dash = spec.find('-');
          try {
            if (dash != std::string::npos) {
              if (dash > 0) from = std::stoll(spec.substr(0, dash));
              if (dash + 1 < spec.size()) to = std::stoll(spec.substr(dash + 1));
              partial = true;
            }
          } catch (...) {}
        }
        if (from < 0) from = 0;
        if (to >= total) to = total - 1;
        if (from > to) { close(f); return false; }
        std::string head = std::string("HTTP/1.1 ") + (partial ? "206" : "200") +
            (partial ? " Partial Content\r\n" : " OK\r\n") +
            "Content-Type: " + v.mime + "\r\nContent-Length: " +
            std::to_string(to - from + 1) + "\r\n" +
            (partial ? "Content-Range: bytes " + std::to_string(from) + "-" +
                           std::to_string(to) + "/" + std::to_string(total) + "\r\n"
                     : "") +
            "Accept-Ranges: bytes\r\nConnection: close\r\n\r\n";
        headSent = sendAll(fd, head);
        bool okFile = headSent;
        if (okFile && lseek(f, from, SEEK_SET) >= 0) {
          char buf[65536];
          int64_t left = to - from + 1;
          while (left > 0) {
            ssize_t n = read(f, buf, (size_t)std::min<int64_t>(left, sizeof(buf)));
            if (n <= 0) { okFile = false; break; }
            if (!sendAll(fd, buf, (size_t)n)) { okFile = false; break; }
            left -= n;
          }
        } else okFile = false;
        close(f);
        return okFile;
      }
      bool ok = streamUrl(
          url, range,
          [&](const UpstreamHead& head) {
            if (head.status >= 500 || head.status == 404 || head.status == 403)
              return false;  // let caller fall back to the reserve variant
            std::string out = "HTTP/1.1 " + std::to_string(head.status) + " " +
                              statusText(head.status) + "\r\n";
            auto pass = [&](const char* name) {
              auto it = head.headers.find(toLower(name));
              if (it != head.headers.end()) out += std::string(name) + ": " + it->second + "\r\n";
            };
            pass("Content-Type");
            pass("Content-Length");
            pass("Content-Range");
            if (!head.headers.count("content-type"))
              out += "Content-Type: " + v.mime + "\r\n";
            out += "Accept-Ranges: bytes\r\nConnection: close\r\n\r\n";
            headSent = sendAll(fd, out);
            return headSent;
          },
          [&](const char* data, size_t len) { return sendAll(fd, data, len); }, error);
      if (!ok && !headSent)
        std::fprintf(stderr, "[serii] stream variant %lld source failed: %s\n",
                     (long long)v.id, error.c_str());
      return ok;
    };
    if (trySource(*variant)) return;
    if (!headSent) {
      if (auto reserve = store_.reserveVariantFor(variant->episodeId, variant->id)) {
        std::fprintf(stderr, "[serii] stream variant %lld -> reserve %lld\n",
                     (long long)variant->id, (long long)reserve->id);
        if (trySource(*reserve)) return;
      }
    }
    if (!headSent) sendRes(fd, Res::err(502, "source_unavailable"));
    return;
  }
  (void)id2;
  sendRes(fd, Res::err(404, "not_found"));
}

}  // namespace serii
