#pragma once
#include <atomic>
#include <cstdint>
#include <optional>
#include <string>
#include <thread>

#include "store.hpp"

namespace serii {

// GosaKino Telegram bot: long polling, no webhook, no push.
// Token comes ONLY from env SERII_TELEGRAM_BOT_TOKEN; empty = bot disabled.
// Episode uploads (file or link) are accepted ONLY from the admin Telegram
// user id (env SERII_TELEGRAM_ADMIN_ID, checked in Store); everyone else
// gets an explicit refusal and nothing is written to the catalog.
// Reserve channel: videos posted there (bot must be admin) are ingested as
// file_id reserve variants; the video itself is never downloaded/stored.
class TelegramBot {
 public:
  TelegramBot(Store& store, std::string token, int64_t reserveChannelId,
              int64_t adminTelegramId = 0,
              std::string apiBase = "https://api.telegram.org",
              bool poll = true);
  ~TelegramBot();
  bool enabled() const { return !token_.empty(); }
  void start();
  void stop();
  // Resolve file_id -> temporary download URL (contains token: never log/return it).
  std::optional<std::string> fileDownloadUrl(const std::string& fileId);
  bool sendMessage(int64_t chatId, const std::string& text);

 private:
  Store& store_;
  std::string token_;
  std::string apiBase_;
  bool poll_;
  int64_t reserveChannelId_;
  int64_t adminTelegramId_;
  std::atomic<bool> running_{false};
  std::thread thread_;
  std::thread notifyThread_;
  void loop();
  void notifyLoop();
  void handleUpdate(const Json& update);
  void handleCommand(int64_t chatId, int64_t fromId, const std::string& text);
  std::optional<Json> api(const std::string& method, const Json& params, int timeoutSec = 35);
};

}  // namespace serii
