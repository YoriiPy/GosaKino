// GosaKino v1.0.0 — домашний онлайн-кинотеатр: C++17 сервер + Telegram-бот.
// Конфиг только из env (секретов в коде нет):
//   SERII_PORT=8090 SERII_BIND=0.0.0.0 SERII_DB=serii.db
//   SERII_TZ_OFFSET_MIN=180            (тихие часы 23-09 и лимит уведомлений)
//   SERII_TELEGRAM_BOT_TOKEN=...       (нет токена — бот выключен, сервер работает)
//   SERII_TELEGRAM_RESERVE_CHANNEL_ID=-100...
//   SERII_TELEGRAM_ADMIN_ID=123456789  (только этот Telegram id закидывает серии)
//   SERII_BOOTSTRAP_TOKEN=...          (необязательно; защита первого владельца)
#include <csignal>
#include <cstdlib>
#include <cstdio>
#include <string>

#include "http_server.hpp"
#include "store.hpp"
#include "telegram.hpp"

namespace {
serii::HttpServer* g_server = nullptr;
void onSignal(int) { if (g_server) g_server->stop(); }
std::string envOr(const char* name, const std::string& def) {
  const char* v = std::getenv(name);
  return v && *v ? v : def;
}
int envInt(const char* name, int def) {
  const char* v = std::getenv(name);
  if (!v || !*v) return def;
  try { return std::stoi(v); } catch (...) { return def; }
}
int64_t envInt64(const char* name, int64_t def) {
  const char* v = std::getenv(name);
  if (!v || !*v) return def;
  try { return std::stoll(v); } catch (...) { return def; }
}
}  // namespace

int main(int argc, char** argv) {
  for (int i = 1; i < argc; i++) {
    std::string a = argv[i];
    if (a == "--help" || a == "-h") {
      std::printf(
          "GosaKino server 1.0.0 (serii-server)\n"
          "Env: SERII_PORT SERII_BIND SERII_DB SERII_TZ_OFFSET_MIN\n"
          "     SERII_TELEGRAM_BOT_TOKEN SERII_TELEGRAM_ADMIN_ID\n"
          "     SERII_TELEGRAM_RESERVE_CHANNEL_ID\n"
          "     SERII_BOOTSTRAP_TOKEN SERII_BOT_LOGIN_SECRET\n"
          "First run: POST /api/v1/auth/bootstrap {username,password} creates the owner.\n");
      return 0;
    }
    if (a == "--version") { std::printf("GosaKino server 1.0.0\n"); return 0; }
  }
  try {
    std::string dbPath = envOr("SERII_DB", "serii.db");
    int tzOffsetMin = envInt("SERII_TZ_OFFSET_MIN", 180);
    int64_t adminTelegramId = envInt64("SERII_TELEGRAM_ADMIN_ID", 0);
    if (adminTelegramId == 0)
      adminTelegramId = envInt64("GOSAKINO_TELEGRAM_ADMIN_ID", 0);
    serii::Store store(dbPath, tzOffsetMin, adminTelegramId);
    serii::TelegramBot bot(store, envOr("SERII_TELEGRAM_BOT_TOKEN", ""),
                           envInt64("SERII_TELEGRAM_RESERVE_CHANNEL_ID", 0),
                           adminTelegramId,
                           envOr("SERII_TELEGRAM_API_BASE",
                                 "https://api.telegram.org"),
                           envOr("SERII_TELEGRAM_POLL", "1") == "1");
    serii::ServerConfig cfg;
    cfg.port = envInt("SERII_PORT", 8090);
    cfg.bindAddr = envOr("SERII_BIND", "0.0.0.0");
    cfg.bootstrapToken = envOr("SERII_BOOTSTRAP_TOKEN", "");
    cfg.botLoginSecret = envOr("SERII_BOT_LOGIN_SECRET", "");
    if (cfg.botLoginSecret.empty())
      cfg.botLoginSecret = envOr("GOSAKINO_BOT_LOGIN_SECRET", "");
    serii::HttpServer server(store, bot, cfg);
    g_server = &server;
    std::signal(SIGINT, onSignal);
    std::signal(SIGTERM, onSignal);
    bot.start();
    std::fprintf(stderr, "[gosakino] db=%s tz_offset_min=%d bot=%s admin_id=%s\n",
                 dbPath.c_str(), tzOffsetMin, bot.enabled() ? "on" : "off",
                 adminTelegramId != 0 ? "configured" : "not set");
    server.run();
    bot.stop();
  } catch (const std::exception& e) {
    std::fprintf(stderr, "[serii] fatal: %s\n", e.what());
    return 1;
  }
  return 0;
}
