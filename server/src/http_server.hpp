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
