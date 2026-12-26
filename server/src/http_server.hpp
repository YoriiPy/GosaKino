#pragma once
#include <atomic>
#include <cstdint>
#include <string>

#include "store.hpp"
#include "telegram.hpp"

namespace serii {

struct ServerConfig {
  int port = 8090;
  std::string bindAddr = "0.0.0.0";
  std::string bootstrapToken;  // optional, from env; required for first owner if set
  // Optional shared secret for the bot backend calling bot-login/confirm
  // (env SERII_BOT_LOGIN_SECRET). telegram_id in that request is only as
  // trustworthy as the caller: set this (header X-Bot-Secret) whenever the
  // server is reachable by anyone but the bot, or keep confirm internal.
  std::string botLoginSecret;
};

class HttpServer {
 public:
  HttpServer(Store& store, TelegramBot& bot, ServerConfig cfg);
  void run();   // blocks until stop() / signal
  void stop();

 private:
  Store& store_;
  TelegramBot& bot_;
  ServerConfig cfg_;
  std::atomic<bool> running_{false};
  int listenFd_ = -1;
  void handleClient(int fd);
};

}  // namespace serii
